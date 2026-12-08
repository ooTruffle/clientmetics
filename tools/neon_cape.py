"""
Turns an outline cape (a bright stroke drawn on black, in the vanilla 64x32 cape layout at any
scale) into an animated neon sign: a strip of frames stacked top to bottom, the way
server/upload-cape.mjs takes them.

  - the stroke glows like a lit tube: a soft halo round it and a whiter core along its middle;
  - a bright spot of light runs round each separate line (each loop of the outline, each inner
    shape), the inner ones the other way round;
  - the glow breathes slowly, and once per loop the sign flickers twice, like a neon tube;
Frame 0 is calm and fully lit (thumbnails and the outside colour come from it), and every effect
is periodic in the loop, so it loops cleanly.

    python tools/neon_cape.py in.png out.png [--width 512] [--frames 32] [--preview preview.webp]

Upload with: node server/upload-cape.mjs out.png --fps 12 --smooth
"""
import argparse
import math

import numpy as np
from PIL import Image
from scipy import ndimage


def bump(t, centre, width):
    """A periodic bell around centre (all in loop fractions), 1 at its peak."""
    d = (t - centre + 0.5) % 1.0 - 0.5
    return math.exp(-(d / width) ** 2)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("out")
    ap.add_argument("--width", type=int, default=512, help="output width (a multiple of 64)")
    ap.add_argument("--frames", type=int, default=32)
    ap.add_argument("--preview", "--gif", dest="preview",
                    help="also write an enlarged, animated preview of the outside face (.webp keeps the glow's"
                         " colours; .gif has only 256)")
    ap.add_argument("--sharp-preview", action="store_true",
                    help="enlarge the preview as sharp pixels (how it looks without Smooth) instead of blended")
    ap.add_argument("--fps", type=int, default=12, help="only for the preview GIF's timing")
    args = ap.parse_args()
    assert args.width % 64 == 0, "the width must be a multiple of 64"

    src = Image.open(args.src).convert("RGBA")
    w, h = args.width, args.width // 2
    img = src.resize((w, h), Image.LANCZOS) if src.width != w else src
    base = np.asarray(img).astype(np.float32)
    rgb, alpha = base[..., :3], base[..., 3]
    s = w / 64

    # The stroke: how much of each pixel is the bright line (anti-aliased edges count partly).
    bright = rgb.max(axis=-1)
    stroke = np.clip((bright - 25) / 180, 0, 1) * (alpha > 0)
    solid = stroke > 0.35
    # Its colour: the average of its most solid pixels.
    tube = rgb[stroke > 0.9].mean(axis=0) if (stroke > 0.9).any() else np.array([64, 0, 240], np.float32)
    # Glow in the tube's own colour, a touch lighter, so it stays vivid instead of greying out.
    halo_colour = np.clip(tube * 1.1 + np.array([30, 15, 0]), 0, 255)
    core_colour = np.array([200, 175, 255], np.float32)

    # How deep into the line each pixel is, 0 at the edge to 1 down its middle.
    depth = ndimage.distance_transform_edt(solid)
    centre_line = np.clip(depth / max(1.0, depth.max()), 0, 1)
    # Only the middle of the tube goes lighter; its edges keep the full colour.
    centre_line = np.clip((centre_line - 0.45) / 0.55, 0, 1) ** 1.5
    # A glow round the line, wide and soft, over the dark background only.
    halo = ndimage.gaussian_filter(stroke, 1.1 * s) * 1.0 + ndimage.gaussian_filter(stroke, 0.4 * s) * 0.8
    halo = np.clip(halo, 0, 1) * (alpha > 0) * (1 - stroke)

    # Each separate line, with its pixels' positions round it (0..1 by angle about its centre).
    # Found at the source's size, where lines that nearly touch are still apart, then scaled down.
    src_rgb = np.asarray(src).astype(np.float32)
    src_solid = (np.clip((src_rgb[..., :3].max(axis=-1) - 25) / 180, 0, 1) > 0.5) & (src_rgb[..., 3] > 0)
    src_labels, count = ndimage.label(src_solid, structure=np.ones((3, 3)))
    labels = np.asarray(Image.fromarray(src_labels.astype(np.int32)).resize((w, h), Image.NEAREST)) * solid
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    lines = []
    sizes = ndimage.sum(np.ones_like(stroke), labels, range(1, count + 1))
    for i, size in enumerate(sizes, start=1):
        if size < 0.02 * sizes.max():
            continue  # Specks of anti-aliasing, not a line.
        cy, cx = ndimage.center_of_mass(labels == i)
        lines.append((i, size, (np.arctan2(yy - cy, xx - cx) / (2 * math.pi)) % 1.0))
    lines.sort(key=lambda l: -l[1])
    # The line each stroke pixel (and its glow) belongs to: the nearest one.
    away, nearest = ndimage.distance_transform_edt(labels == 0, return_indices=True)
    owner = labels[nearest[0], nearest[1]]
    # The spot lights the tube and just round it, not the whole wedge of background behind it.
    near = np.exp(-(away / (0.6 * s)) ** 2)

    frames = []
    for f in range(args.frames):
        t = f / args.frames
        # Flicker: two quick dips late in the loop, then fully lit again.
        flicker = 1 - 0.65 * bump(t, 0.70, 0.012) - 0.45 * bump(t, 0.745, 0.012)
        breathe = 0.85 + 0.15 * math.cos(2 * math.pi * t)
        spot = np.zeros((h, w), np.float32)
        for k, (label, size, angle) in enumerate(lines):
            # The biggest line goes clockwise once a loop; the inner ones the other way, twice as fast.
            direction, speed = (1, 1) if k == 0 else (-1, 2)
            head = (direction * speed * t + k * 0.37) % 1.0
            # A comet: bright at its head, fading along a tail behind it.
            d = np.abs((angle - head + 0.5) % 1.0 - 0.5)
            behind = ((head - angle) * direction) % 1.0
            glow = np.maximum(np.exp(-(d / 0.035) ** 2), 0.6 * np.exp(-behind / 0.12))
            spot = np.maximum(spot, glow * (owner == label) * near)

        out = rgb.copy()
        lit = flicker
        # The tube itself: its own colour, whiter down the middle (more so where the spot is).
        core = np.clip(centre_line * 0.45 * breathe + spot * centre_line * 0.9 + spot * 0.2, 0, 1) * stroke
        out = out * (1 - stroke[..., None] * (1 - lit))  # Dims with the flicker.
        out += (core_colour - out) * (core * lit)[..., None]
        # The glow round it: breathing, brighter where the spot passes, gone in the flicker's dips.
        g = halo * (0.7 * breathe + 0.6 * spot) * lit ** 2
        out += (halo_colour - out) * np.clip(g, 0, 0.9)[..., None]

        frame = np.dstack([np.clip(out, 0, 255), alpha]).astype(np.uint8)
        frames.append(Image.fromarray(frame, "RGBA"))

    strip = Image.new("RGBA", (w, h * len(frames)))
    for i, fr in enumerate(frames):
        strip.paste(fr, (0, i * h))
    strip.save(args.out, optimize=True)
    print(f"{args.out}: {w}x{h * len(frames)}, {len(frames)} frames, {len(lines)} line(s), tube colour {tube.round()}")

    if args.preview:
        # Enlarged blended between pixels, as the game draws a Smooth cape (or as sharp pixels).
        resample = Image.NEAREST if args.sharp_preview else Image.BILINEAR
        crops = []
        for fr in frames:
            c = Image.new("RGBA", (round(12 * s), round(18 * s)), (40, 40, 48, 255))
            c.alpha_composite(fr.crop((0, 0, round(12 * s), round(18 * s))))
            k = max(1, 480 // c.height)
            crops.append(c.resize((c.width * k, c.height * k), resample).convert("RGB"))
        extra = {"lossless": False, "quality": 92} if args.preview.lower().endswith(".webp") else {}
        crops[0].save(args.preview, save_all=True, append_images=crops[1:], duration=1000 // args.fps, loop=0, **extra)
        print(f"{args.preview}: preview")


if __name__ == "__main__":
    main()
