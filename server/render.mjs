// Draws a player wearing a cosmetic, for the Discord announcements: a small software renderer
// (PNG in and out, textured boxes and triangles, a depth buffer) so the server keeps its "no
// dependencies" promise. It follows the mod's own conventions, so a render matches the game:
//
// World space is the mod's GeckoLib space: pixels, Y up, the feet at the origin, the player facing
// -Z with their right hand at +X. Vanilla model space (Y down, the neck at the origin, right hand at
// -X) maps to it by F: (x, y, z) -> (-x, 24 - y, z). Blockbench files have X mirrored again.

import { isMainThread, parentPort, workerData } from "node:worker_threads";
import { deflateSync, inflateSync } from "node:zlib";

// ---- PNG ----

const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const MAX_PIXELS = 4096 * 4096;

// Any PNG (all colour types and bit depths, interlaced or not) to { width, height, data: RGBA bytes }.
export function decodePng(bytes) {
  if (bytes.length < 33 || !bytes.subarray(0, 8).equals(PNG_SIGNATURE)) throw new Error("not a PNG");
  let pos = 8;
  let width = 0, height = 0, depth = 0, type = 0, interlace = 0, palette = null, trns = null;
  const idat = [];
  while (pos + 8 <= bytes.length) {
    const length = bytes.readUInt32BE(pos);
    const name = bytes.toString("latin1", pos + 4, pos + 8);
    const data = bytes.subarray(pos + 8, pos + 8 + length);
    pos += 12 + length;
    if (name === "IHDR") {
      width = data.readUInt32BE(0);
      height = data.readUInt32BE(4);
      depth = data[8];
      type = data[9];
      interlace = data[12];
    } else if (name === "PLTE") palette = data;
    else if (name === "tRNS") trns = data;
    else if (name === "IDAT") idat.push(data);
    else if (name === "IEND") break;
  }
  const channels = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 }[type];
  if (!width || !height || width * height > MAX_PIXELS || !channels || ![1, 2, 4, 8, 16].includes(depth)) {
    throw new Error("unsupported PNG");
  }
  if (type === 3 && !palette) throw new Error("PNG without a palette");
  const raw = inflateSync(Buffer.concat(idat));
  const out = new Uint8Array(width * height * 4);
  const bpp = Math.max(1, (channels * depth) >> 3);
  const max = (1 << depth) - 1;
  const passes = interlace
    ? [[0, 0, 8, 8], [4, 0, 8, 8], [0, 4, 4, 8], [2, 0, 4, 4], [0, 2, 2, 4], [1, 0, 2, 2], [0, 1, 1, 2]]
    : [[0, 0, 1, 1]];
  let offset = 0;
  for (const [x0, y0, dx, dy] of passes) {
    const pw = Math.ceil((width - x0) / dx);
    const ph = Math.ceil((height - y0) / dy);
    if (pw <= 0 || ph <= 0) continue;
    const stride = Math.ceil((pw * channels * depth) / 8);
    let prev = new Uint8Array(stride);
    for (let row = 0; row < ph; row++) {
      if (offset + 1 + stride > raw.length) throw new Error("truncated PNG");
      const filter = raw[offset];
      const line = Uint8Array.from(raw.subarray(offset + 1, offset + 1 + stride));
      offset += 1 + stride;
      unfilter(line, prev, filter, bpp);
      // The sample'th value of this line, at its own bit depth.
      const sample = (i) => {
        if (depth === 8) return line[i];
        if (depth === 16) return (line[i * 2] << 8) | line[i * 2 + 1];
        const bit = i * depth;
        return (line[bit >> 3] >> (8 - depth - (bit & 7))) & max;
      };
      const to8 = (value) => (depth === 16 ? value >> 8 : depth === 8 ? value : Math.round((value * 255) / max));
      for (let col = 0; col < pw; col++) {
        const o = ((y0 + row * dy) * width + x0 + col * dx) * 4;
        const s = col * channels;
        let r, g, b, a = 255;
        if (type === 3) {
          const index = sample(s);
          r = palette[index * 3] ?? 0;
          g = palette[index * 3 + 1] ?? 0;
          b = palette[index * 3 + 2] ?? 0;
          if (trns && index < trns.length) a = trns[index];
        } else if (type === 0 || type === 4) {
          const v = sample(s);
          r = g = b = to8(v);
          if (type === 4) a = to8(sample(s + 1));
          else if (trns && trns.length >= 2 && v === trns.readUInt16BE(0)) a = 0;
        } else {
          const rv = sample(s), gv = sample(s + 1), bv = sample(s + 2);
          r = to8(rv);
          g = to8(gv);
          b = to8(bv);
          if (type === 6) a = to8(sample(s + 3));
          else if (trns && trns.length >= 6 && rv === trns.readUInt16BE(0) && gv === trns.readUInt16BE(2) && bv === trns.readUInt16BE(4)) a = 0;
        }
        out[o] = r;
        out[o + 1] = g;
        out[o + 2] = b;
        out[o + 3] = a;
      }
      prev = line;
    }
  }
  return { width, height, data: out };
}

function unfilter(line, prev, filter, bpp) {
  for (let i = 0; i < line.length; i++) {
    const left = i >= bpp ? line[i - bpp] : 0;
    const up = prev[i];
    const upLeft = i >= bpp ? prev[i - bpp] : 0;
    let add = 0;
    if (filter === 1) add = left;
    else if (filter === 2) add = up;
    else if (filter === 3) add = (left + up) >> 1;
    else if (filter === 4) {
      const p = left + up - upLeft;
      const pa = Math.abs(p - left), pb = Math.abs(p - up), pc = Math.abs(p - upLeft);
      add = pa <= pb && pa <= pc ? left : pb <= pc ? up : upLeft;
    } else if (filter !== 0) throw new Error("bad PNG filter");
    line[i] = (line[i] + add) & 0xff;
  }
}

const CRC_TABLE = new Int32Array(256).map((_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  return c;
});

function crc32(buffer) {
  let c = -1;
  for (const byte of buffer) c = CRC_TABLE[(c ^ byte) & 0xff] ^ (c >>> 8);
  return (c ^ -1) >>> 0;
}

function chunk(name, data) {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(data.length, 0);
  head.write(name, 4, "latin1");
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([head.subarray(4), data])));
  return Buffer.concat([head, data, crc]);
}

// RGBA bytes to an 8-bit RGBA PNG.
export function encodePng(width, height, rgba) {
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;
  ihdr[9] = 6;
  const stride = width * 4;
  const raw = Buffer.alloc((stride + 1) * height);
  for (let y = 0; y < height; y++) {
    // Filter 1 (difference from the pixel to the left): compresses flat areas well.
    const o = y * (stride + 1);
    raw[o] = 1;
    for (let i = 0; i < stride; i++) {
      const v = rgba[y * stride + i];
      raw[o + 1 + i] = (v - (i >= 4 ? rgba[y * stride + i - 4] : 0)) & 0xff;
    }
  }
  return Buffer.concat([PNG_SIGNATURE, chunk("IHDR", ihdr), chunk("IDAT", deflateSync(raw, { level: 9 })), chunk("IEND", Buffer.alloc(0))]);
}

// A copy of an image scaled up by a whole number (nearest neighbour), so Discord shows pixels sharp.
export function upscale(image, factor) {
  const w = image.width * factor, h = image.height * factor;
  const out = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const s = (((y / factor) | 0) * image.width + ((x / factor) | 0)) * 4;
      out.set(image.data.subarray(s, s + 4), (y * w + x) * 4);
    }
  }
  return { width: w, height: h, data: out };
}

// ---- matrices (4x4, row-major) ----

const IDENTITY = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1];

function mul(a, b) {
  const o = new Array(16);
  for (let i = 0; i < 4; i++) {
    for (let j = 0; j < 4; j++) {
      o[i * 4 + j] = a[i * 4] * b[j] + a[i * 4 + 1] * b[4 + j] + a[i * 4 + 2] * b[8 + j] + a[i * 4 + 3] * b[12 + j];
    }
  }
  return o;
}

const chain = (...ms) => ms.reduce(mul, IDENTITY);
const T = (x, y, z) => [1, 0, 0, x, 0, 1, 0, y, 0, 0, 1, z, 0, 0, 0, 1];
const S = (x, y = x, z = x) => [x, 0, 0, 0, 0, y, 0, 0, 0, 0, z, 0, 0, 0, 0, 1];
const rad = (deg) => (deg * Math.PI) / 180;
function Rx(deg) {
  const c = Math.cos(rad(deg)), s = Math.sin(rad(deg));
  return [1, 0, 0, 0, 0, c, -s, 0, 0, s, c, 0, 0, 0, 0, 1];
}
function Ry(deg) {
  const c = Math.cos(rad(deg)), s = Math.sin(rad(deg));
  return [c, 0, s, 0, 0, 1, 0, 0, -s, 0, c, 0, 0, 0, 0, 1];
}
function Rz(deg) {
  const c = Math.cos(rad(deg)), s = Math.sin(rad(deg));
  return [c, -s, 0, 0, s, c, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1];
}
const apply = (m, [x, y, z]) => [
  m[0] * x + m[1] * y + m[2] * z + m[3],
  m[4] * x + m[5] * y + m[6] * z + m[7],
  m[8] * x + m[9] * y + m[10] * z + m[11],
];

// Vanilla model space to world space and back.
const F = chain(T(0, 24, 0), S(-1, -1, 1));
const F_INV = chain(S(-1, -1, 1), T(0, -24, 0));
// A transform in model space (a ModelRenderer's), as one in world space.
const fromModel = (m) => chain(F, m, F_INV);
// A ModelRenderer's own transform: its rotation point, then Z, Y, X (degrees).
const part = ([px, py, pz], [ax, ay, az] = [0, 0, 0]) => chain(T(px, py, pz), Rz(az), Ry(ay), Rx(ax));

// ---- scene building ----

// A scene is a list of quads and triangles: { points: [[x, y, z]], uvs: [[u, v]] (0-1), texture, cull }.

const FACES = ["north", "south", "east", "west", "up", "down"];

// Face UVs as { face: [u, v, width, height] } in texture pixels, from a cube's "uv" (GeckoLib's rules).
function faceUvs(uv, size, mirror) {
  const out = {};
  if (Array.isArray(uv)) {
    const [u, v] = uv.map(Number);
    const [w, h, d] = size.map((n) => Math.floor(n));
    out.east = [u, v + d, d, h];
    out.north = [u + d, v + d, w, h];
    out.west = [u + d + w, v + d, d, h];
    out.south = [u + d + w + d, v + d, w, h];
    out.up = [u + d, v, w, d];
    out.down = [u + d + w, v + d, w, -d];
    if (mirror) {
      for (const f of Object.values(out)) {
        f[0] += f[2];
        f[2] = -f[2];
      }
      [out.east, out.west] = [out.west, out.east];
    }
    return out;
  }
  if (uv && typeof uv === "object") {
    for (const face of FACES) {
      const f = uv[face];
      if (!f || typeof f !== "object" || !Array.isArray(f.uv)) continue;
      const size2 = Array.isArray(f.uv_size) ? f.uv_size : [0, 0];
      out[face] = [Number(f.uv[0]) || 0, Number(f.uv[1]) || 0, Number(size2[0]) || 0, Number(size2[1]) || 0];
    }
  }
  return out;
}

// Corners top-left, top-right, bottom-right, bottom-left as seen from outside the face.
function corners(face, x1, x2, y1, y2, z1, z2) {
  switch (face) {
    case "north": return [[x2, y2, z1], [x1, y2, z1], [x1, y1, z1], [x2, y1, z1]];
    case "south": return [[x1, y2, z2], [x2, y2, z2], [x2, y1, z2], [x1, y1, z2]];
    case "east": return [[x2, y2, z2], [x2, y2, z1], [x2, y1, z1], [x2, y1, z2]];
    case "west": return [[x1, y2, z1], [x1, y2, z2], [x1, y1, z2], [x1, y1, z1]];
    case "up": return [[x1, y2, z1], [x2, y2, z1], [x2, y2, z2], [x1, y2, z2]];
    default: return [[x1, y1, z2], [x2, y1, z2], [x2, y1, z1], [x1, y1, z1]];
  }
}

// A box from x1..x2 (world axes, before m), its faces textured from uvs (texture pixels of tw x th).
function addBox(scene, m, [x1, x2, y1, y2, z1, z2], uvs, texture, tw, th, cull) {
  for (const face of FACES) {
    const uv = uvs[face];
    if (!uv) continue;
    const u0 = uv[0] / tw, v0 = uv[1] / th, u1 = (uv[0] + uv[2]) / tw, v1 = (uv[1] + uv[3]) / th;
    scene.push({
      points: corners(face, x1, x2, y1, y2, z1, z2).map((p) => apply(m, p)),
      uvs: [[u0, v0], [u1, v0], [u1, v1], [u0, v1]],
      texture,
      cull,
    });
  }
}

// A vanilla ModelBox: addBox(x, y, z, w, h, d, inflate) at texture u, v, under the model-space transform m.
function addModelBox(scene, texture, tw, th, [u, v], [x, y, z], [w, h, d], inflate, mirror, m, cull = true) {
  // The box in world axes (F's flip of model space), so GeckoLib's box-UV faces line up with vanilla's.
  const extent = [-(x + w + inflate), -(x - inflate), 24 - (y + h + inflate), 24 - (y - inflate), z - inflate, z + d + inflate];
  addBox(scene, fromModel(m), extent, faceUvs([u, v], [w, h, d], mirror), texture, tw, th, cull);
}

// Minecraft forces the base layer of a skin opaque; only the outer layer can be see-through.
function opaqueSkin(skin) {
  const data = Uint8Array.from(skin.data);
  const areas = [[0, 0, 32, 16], [0, 16, 64, 32]];
  if (skin.height === 64) areas.push([16, 48, 48, 64]);
  for (const [ax, ay, bx, by] of areas) {
    for (let y = ay; y < by; y++) for (let x = ax; x < bx; x++) data[(y * 64 + x) * 4 + 3] = 255;
  }
  return { ...skin, data };
}

// A plain stand-in skin (for a player with the default skin, or when Mojang can't be reached).
function plainSkin() {
  const data = new Uint8Array(64 * 64 * 4);
  const fill = (ax, ay, bx, by, [r, g, b]) => {
    for (let y = ay; y < by; y++) {
      for (let x = ax; x < bx; x++) data.set([r, g, b, 255], (y * 64 + x) * 4);
    }
  };
  const skinTone = [201, 162, 126], shirt = [60, 143, 143], trousers = [61, 61, 143];
  fill(0, 0, 32, 16, skinTone);
  fill(16, 16, 40, 32, shirt);
  fill(40, 16, 56, 32, skinTone);
  fill(32, 48, 48, 64, skinTone);
  fill(0, 16, 16, 32, trousers);
  fill(16, 48, 32, 64, trousers);
  return { width: 64, height: 64, data };
}

// Feminine (Female) Gender Mod's breasts, as its GenderLayer draws them at rest: a 4x5x3 box each
// (no back), textured from the body's front, moved, turned out and tilted by the player's settings.
// Each face's UVs as [x1, y1, x2, y2], in the order +X, -X, top, bottom, front (model space).
const BREAST_UVS = {
  skinLeft: [[24, 21, 27, 26], [16, 21, 20, 26], [20, 17, 24, 21], [20, 25, 24, 27], [20, 21, 24, 26]],
  skinRight: [[28, 21, 32, 26], [21, 21, 24, 26], [24, 17, 28, 21], [24, 25, 28, 27], [24, 21, 28, 26]],
  overlayLeft: [null, [17, 37, 20, 42], [20, 34, 24, 37], [20, 41, 24, 44], [20, 37, 24, 42]],
  overlayRight: [[28, 37, 31, 42], null, [24, 34, 28, 37], [24, 41, 28, 44], [24, 37, 28, 42]],
};

function addBreastBox(scene, tex, x, uvs, m) {
  const [x1, x2, y1, y2, z1, z2] = [x, x + 4, 0, 5, 0, 3];
  const v = {
    a: [x2, y1, z1], b: [x2, y2, z1], c: [x1, y2, z1], d: [x1, y1, z2],
    e: [x2, y1, z2], f: [x2, y2, z2], g: [x1, y2, z2], h: [x1, y1, z1],
  };
  const quads = [[v.e, v.a, v.b, v.f], [v.h, v.d, v.g, v.c], [v.e, v.d, v.h, v.a], [v.b, v.c, v.g, v.f], [v.a, v.h, v.c, v.b]];
  const world = chain(F, m); // These corners are in model space.
  quads.forEach((corners, i) => {
    const uv = uvs[i];
    if (!uv) return;
    const [u1, v1, u2, v2] = [uv[0] / 64, uv[1] / tex.height, uv[2] / 64, uv[3] / tex.height];
    scene.push({ points: corners.map((p) => apply(world, p)), uvs: [[u2, v1], [u1, v1], [u1, v2], [u2, v2]], texture: tex, cull: false });
  });
}

// breasts: { size, offset: [x, y, z], cleavage, uniboob, bounce } from the mod's cloud profile.
function addBreasts(scene, tex, breasts) {
  const round1 = (n) => Math.round(n * 10) / 10;
  const size = breasts.size;
  let shown = Math.min(size * 1.5, 0.7);
  if (size > 0.7) shown = size;
  if (shown < 0.02) return;
  shown += 0.5 * Math.abs(size - 0.7) * 2;
  const tilt = Math.min(shown, 1);
  const outward = Math.min(Math.round(breasts.cleavage * 100), 10);
  const [ox, oy, oz] = breasts.offset;
  for (const left of [true, false]) {
    const side = (n) => (left ? n : -n);
    // The mod's transform (blocks there, pixels here): offsets, bounce lift, outward turn, then the
    // downward tilt (plus the breathing animation's resting 0.45 degrees).
    const m = chain(
      T(side(round1(ox)), 0.9 - round1(oy), 1 - size - 2 - round1(oz) * 0.68),
      breasts.bounce ? T(0, -0.56 * shown, 0) : IDENTITY,
      Ry(side(outward)),
      Rx(-35 * tilt + 0.45),
      S(0.9995, 1, 1),
    );
    const x = left ? -4 : 0;
    addBreastBox(scene, tex, x, left ? BREAST_UVS.skinLeft : BREAST_UVS.skinRight, m);
    if (tex.height === 64) {
      addBreastBox(scene, tex, x, left ? BREAST_UVS.overlayLeft : BREAST_UVS.overlayRight, chain(m, T(0, 0, -0.24), S(1.05)));
    }
  }
}

// The player, standing as at rest with arms a little out. skin: a decoded PNG (64x64 or 64x32) or null.
function addPlayer(scene, skin, slim, breasts = null) {
  const tex = skin && skin.width === 64 && (skin.height === 64 || skin.height === 32) ? opaqueSkin(skin) : plainSkin();
  const modern = tex.height === 64;
  const th = tex.height;
  const box = (uv, from, size, inflate, mirror, m) => addModelBox(scene, tex, 64, th, uv, from, size, inflate, mirror, m);
  const head = part([0, 0, 0]);
  box([0, 0], [-4, -8, -4], [8, 8, 8], 0, false, head);
  box([32, 0], [-4, -8, -4], [8, 8, 8], 0.5, false, head);
  const body = part([0, 0, 0]);
  box([16, 16], [-4, 0, -2], [8, 12, 4], 0, false, body);
  if (modern) box([16, 32], [-4, 0, -2], [8, 12, 4], 0.25, false, body);
  const armW = slim ? 3 : 4;
  const armY = slim ? 2.5 : 2;
  const rightArm = part([-5, armY, 0], [0, 0, 5]);
  const leftArm = part([5, armY, 0], [0, 0, -5]);
  box([40, 16], [-3, -2, -2], [armW, 12, 4], 0, false, rightArm);
  if (modern) box([40, 32], [-3, -2, -2], [armW, 12, 4], 0.25, false, rightArm);
  box(modern ? [32, 48] : [40, 16], [-1, -2, -2], [armW, 12, 4], 0, !modern, leftArm);
  if (modern) box([48, 48], [-1, -2, -2], [armW, 12, 4], 0.25, false, leftArm);
  const rightLeg = part([-1.9, 12, 0]);
  const leftLeg = part([1.9, 12, 0]);
  box([0, 16], [-2, 0, -2], [4, 12, 4], 0, false, rightLeg);
  if (modern) box([0, 32], [-2, 0, -2], [4, 12, 4], 0.25, false, rightLeg);
  box(modern ? [16, 48] : [0, 16], [-2, 0, -2], [4, 12, 4], 0, !modern, leftLeg);
  if (modern) box([0, 48], [-2, 0, -2], [4, 12, 4], 0.25, false, leftLeg);
  if (breasts) addBreasts(scene, tex, breasts);
}

// A cape (64x32 layout, any scale, frames stacked top to bottom) as at rest, showing one frame.
function addCape(scene, cape, frames, frame = 0) {
  const m = chain(T(0, 0, 2), Rx(6), Ry(180));
  addModelBox(scene, cape, 64, 32 * frames, [0, 32 * frame], [-5, 0, -1], [10, 16, 1], 0, false, m);
}

// 1.9's elytra at rest (two 10x20x2 wings on a 64x32 texture), drawn from both sides.
function addElytra(scene, texture) {
  const wing = (x, angleZ, from, mirror) => {
    const m = chain(T(0, 0, 2), part([x, 0, 0], [15, 0, angleZ]));
    addModelBox(scene, texture, 64, 32, [22, 0], from, [10, 20, 2], 1, mirror, m, false);
  };
  wing(5, -15, [-10, 0, 0], false);
  wing(-5, 15, [0, 0, 0], true);
}

// A Blockbench (Bedrock geometry) model, as the mod draws it: in world space as authored.
function addGeo(scene, json, texture) {
  const geo = json?.["minecraft:geometry"]?.[0];
  if (!geo) throw new Error("no minecraft:geometry");
  const tw = Number(geo.description?.texture_width) || 64;
  const th = Number(geo.description?.texture_height) || 64;
  const vec = (v) => (Array.isArray(v) ? [0, 1, 2].map((i) => Number(v[i]) || 0) : [0, 0, 0]);
  const bones = Array.isArray(geo.bones) ? geo.bones.filter((b) => b && typeof b.name === "string") : [];
  const byName = new Map(bones.map((b) => [b.name, b]));
  const matrices = new Map();
  // A bone's transform: its parents', then about its pivot (X mirrored) Z, then -Y, then -X.
  const matrixOf = (bone, depth = 0) => {
    if (matrices.has(bone)) return matrices.get(bone);
    const parent = byName.get(bone.parent);
    const base = parent && parent !== bone && depth < 64 ? matrixOf(parent, depth + 1) : IDENTITY;
    const [px, py, pz] = vec(bone.pivot);
    const [rx, ry, rz] = vec(bone.rotation);
    const m = chain(base, T(-px, py, pz), Rz(rz), Ry(-ry), Rx(-rx), T(px, -py, -pz));
    matrices.set(bone, m);
    return m;
  };
  for (const bone of bones) {
    const m = matrixOf(bone);
    for (const cube of Array.isArray(bone.cubes) ? bone.cubes : []) {
      if (!cube || typeof cube !== "object") continue;
      const origin = vec(cube.origin), size = vec(cube.size);
      const inflate = Number(cube.inflate) || 0;
      const extent = [
        -(origin[0] + size[0]) - inflate, -origin[0] + inflate,
        origin[1] - inflate, origin[1] + size[1] + inflate,
        origin[2] - inflate, origin[2] + size[2] + inflate,
      ];
      const [cx, cy, cz] = vec(cube.pivot);
      const [rx, ry, rz] = vec(cube.rotation);
      const cm = chain(m, T(-cx, cy, cz), Rz(rz), Ry(-ry), Rx(-rx), T(cx, -cy, -cz));
      addBox(scene, cm, extent, faceUvs(cube.uv, size, cube.mirror === true), texture, tw, th, false);
    }
  }
}

// An OBJ (Blockbench units: blocks, Y up, feet at the origin) hung from the head, body or feet and
// placed as set on the admin page, as the mod's ServerItemRenderer does.
function addObj(scene, text, texture, item) {
  const positions = [], uvs = [];
  const pick = (list, index, fallback) => {
    let i = Number.parseInt(index, 10);
    if (!Number.isFinite(i)) return fallback;
    i = i < 0 ? list.length + i : i - 1;
    return list[i] ?? fallback;
  };
  const [ox, oy, oz] = item.offset ?? [0, 0, 0];
  const [pitch, yaw, roll] = item.rotation ?? [0, 0, 0];
  const scale = item.scale ?? 1;
  const pivot = item.attach === "feet" ? 0 : 24;
  const m = chain(T(0, pivot, 0), T(ox, oy, oz), Rz(roll), Ry(yaw), Rx(pitch), S(scale), T(0, -pivot, 0), S(16));
  let faces = 0;
  for (const raw of text.split("\n")) {
    const p = raw.trim().split(/\s+/);
    if (p[0] === "v") positions.push([Number(p[1]) || 0, Number(p[2]) || 0, Number(p[3]) || 0]);
    else if (p[0] === "vt") uvs.push([Number(p[1]) || 0, 1 - (Number(p[2]) || 0)]);
    else if (p[0] === "f" && p.length >= 4) {
      if (++faces > 200_000) break;
      const refs = p.slice(1).map((ref) => ref.split("/"));
      const points = refs.map((r) => apply(m, pick(positions, r[0], [0, 0, 0])));
      const coords = refs.map((r) => (r[1] ? pick(uvs, r[1], [0, 0]) : [0, 0]));
      for (let i = 1; i < refs.length - 1; i++) {
        scene.push({ points: [points[0], points[i], points[i + 1]], uvs: [coords[0], coords[i], coords[i + 1]], texture, cull: false });
      }
    }
  }
}

// ---- rasterising ----

const ALPHA_CUTOFF = 26; // Minecraft's 0.1

// Draws the scene from each view side by side: [{ yaw, pitch }], degrees (yaw 180 faces the player).
// Returns an RGBA image (transparent background, a soft shadow under the feet).
function draw(scene, views, cellW, cellH, ss = 3) {
  const W = cellW * views.length * ss, H = cellH * ss;
  const colour = new Float32Array(W * H * 4);
  const depth = new Float32Array(W * H).fill(Infinity);
  const viewMatrices = views.map(({ yaw, pitch }) => chain(Rx(pitch), Ry(yaw)));
  // One scale for every view, fitted so the tallest view fills its cell with a margin.
  let fit = Infinity;
  const bounds = viewMatrices.map((vm) => {
    let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
    for (const prim of scene) {
      for (const p of prim.points) {
        const [x, y] = apply(vm, p);
        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
      }
    }
    fit = Math.min(fit, (cellW * ss * 0.86) / Math.max(1, maxX - minX), (cellH * ss * 0.86) / Math.max(1, maxY - minY));
    return { minX, maxX, minY, maxY };
  });
  // Light from over the viewer's left shoulder.
  const light = (() => {
    const l = [-0.45, 0.6, 0.66];
    const n = Math.hypot(...l);
    return l.map((c) => c / n);
  })();

  views.forEach((_, v) => {
    const vm = viewMatrices[v];
    const b = bounds[v];
    const cx = (v + 0.5) * cellW * ss - ((b.minX + b.maxX) / 2) * fit;
    const cy = (cellH * ss) / 2 + ((b.minY + b.maxY) / 2) * fit;
    const toScreen = (p) => {
      const [x, y, z] = apply(vm, p);
      return [cx + x * fit, cy - y * fit, -z]; // Smaller depth is nearer (the viewer is at +Z).
    };

    // The shadow: an ellipse on the ground under the feet, drawn behind everything.
    const feet = toScreen([0, 0, 0]);
    const rx = 11 * fit, ry = 11 * fit * Math.abs(Math.sin(rad(views[v].pitch))) + 1;
    for (let y = Math.floor(feet[1] - ry); y <= feet[1] + ry; y++) {
      for (let x = Math.floor(feet[0] - rx); x <= feet[0] + rx; x++) {
        if (x < v * cellW * ss || x >= (v + 1) * cellW * ss || y < 0 || y >= H) continue;
        const d = ((x - feet[0]) / rx) ** 2 + ((y - feet[1]) / ry) ** 2;
        if (d >= 1) continue;
        colour[(y * W + x) * 4 + 3] = 0.32 * (1 - d);
      }
    }

    for (const prim of scene) {
      const pts = prim.points.map(toScreen);
      // The face's normal in view space, for culling and light.
      const world = prim.points.map((p) => apply(vm, p));
      const e1 = world[1].map((c, i) => c - world[0][i]);
      const e2 = world[2].map((c, i) => c - world[0][i]);
      let normal = [e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0]];
      const length = Math.hypot(...normal);
      if (length < 1e-9) {
        if (prim.points.length === 4) {
          // A degenerate first triangle (a flattened face): try the other half.
          const e3 = world[3].map((c, i) => c - world[0][i]);
          normal = [e2[1] * e3[2] - e2[2] * e3[1], e2[2] * e3[0] - e2[0] * e3[2], e2[0] * e3[1] - e2[1] * e3[0]];
        }
      }
      const nLength = Math.hypot(...normal) || 1;
      // Corners go clockwise seen from outside, so the outward normal is minus that cross product.
      let outward = normal.map((c) => -c / nLength);
      const facing = outward[2]; // The viewer is at +Z.
      if (prim.cull && facing < 0) continue;
      if (facing < 0) outward = outward.map((c) => -c); // Its back is what shows: light that side.
      const lit = outward[0] * light[0] + outward[1] * light[1] + outward[2] * light[2];
      const shade = 0.58 + 0.42 * Math.max(0, lit);
      for (let i = 1; i < pts.length - 1; i++) {
        triangle(pts[0], pts[i], pts[i + 1], prim.uvs[0], prim.uvs[i], prim.uvs[i + 1], prim.texture, shade,
          colour, depth, W, H, v * cellW * ss, (v + 1) * cellW * ss);
      }
    }
  });

  // Down to size, averaging ss x ss samples (colours weighted by their coverage).
  const w = cellW * views.length, h = cellH;
  const out = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      let r = 0, g = 0, bl = 0, a = 0;
      for (let sy = 0; sy < ss; sy++) {
        for (let sx = 0; sx < ss; sx++) {
          const o = ((y * ss + sy) * W + x * ss + sx) * 4;
          const alpha = colour[o + 3];
          r += colour[o] * alpha;
          g += colour[o + 1] * alpha;
          bl += colour[o + 2] * alpha;
          a += alpha;
        }
      }
      const o = (y * w + x) * 4;
      if (a > 0) {
        out[o] = Math.round(r / a);
        out[o + 1] = Math.round(g / a);
        out[o + 2] = Math.round(bl / a);
      }
      out[o + 3] = Math.round((a / (ss * ss)) * 255);
    }
  }
  return { width: w, height: h, data: out };
}

function triangle(p0, p1, p2, t0, t1, t2, texture, shade, colour, depth, W, H, minClipX, maxClipX) {
  const area = (p1[0] - p0[0]) * (p2[1] - p0[1]) - (p2[0] - p0[0]) * (p1[1] - p0[1]);
  if (Math.abs(area) < 1e-9) return;
  const minX = Math.max(minClipX, Math.floor(Math.min(p0[0], p1[0], p2[0])));
  const maxX = Math.min(maxClipX - 1, Math.ceil(Math.max(p0[0], p1[0], p2[0])));
  const minY = Math.max(0, Math.floor(Math.min(p0[1], p1[1], p2[1])));
  const maxY = Math.min(H - 1, Math.ceil(Math.max(p0[1], p1[1], p2[1])));
  const tw = texture.width, th = texture.height, tex = texture.data;
  for (let y = minY; y <= maxY; y++) {
    const py = y + 0.5;
    for (let x = minX; x <= maxX; x++) {
      const px = x + 0.5;
      const w0 = ((p1[0] - px) * (p2[1] - py) - (p2[0] - px) * (p1[1] - py)) / area;
      const w1 = ((p2[0] - px) * (p0[1] - py) - (p0[0] - px) * (p2[1] - py)) / area;
      const w2 = 1 - w0 - w1;
      if (w0 < -1e-6 || w1 < -1e-6 || w2 < -1e-6) continue;
      const z = w0 * p0[2] + w1 * p1[2] + w2 * p2[2];
      const i = y * W + x;
      if (z >= depth[i]) continue;
      // Orthographic, so plain interpolation is perspective-correct.
      const u = w0 * t0[0] + w1 * t1[0] + w2 * t2[0];
      const v = w0 * t0[1] + w1 * t1[1] + w2 * t2[1];
      let r, g, b, a;
      if (texture.smooth) {
        // Blended between the four nearest texels (by their opacity), like the game's linear filter.
        const fx = u * tw - 0.5, fy = v * th - 0.5;
        const x0 = Math.floor(fx), y0 = Math.floor(fy);
        const ax = fx - x0, ay = fy - y0;
        r = g = b = a = 0;
        for (let k = 0; k < 4; k++) {
          const sx = Math.min(tw - 1, Math.max(0, x0 + (k & 1))), sy = Math.min(th - 1, Math.max(0, y0 + (k >> 1)));
          const weight = ((k & 1) ? ax : 1 - ax) * ((k >> 1) ? ay : 1 - ay);
          const s = (sy * tw + sx) * 4;
          const wa = weight * tex[s + 3];
          r += tex[s] * wa; g += tex[s + 1] * wa; b += tex[s + 2] * wa; a += wa;
        }
        if (a < ALPHA_CUTOFF) continue;
        r /= a; g /= a; b /= a;
      } else {
        const tx = Math.min(tw - 1, Math.max(0, Math.floor(u * tw)));
        const ty = Math.min(th - 1, Math.max(0, Math.floor(v * th)));
        const s = (ty * tw + tx) * 4;
        if (tex[s + 3] < ALPHA_CUTOFF) continue;
        r = tex[s]; g = tex[s + 1]; b = tex[s + 2];
      }
      depth[i] = z;
      const o = i * 4;
      colour[o] = Math.min(255, r * shade);
      colour[o + 1] = Math.min(255, g * shade);
      colour[o + 2] = Math.min(255, b * shade);
      colour[o + 3] = 1;
    }
  }
}

// ---- what the server calls ----

// The views: three quarters from the front, and from the back (where capes, elytras and backpacks are).
const FRONT = { yaw: 180 + 28, pitch: 12 };
const BACK = { yaw: 28, pitch: 12 };

// The player wearing a cosmetic: { type: "image/png" | "image/gif", data: Buffer }. cosmetic is one of
//   { kind: "cape", png, frames, fps, smooth }   { kind: "elytra", texture }   { kind: "geo", model (JSON text), texture }
//   { kind: "obj", model (text), texture, item: { attach, offset, rotation, scale } }   { kind: "none" }
// (PNGs as Buffers). skin: { png: Buffer | null, slim, breasts? } (breasts: see addBreasts).
// An animated cape is drawn once per frame into a looping GIF at its fps; everything else is a PNG.
export function renderCosmetic(cosmetic, skin, { width = 360, height = 460 } = {}) {
  let skinImage = null;
  try {
    skinImage = skin?.png ? decodePng(skin.png) : null;
  } catch {
    skinImage = null;
  }
  // Decoded once, whatever the frame count.
  const texture = cosmetic.kind === "cape" ? decodePng(cosmetic.png)
    : cosmetic.kind === "elytra" || cosmetic.kind === "geo" || cosmetic.kind === "obj" ? decodePng(cosmetic.texture) : null;
  if (texture && cosmetic.kind === "cape" && cosmetic.smooth) texture.smooth = true;
  const model = cosmetic.kind === "geo" ? JSON.parse(cosmetic.model) : cosmetic.model;
  const frames = cosmetic.kind === "cape" ? Math.max(1, cosmetic.frames || 1) : 1;
  const views = cosmetic.kind === "cape" || cosmetic.kind === "elytra" ? [BACK, FRONT] : [FRONT, BACK];
  const sceneFor = (frame) => {
    const scene = [];
    addPlayer(scene, skinImage, !!skin?.slim, skin?.breasts ?? null);
    switch (cosmetic.kind) {
      case "cape": addCape(scene, texture, frames, frame); break;
      case "elytra": addElytra(scene, texture); break;
      case "geo": addGeo(scene, model, texture); break;
      case "obj": addObj(scene, model, texture, cosmetic.item ?? {}); break;
      default: break;
    }
    return scene;
  };
  if (frames < 2) {
    const image = draw(sceneFor(0), views, width, height);
    return { type: "image/png", data: encodePng(image.width, image.height, image.data) };
  }
  const images = [];
  for (let f = 0; f < frames; f++) images.push(draw(sceneFor(f), views, width, height));
  return { type: "image/gif", data: encodeGif(images, cosmetic.fps || 10) };
}

// ---- GIF (for animated capes: Discord plays GIFs in embeds, not APNGs) ----

const BAYER4 = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5];
const GIF_TRANSPARENT = 255;

// RGBA frames of one size into a looping GIF at fps. GIF has on/off transparency only, so soft
// edges and the shadow are dithered (a fixed pattern, so still parts stay still), and one shared
// 255-colour palette is made from every frame. After the first, a frame is only the box where it
// changed, with unchanged pixels left see-through.
export function encodeGif(images, fps) {
  const { width: w, height: h } = images[0];
  const n = w * h;
  // Which pixels are drawn in each frame.
  const opaque = images.map(({ data }) => {
    const out = new Uint8Array(n);
    for (let i = 0; i < n; i++) {
      const x = i % w, y = (i / w) | 0;
      out[i] = data[i * 4 + 3] > (BAYER4[(y & 3) * 4 + (x & 3)] + 0.5) * 16 ? 1 : 0;
    }
    return out;
  });
  const palette = medianCut(images, opaque, GIF_TRANSPARENT);
  const lookup = new Int16Array(1 << 18).fill(-1);
  const nearest = (r, g, b) => {
    const key = ((r >> 2) << 12) | ((g >> 2) << 6) | (b >> 2);
    if (lookup[key] >= 0) return lookup[key];
    let best = 0, bestD = Infinity;
    for (let p = 0; p < palette.length; p++) {
      const [pr, pg, pb] = palette[p];
      const d = (pr - r) ** 2 * 3 + (pg - g) ** 2 * 6 + (pb - b) ** 2;
      if (d < bestD) { bestD = d; best = p; }
    }
    lookup[key] = best;
    return best;
  };
  const indexed = images.map(({ data }, f) => {
    const out = new Uint8Array(n);
    for (let i = 0; i < n; i++) out[i] = opaque[f][i] ? nearest(data[i * 4], data[i * 4 + 1], data[i * 4 + 2]) : GIF_TRANSPARENT;
    return out;
  });

  // Each frame as a box: the changed part over the last frame (kept), or all of it, after clearing
  // the last one, where a pixel has to turn see-through again.
  const parts = indexed.map((pixels, f) => {
    if (f === 0) return { x: 0, y: 0, w, h, pixels, full: true };
    const prev = indexed[f - 1];
    let minX = w, minY = h, maxX = -1, maxY = -1, clears = false;
    for (let i = 0; i < n; i++) {
      if (pixels[i] === prev[i]) continue;
      if (pixels[i] === GIF_TRANSPARENT) clears = true;
      const x = i % w, y = (i / w) | 0;
      if (x < minX) minX = x;
      if (x > maxX) maxX = x;
      if (y < minY) minY = y;
      if (y > maxY) maxY = y;
    }
    if (clears) return { x: 0, y: 0, w, h, pixels, full: true };
    if (maxX < 0) { minX = minY = maxX = maxY = 0; } // The same as the last: one see-through pixel.
    const bw = maxX - minX + 1, bh = maxY - minY + 1;
    const box = new Uint8Array(bw * bh);
    for (let y = 0; y < bh; y++) {
      for (let x = 0; x < bw; x++) {
        const i = (minY + y) * w + minX + x;
        box[y * bw + x] = pixels[i] === prev[i] ? GIF_TRANSPARENT : pixels[i];
      }
    }
    return { x: minX, y: minY, w: bw, h: bh, pixels: box, full: false };
  });

  const out = [];
  const u16 = (v) => out.push(v & 0xff, (v >> 8) & 0xff);
  out.push(...Buffer.from("GIF89a", "latin1"));
  u16(w); u16(h);
  out.push(0xf7, 0, 0); // A 256-colour global palette.
  for (let p = 0; p < 256; p++) out.push(...(palette[p] ?? [0, 0, 0]));
  out.push(0x21, 0xff, 11, ...Buffer.from("NETSCAPE2.0", "latin1"), 3, 1, 0, 0, 0); // Loop forever.
  const chunks = [Buffer.from(out)];
  parts.forEach((part, f) => {
    // Delays in hundredths, rounded so the loop keeps its length.
    const delay = Math.round(((f + 1) * 100) / fps) - Math.round((f * 100) / fps);
    // A frame is cleared after showing when the next one redraws it all, else kept under the next.
    const next = parts[(f + 1) % parts.length];
    const disposal = next.full ? 2 : 1;
    const head = [0x21, 0xf9, 4, (disposal << 2) | 1, delay & 0xff, delay >> 8, GIF_TRANSPARENT, 0, 0x2c];
    head.push(part.x & 0xff, part.x >> 8, part.y & 0xff, part.y >> 8, part.w & 0xff, part.w >> 8, part.h & 0xff, part.h >> 8, 0, 8);
    chunks.push(Buffer.from(head), subBlocks(lzw(part.pixels, 8)));
  });
  chunks.push(Buffer.from([0x3b]));
  return Buffer.concat(chunks);
}

// Up to `count` colours for the drawn pixels of every frame (median cut on a 5-bit histogram).
function medianCut(images, opaque, count) {
  const sums = new Float64Array(32768 * 4);
  images.forEach(({ data }, f) => {
    for (let i = 0; i < opaque[f].length; i++) {
      if (!opaque[f][i]) continue;
      const r = data[i * 4], g = data[i * 4 + 1], b = data[i * 4 + 2];
      const k = ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3);
      sums[k * 4] += r; sums[k * 4 + 1] += g; sums[k * 4 + 2] += b; sums[k * 4 + 3]++;
    }
  });
  const colours = [];
  for (let k = 0; k < 32768; k++) {
    const c = sums[k * 4 + 3];
    if (c) colours.push([sums[k * 4] / c, sums[k * 4 + 1] / c, sums[k * 4 + 2] / c, c]);
  }
  if (colours.length === 0) return [[0, 0, 0]];
  const boxes = [colours];
  const range = (box, ch) => {
    let lo = Infinity, hi = -Infinity;
    for (const c of box) { lo = Math.min(lo, c[ch]); hi = Math.max(hi, c[ch]); }
    return hi - lo;
  };
  while (boxes.length < count) {
    // Split the box with the widest spread (weighted a little by how many pixels it holds).
    let pick = -1, pickScore = 0, pickCh = 0;
    boxes.forEach((box, i) => {
      if (box.length < 2) return;
      const pixels = box.reduce((s, c) => s + c[3], 0);
      for (let ch = 0; ch < 3; ch++) {
        const score = range(box, ch) * Math.sqrt(pixels);
        if (score > pickScore) { pickScore = score; pick = i; pickCh = ch; }
      }
    });
    if (pick < 0) break;
    const box = boxes[pick].sort((a, b) => a[pickCh] - b[pickCh]);
    const half = box.reduce((s, c) => s + c[3], 0) / 2;
    let acc = 0, cut = 1;
    for (let i = 0; i < box.length - 1; i++) {
      acc += box[i][3];
      if (acc >= half) { cut = i + 1; break; }
    }
    boxes.splice(pick, 1, box.slice(0, cut), box.slice(cut));
  }
  return boxes.map((box) => {
    let r = 0, g = 0, b = 0, c = 0;
    for (const [cr, cg, cb, cc] of box) { r += cr * cc; g += cg * cc; b += cb * cc; c += cc; }
    return [Math.round(r / c), Math.round(g / c), Math.round(b / c)];
  });
}

// GIF's LZW (variable code size, a clear code when the table fills).
function lzw(indices, minCodeSize) {
  const clear = 1 << minCodeSize, eoi = clear + 1;
  let codeSize = minCodeSize + 1, next = eoi + 1;
  let table = new Map();
  const out = [];
  let acc = 0, bits = 0;
  const emit = (code) => {
    acc |= code << bits;
    bits += codeSize;
    while (bits >= 8) { out.push(acc & 0xff); acc >>>= 8; bits -= 8; }
  };
  emit(clear);
  let prefix = indices[0];
  for (let i = 1; i < indices.length; i++) {
    const k = indices[i];
    const key = (prefix << 8) | k;
    const found = table.get(key);
    if (found !== undefined) { prefix = found; continue; }
    emit(prefix);
    if (next === 4096) {
      emit(clear);
      table = new Map();
      codeSize = minCodeSize + 1;
      next = eoi + 1;
    } else {
      if (next >= 1 << codeSize) codeSize++;
      table.set(key, next++);
    }
    prefix = k;
  }
  emit(prefix);
  emit(eoi);
  if (bits > 0) out.push(acc & 0xff);
  return out;
}

// Data in GIF's length-prefixed blocks of up to 255 bytes, then an empty one.
function subBlocks(bytes) {
  const out = Buffer.alloc(bytes.length + Math.ceil(bytes.length / 255) + 1);
  let o = 0;
  for (let i = 0; i < bytes.length; i += 255) {
    const size = Math.min(255, bytes.length - i);
    out[o++] = size;
    for (let j = 0; j < size; j++) out[o++] = bytes[i + j];
  }
  out[o++] = 0;
  return out.subarray(0, o);
}

// Started as a worker (by the server, so a big model doesn't hold up syncs): render workerData.render.
if (!isMainThread && workerData?.render) {
  const { cosmetic, skin } = workerData.render;
  const buffers = (o) => Object.fromEntries(Object.entries(o ?? {}).map(([k, v]) => [k, v instanceof Uint8Array ? Buffer.from(v) : v]));
  try {
    parentPort.postMessage(renderCosmetic(buffers(cosmetic), skin && buffers(skin)));
  } catch (e) {
    parentPort.postMessage({ error: e.message });
  }
}
