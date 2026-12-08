"""
Turns the Clientmetics cape (a dark banner with a four-point star on a lilac frame, in the vanilla
64x32 cape layout at any scale) into an animated cape: a strip of frames stacked top to bottom,
the way server/upload-cape.mjs takes them.

Every frame is the original with light added on top, nothing else moved, so the cape still reads
as itself:
  - the star twinkles once per loop: it brightens and throws a thin cross-shaped flare;
  - a soft diagonal sheen sweeps down the banner after it;
  - a few tiny background stars fade in and out on the banner, each at its own pace;
  - the lilac frame breathes very slightly.
Frame 0 is the calm one (it's what thumbnails and the outside colour come from). It loops
cleanly: every effect is periodic in the loop.

The same is done to the elytra's banner, so the two match.

    python tools/animate_cape.py server/capes/clientmetics.png out.png [--frames 48] [--gif preview.gif]

Upload with: node server/upload-cape.mjs out.png --fps 16
"""
import argparse
import math
import random

import numpy as np
from PIL import Image
from scipy import ndimage

# Banner regions in 64x32 texels: (x0, y0, x1, y1), each holding a dark banner and a star.
# The cape's outside face and the elytra's outside face.
REGIONS = [(1, 1, 11, 17), (24, 4, 35, 18)]
# The cape's inside face: a plain dark panel, which gets a faint starfield only.
INSIDE = (12, 1, 22, 17)


def lum(rgb):
    return rgb[..., 0] * 0.3 + rgb[..., 1] * 0.6 + rgb[..., 2] * 0.1


def bump(t, centre, width):
    """A periodic bell around centre (all in loop fractions), 1 at its peak."""
    d = (t - centre + 0.5) % 1.0 - 0.5
    return math.exp(-(d / width) ** 2)


def find_parts(rgb, alpha, region, s):
    """The banner's dark pixels, the star's light ones and the star's centre in this region."""
    x0, y0, x1, y1 = (v * s for v in region)
    h, w = alpha.shape
    dark = np.zeros((h, w), bool)
    star = np.zeros((h, w), bool)
    l = lum(rgb)
    for y in range(y0, y1):
        row = np.where((l[y, x0:x1] < 70) & (alpha[y, x0:x1] > 0))[0]
        if len(row) == 0:
            continue
        a, b = x0 + row[0], x0 + row[-1] + 1
        dark[y, a:b] = l[y, a:b] < 70
        # Anything lighter between the banner's edges on this row: the star, but also the frame
        # showing through the banner's curved top and between its notches.
        star[y, a:b] = l[y, a:b] >= 70
    # The star is the biggest such patch that doesn't touch the region's edge rows.
    labels, n = ndimage.label(star)
    best, best_size = 0, 0
    for i in range(1, n + 1):
        ys, xs = np.nonzero(labels == i)
        if ys.min() <= y0 + s or ys.max() >= y1 - s:
            continue
        if len(ys) > best_size:
            best, best_size = i, len(ys)
    star = labels == best if best else np.zeros_like(star)
    ys, xs = np.nonzero(star & (l > 150))
    centre = (xs.mean(), ys.mean()) if len(xs) else None
    return dark, star, centre


def frame_pixels(rgb, alpha, region, s):
    x0, y0, x1, y1 = (v * s for v in region)
    m = np.zeros(alpha.shape, bool)
    m[y0:y1, x0:x1] = alpha[y0:y1, x0:x1] > 0
    return m


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("out")
    ap.add_argument("--frames", type=int, default=48)
    ap.add_argument("--gif", help="also write an enlarged preview GIF of the outside face and elytra")
    ap.add_argument("--fps", type=int, default=16, help="only for the preview GIF's timing")
    args = ap.parse_args()

    img = Image.open(args.src).convert("RGBA")
    base = np.asarray(img).astype(np.float32)
    rgb, alpha = base[..., :3], base[..., 3]
    h, w = alpha.shape
    s = w // 64
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)

    lilac = np.array([215, 180, 255], np.float32)
    white = np.array([255, 250, 255], np.float32)

    parts = [find_parts(rgb, alpha, r, s) for r in REGIONS]
    banner_any = np.zeros((h, w), bool)
    star_any = np.zeros((h, w), bool)
    for dark, star, _ in parts:
        banner_any |= dark
        star_any |= star
    # The lilac frame: lit, opaque pixels of the faces that aren't the star.
    frame_mask = np.zeros((h, w), bool)
    for r in REGIONS + [INSIDE]:
        frame_mask |= frame_pixels(rgb, alpha, r, s)
    frame_mask &= (lum(rgb) >= 70) & ~star_any

    # Background stars: fixed spots on the dark banner (and the inside panel), away from the main star.
    rng = random.Random(7)
    inside_dark = np.zeros((h, w), bool)
    ix0, iy0, ix1, iy1 = (v * s for v in INSIDE)
    inside_dark[iy0:iy1, ix0:ix1] = lum(rgb[iy0:iy1, ix0:ix1]) < 70
    specks = []
    for dark, _, centre in parts:
        ys, xs = np.nonzero(dark)
        placed = 0
        while placed < 5 and len(xs):
            i = rng.randrange(len(xs))
            x, y = xs[i], ys[i]
            if centre and math.hypot(x - centre[0], y - centre[1]) < 4.5 * s:
                continue
            if any(math.hypot(x - a, y - b) < 2.5 * s for a, b, *_ in specks):
                continue
            specks.append((x, y, rng.random(), 1, 1.0))
            placed += 1
    ys, xs = np.nonzero(inside_dark)
    for _ in range(4):
        i = rng.randrange(len(xs))
        specks.append((xs[i], ys[i], rng.random(), 1, 0.5))

    frames = []
    for f in range(args.frames):
        t = f / args.frames
        out = rgb.copy()
        add = np.zeros((h, w), np.float32)      # lilac light over the banner
        whiten = np.zeros((h, w), np.float32)   # how far the star goes toward white

        twinkle = bump(t, 0.22, 0.09)
        # Sheen: a diagonal band crossing the banner between t=0.35 and t=0.75, then gone.
        sweep = (t - 0.35) / 0.4
        for (dark, star, centre), r in zip(parts, REGIONS):
            if centre is None:
                continue
            cx, cy = centre
            # The star brightens toward white.
            whiten = np.maximum(whiten, star * 0.75 * twinkle)
            # Cross flare: thin lines out from the centre, fading with distance, longest at the peak.
            reach = (2.0 + 5.0 * twinkle) * s
            dx, dy = np.abs(xx - cx), np.abs(yy - cy)
            thick = 0.55 * s
            arm_h = np.exp(-(dy / thick) ** 2) * np.clip(1 - dx / reach, 0, 1) ** 1.6
            arm_v = np.exp(-(dx / thick) ** 2) * np.clip(1 - dy / reach, 0, 1) ** 1.6
            glow = np.exp(-((dx ** 2 + dy ** 2) / (2.2 * s) ** 2))
            add = np.maximum(add, dark * twinkle * np.maximum(np.maximum(arm_h, arm_v) * 0.9, glow * 0.5))
            # Sheen across this banner's height.
            if 0 <= sweep <= 1:
                x0, y0, x1, y1 = (v * s for v in r)
                span = (y1 - y0) + (x1 - x0)
                pos = y0 - (x1 - x0) + sweep * (span + (x1 - x0))
                band = (yy - pos) + (xx - x0) * 0.6
                strength = math.sin(math.pi * sweep)
                add = np.maximum(add, dark * 0.22 * strength * np.exp(-(band / (1.6 * s)) ** 2))

        # Background stars: each fades in and out once per loop at its own phase.
        for x, y, phase, size, level in specks:
            b = level * max(0.0, math.sin(2 * math.pi * (t + phase))) ** 3
            if b <= 0.01:
                continue
            # A crisp one-texel core with a faint halo, on the texel grid like the rest of the art.
            cx, cy = (x // s) * s + (s - 1) / 2, (y // s) * s + (s - 1) / 2
            core = (np.abs(xx - cx) <= (s - 1) / 2) & (np.abs(yy - cy) <= (s - 1) / 2)
            halo = np.exp(-(((xx - cx) ** 2 + (yy - cy) ** 2) / (1.1 * s) ** 2))
            spot = np.maximum(core * 0.9, halo * 0.35)
            add = np.maximum(add, (banner_any | inside_dark) * b * spot)

        out += (lilac - out) * add[..., None]
        out += (white - out) * whiten[..., None]
        # The frame breathes: up to 6% brighter, smoothly, peaking with the twinkle.
        breathe = 0.06 * (0.5 - 0.5 * math.cos(2 * math.pi * (t - 0.22 + 0.5)))
        out[frame_mask] += (255 - out[frame_mask]) * breathe

        frame = np.dstack([np.clip(out, 0, 255), alpha]).astype(np.uint8)
        frames.append(Image.fromarray(frame, "RGBA"))

    strip = Image.new("RGBA", (w, h * len(frames)))
    for i, fr in enumerate(frames):
        strip.paste(fr, (0, i * h))
    strip.save(args.out, optimize=True)
    print(f"{args.out}: {w}x{h * len(frames)}, {len(frames)} frames")

    if args.gif:
        # The outside face and the elytra's, side by side, enlarged.
        crops = []
        for fr in frames:
            a = fr.crop((0, 0, 12 * s, 18 * s))
            b = fr.crop((23 * s, 3 * s, 36 * s, 19 * s))
            c = Image.new("RGBA", (a.width + b.width + 2 * s, 18 * s), (40, 40, 48, 255))
            c.alpha_composite(a, (0, 0))
            c.alpha_composite(b, (a.width + 2 * s, s))
            k = max(1, 480 // c.height)
            crops.append(c.resize((c.width * k, c.height * k), Image.NEAREST).convert("RGB"))
        crops[0].save(args.gif, save_all=True, append_images=crops[1:], duration=1000 // args.fps, loop=0)
        print(f"{args.gif}: preview")


if __name__ == "__main__":
    main()
