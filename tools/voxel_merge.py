"""Shrinks a Blockbench voxel OBJ export (one textured quad per voxel face) without losing its detail.

Faces whose texture patch is nearly one colour become flat colours, and touching flat faces on the
same plane with close colours merge into larger quads, each pointing at one palette texel. Faces with
real painted detail keep their own patch untouched. The output texture packs the kept patches and
the palette.

    python tools/voxel_merge.py IN.obj IN.png OUT.obj OUT.png [--flat 6] [--merge 4]

--flat:  how far (mean RGB difference, 0-255) a patch may stray from its average and still count as flat.
--merge: how far apart (CIE Lab delta E) two flat faces' colours may be and still merge.
"""
import argparse
import numpy as np
from PIL import Image

PATCH = 8  # texels per voxel face in Blockbench's export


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


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("obj"); ap.add_argument("png"); ap.add_argument("out_obj"); ap.add_argument("out_png")
    ap.add_argument("--flat", type=float, default=6)
    ap.add_argument("--merge", type=float, default=4)
    a = ap.parse_args()

    v, vt, vn, faces = load_obj(a.obj)
    tex = np.asarray(Image.open(a.png).convert("RGB"))
    TH, TW = tex.shape[:2]
    xs = sorted({round(c, 5) for p in v for c in p})
    step = min(b - c for c, b in zip(xs, xs[1:]))

    detailed, flat = [], {}  # flat: (axis, sign, depth) -> {(a, b): rgb}
    for f in faces:
        us = [vt[c[1] - 1][0] * TW for c in f]
        vs = [(1 - vt[c[1] - 1][1]) * TH for c in f]
        x0, y0 = int(min(us)) // PATCH * PATCH, int(min(vs)) // PATCH * PATCH
        patch = tex[y0:y0 + PATCH, x0:x0 + PATCH]
        mean = patch.reshape(-1, 3).astype(np.float64).mean(0)
        if np.abs(patch.reshape(-1, 3) - mean).mean() > a.flat:
            detailed.append((f, x0, y0))
            continue
        n = vn[f[0][2] - 1]
        axis = [abs(round(c)) for c in n].index(1)
        P = np.array([v[c[0] - 1] for c in f])
        o = [i for i in range(3) if i != axis]
        key = (axis, round(n[axis]), int(round(P[0, axis] / step)))
        cell = (int(round(P[:, o[0]].min() / step)), int(round(P[:, o[1]].min() / step)))
        flat.setdefault(key, {})[cell] = mean

    # Greedy rectangles of flat faces whose colours stay within --merge of the rectangle's seed.
    quads = []  # (key, a, b, w, h, rgb)
    for key, cells in flat.items():
        left = dict(cells)
        for (ca, cb) in sorted(cells):
            if (ca, cb) not in left:
                continue
            seed = to_lab(left[(ca, cb)])
            near = lambda c: c in left and np.linalg.norm(to_lab(left[c]) - seed) <= a.merge
            w = 1
            while near((ca + w, cb)):
                w += 1
            h = 1
            while all(near((ca + i, cb + h)) for i in range(w)):
                h += 1
            members = [left.pop((ca + i, cb + j)) for i in range(w) for j in range(h)]
            quads.append((key, ca, cb, w, h, tuple(int(round(c)) for c in np.mean(members, 0))))

    palette = sorted({q[5] for q in quads})
    pal_index = {c: i for i, c in enumerate(palette)}
    # Smallest power-of-two square-ish atlas that fits the kept patches plus the palette rows.
    width = 8
    while True:
        per_row = width // PATCH
        rows = -(-len(detailed) // per_row)
        pal_h = -(-len(palette) // width)
        height = 8
        while height < rows * PATCH + pal_h:
            height *= 2
        if height <= width:
            break
        width *= 2
    atlas = np.zeros((height, width, 3), np.uint8)

    out_v, out_vt, out_f = [], [], []
    vindex, tindex = {}, {}

    def vid(p):
        k = tuple(round(c / step) for c in p)
        if k not in vindex:
            vindex[k] = len(out_v) + 1
            out_v.append(p)
        return vindex[k]

    def tid(uv):
        k = (round(uv[0], 7), round(uv[1], 7))
        if k not in tindex:
            tindex[k] = len(out_vt) + 1
            out_vt.append(k)
        return tindex[k]

    for i, (f, x0, y0) in enumerate(detailed):
        nx, ny = i % per_row * PATCH, i // per_row * PATCH
        atlas[ny:ny + PATCH, nx:nx + PATCH] = tex[y0:y0 + PATCH, x0:x0 + PATCH]
        corners = []
        for c in f:
            u, w_ = vt[c[1] - 1]
            tu = (u * TW - x0 + nx) / width
            tv = 1 - ((1 - w_) * TH - y0 + ny) / height
            corners.append(f"{vid(v[c[0] - 1])}/{tid((tu, tv))}/{c[2]}")
        out_f.append(corners)

    pal_y0 = rows * PATCH
    for c, i in pal_index.items():
        atlas[pal_y0 + i // width, i % width] = c
    normal_id = {tuple(round(c) for c in n): k + 1 for k, n in enumerate(vn)}
    for (axis, sign, depth), ca, cb, w, h, rgb in quads:
        i = pal_index[rgb]
        uv = ((i % width + 0.5) / width, 1 - (pal_y0 + i // width + 0.5) / height)
        o = [k for k in range(3) if k != axis]

        def pt(da, db):
            p = [0.0, 0.0, 0.0]
            p[axis] = depth * step
            p[o[0]] = (ca + da) * step
            p[o[1]] = (cb + db) * step
            return p
        ring = [pt(0, 0), pt(w, 0), pt(w, h), pt(0, h)]
        e1 = np.subtract(ring[1], ring[0]); e2 = np.subtract(ring[2], ring[1])
        n = np.zeros(3); n[axis] = sign
        if np.dot(np.cross(e1, e2), n) < 0:
            ring.reverse()
        nid = normal_id[tuple(int(c) for c in n)]
        t = tid(uv)
        out_f.append([f"{vid(p)}/{t}/{nid}" for p in ring])

    with open(a.out_obj, "w", newline="\n") as fh:
        fh.write(f"# voxel_merge.py --flat {a.flat:g} --merge {a.merge:g}: "
                 f"{len(detailed)} detailed faces, {len(quads)} merged flat quads\n")
        for p in out_v:
            fh.write("v %.5f %.5f %.5f\n" % tuple(p))
        for t in out_vt:
            fh.write("vt %.7f %.7f\n" % t)
        for n in vn:
            fh.write("vn %g %g %g\n" % tuple(n))
        for f in out_f:
            fh.write("f " + " ".join(f) + "\n")
    Image.fromarray(atlas).save(a.out_png, optimize=True)
    print(f"flat<={a.flat:g} merge<={a.merge:g}: {len(detailed)} detailed + {len(quads)} merged = "
          f"{len(out_f)} quads (was {len(faces)}), {len(palette)} palette colours, atlas {width}x{height}")


if __name__ == "__main__":
    main()
