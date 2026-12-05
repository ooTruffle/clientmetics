"""Repaints a Blockbench voxel OBJ export as clean pixel art: one solid palette colour per voxel face.

The palette is found from the old texture (k-means in CIE Lab), each face takes the palette colour
most of its old 8x8 patch is closest to, and touching faces of the same colour on one plane merge
into single quads. The new texture is just the palette, one 4x4 swatch per colour.

    python tools/voxel_repaint.py IN.obj IN.png OUT.obj OUT.png [--colours 24] [--palette p.txt]

--palette: a file of hex colours (one per line) to use instead of finding one, e.g. a hand-tuned one.
           A palette found by k-means is written next to OUT.png as OUT.palette.txt to start from.
"""
import argparse
import os
import numpy as np
from PIL import Image

PATCH = 8   # texels per voxel face in Blockbench's export
SWATCH = 4  # texels per palette colour in the output (any filtering samples inside it)


def load_obj(path):
    v, vt, vn, faces = [], [], [], []
    for line in open(path):
        p = line.split()
        if not p:
            continue
        if p[0] == "v":
            v.append(tuple(map(float, p[1:4])))
        elif p[0] == "vt":
            vt.append(tuple(map(float, p[1:3])))
        elif p[0] == "vn":
            vn.append(tuple(map(float, p[1:4])))
        elif p[0] == "f":
            faces.append([tuple(int(x) for x in c.split("/")) for c in p[1:]])
    return v, vt, vn, faces


def to_lab(rgb):
    c = np.asarray(rgb, np.float64) / 255
    c = np.where(c > 0.04045, ((c + 0.055) / 1.055) ** 2.4, c / 12.92)
    xyz = c @ np.array([[0.4124, 0.2126, 0.0193], [0.3576, 0.7152, 0.1192], [0.1805, 0.0722, 0.9505]])
    xyz /= np.array([0.95047, 1.0, 1.08883])
    f = np.where(xyz > 0.008856, np.cbrt(xyz), 7.787 * xyz + 16 / 116)
    return np.stack([116 * f[..., 1] - 16, 500 * (f[..., 0] - f[..., 1]), 200 * (f[..., 1] - f[..., 2])], -1)


def kmeans(lab, rgb, k, iters=30, seed=1):
    rng = np.random.default_rng(seed)
    # k-means++ seeding so small but distinct colours (eyes, gold trim) get a centre of their own.
    centres = [lab[rng.integers(len(lab))]]
    for _ in range(k - 1):
        d = np.min([((lab - c) ** 2).sum(1) for c in centres], 0)
        centres.append(lab[rng.choice(len(lab), p=d / d.sum())])
    centres = np.array(centres)
    for _ in range(iters):
        idx = np.argmin(((lab[:, None] - centres[None]) ** 2).sum(-1), 1)
        for j in range(k):
            if (idx == j).any():
                centres[j] = lab[idx == j].mean(0)
    idx = np.argmin(((lab[:, None] - centres[None]) ** 2).sum(-1), 1)
    return [tuple(int(round(x)) for x in np.median(rgb[idx == j], 0)) for j in range(k) if (idx == j).any()]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("obj"); ap.add_argument("png"); ap.add_argument("out_obj"); ap.add_argument("out_png")
    ap.add_argument("--colours", type=int, default=24)
    ap.add_argument("--palette")
    a = ap.parse_args()

    v, vt, vn, faces = load_obj(a.obj)
    tex = np.asarray(Image.open(a.png).convert("RGB"))
    TH, TW = tex.shape[:2]
    xs = sorted({round(c, 5) for p in v for c in p})
    step = min(b - c for c, b in zip(xs, xs[1:]))

    patches = []
    for f in faces:
        us = [vt[c[1] - 1][0] * TW for c in f]
        vs = [(1 - vt[c[1] - 1][1]) * TH for c in f]
        x0, y0 = int(min(us)) // PATCH * PATCH, int(min(vs)) // PATCH * PATCH
        patches.append(tex[y0:y0 + PATCH, x0:x0 + PATCH].reshape(-1, 3))
    texels = np.concatenate(patches)

    if a.palette:
        palette = [tuple(int(h.strip().lstrip("#")[i:i + 2], 16) for i in (0, 2, 4))
                   for h in open(a.palette) if h.strip() and not h.startswith(";")]
    else:
        sample = texels[np.random.default_rng(0).choice(len(texels), min(40000, len(texels)), replace=False)]
        palette = kmeans(to_lab(sample), sample, a.colours)
        palette.sort(key=lambda c: tuple(to_lab(c)))
        with open(os.path.splitext(a.out_png)[0] + ".palette.txt", "w") as fh:
            fh.write("; one colour per line; edit and pass back with --palette\n")
            fh.writelines("#%02x%02x%02x\n" % c for c in palette)
    pal_lab = to_lab(palette)

    # Each face: the palette colour most of its texels are nearest to.
    cells = {}
    for f, patch in zip(faces, patches):
        near = np.argmin(((to_lab(patch)[:, None] - pal_lab[None]) ** 2).sum(-1), 1)
        colour = int(np.bincount(near, minlength=len(palette)).argmax())
        n = vn[f[0][2] - 1]
        axis = [abs(round(c)) for c in n].index(1)
        P = np.array([v[c[0] - 1] for c in f])
        o = [i for i in range(3) if i != axis]
        key = (axis, round(n[axis]), int(round(P[0, axis] / step)))
        cells.setdefault(key, {})[(int(round(P[:, o[0]].min() / step)), int(round(P[:, o[1]].min() / step)))] = colour

    quads = []
    for key, plane in cells.items():
        left = dict(plane)
        for (ca, cb) in sorted(plane):
            if (ca, cb) not in left:
                continue
            c = left[(ca, cb)]
            w = 1
            while left.get((ca + w, cb)) == c:
                w += 1
            h = 1
            while all(left.get((ca + i, cb + h)) == c for i in range(w)):
                h += 1
            for i in range(w):
                for j in range(h):
                    del left[(ca + i, cb + j)]
            quads.append((key, ca, cb, w, h, c))

    used = sorted({q[5] for q in quads})
    per_row = 8
    width = per_row * SWATCH
    height = SWATCH
    while height < -(-len(used) // per_row) * SWATCH:
        height *= 2
    atlas = np.zeros((height, width, 3), np.uint8)
    slot = {}
    for i, c in enumerate(used):
        x, y = i % per_row * SWATCH, i // per_row * SWATCH
        atlas[y:y + SWATCH, x:x + SWATCH] = palette[c]
        slot[c] = ((x + SWATCH / 2) / width, 1 - (y + SWATCH / 2) / height)

    out_v, vindex, out_f = [], {}, []
    normal_id = {tuple(round(c) for c in n): k + 1 for k, n in enumerate(vn)}

    def vid(p):
        k = tuple(int(round(c / step)) for c in p)
        if k not in vindex:
            vindex[k] = len(out_v) + 1
            out_v.append([c * step for c in k])
        return vindex[k]

    for (axis, sign, depth), ca, cb, w, h, c in quads:
        o = [k for k in range(3) if k != axis]

        def pt(da, db):
            p = [0.0, 0.0, 0.0]
            p[axis] = depth * step
            p[o[0]] = (ca + da) * step
            p[o[1]] = (cb + db) * step
            return p
        ring = [pt(0, 0), pt(w, 0), pt(w, h), pt(0, h)]
        n = np.zeros(3); n[axis] = sign
        if np.dot(np.cross(np.subtract(ring[1], ring[0]), np.subtract(ring[2], ring[1])), n) < 0:
            ring.reverse()
        nid = normal_id[tuple(int(x) for x in n)]
        out_f.append(" ".join(f"{vid(p)}/{used.index(c) + 1}/{nid}" for p in ring))

    with open(a.out_obj, "w", newline="\n") as fh:
        fh.write(f"# voxel_repaint.py: {len(used)} colours, {len(quads)} quads (from {len(faces)} voxel faces)\n")
        for p in out_v:
            fh.write("v %.5f %.5f %.5f\n" % tuple(p))
        for c in used:
            fh.write("vt %.6f %.6f\n" % slot[c])
        for n in vn:
            fh.write("vn %g %g %g\n" % tuple(n))
        for f in out_f:
            fh.write("f " + f + "\n")
    Image.fromarray(atlas).save(a.out_png, optimize=True)
    print(f"{len(used)} colours: {len(quads)} quads (was {len(faces)}), texture {width}x{height}")


if __name__ == "__main__":
    main()
