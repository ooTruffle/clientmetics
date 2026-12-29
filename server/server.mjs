// The Clientmetics recolour server: Clientmetics users pick a colour for the cosmetics they wear,
// and look up the colours of the Clientmetics users around them. No dependencies - Node 18+ only.
//
//   POST /v1/login  { name, serverId }  -> { token, uuid, expiresIn }
//        after the client did a Mojang session server join with serverId (checked via hasJoined)
//   POST /v1/sync   { colours?: { key: "#rrggbb" }, wear?: { extra: { jingle } }, lookup: [uuid] }
//                   -> { colours: { uuid: { key: "#rrggbb" } }, wear: { uuid: { extra: { jingle } } }, granted: [extra] }
//        (Authorization: Bearer <token>) - refreshes our presence; when colours is sent it replaces
//        all of ours, and when wear is sent it replaces what we wear (only extras granted to us count).
//        Answers only for players whose mod is live (synced in the last PRESENCE_TTL_MS).
//   POST /v1/leave  -> drops our presence
//   GET  /health    -> ok
//   GET  /v1/capes/<id>.png -> an uploaded cape (public; the sync says who wears which)
//   GET  /v1/capes/<id>.mask.png -> the recolour mask it uses, if any (public)
//        The sync also takes cape?: id | null (your pick) and answers capes: { uuid: cape },
//        cape (yours) and available: [cape] (the capes you may pick), a cape being { id, name, hash, fps,
//        variantOf?, recolourable?, mask?, swatch?, smooth? } (smooth: drawn with linear filtering; swatch: "#rrggbb", the colour of its icon on the
//        wardrobe card when it has variants, instead of the average of its outside; variantOf: the main cape it's a variant of, which gives its
//        access; recolourable: players may pick its colours (uploading a mask turns it on); mask: the
//        sha256 of its recolour mask).
//        A recolour mask is a PNG one frame (or the whole cape) in size: each opaque colour in it is a
//        section that recolours on its own, numbered by where it first shows up (row by row). The
//        colours are synced like the others under "cmcape:<main>" (the first section, or the whole cape
//        without a mask) and "cmcape:<main>~<n>" (section n+1), <main> being the main cape, so a
//        cape's variants share their colours. A variant with no mask of its own uses its main cape's.
//   GET  /v1/items/<sha256>  -> one file of an uploaded cosmetic (public; the sync names them by hash)
//        The sync also takes items?: [id] (your picks, one per slot) and answers items: { uuid: [item] }
//        and availableItems: [item], an item being { id, type, name, slot, attach, offset, rotation,
//        scale, model?, texture, animation? } with each file as its sha256.
//   GET  /v1/assets          -> { files: { name: sha256 } }: this mod's own cosmetic files in ASSETS_DIR
//   GET  /v1/assets/<name>   -> one of them (public; the mod caches them by hash)
//   GET  /admin             -> the admin page (admin.html), behind the browser's password prompt
//   GET  /admin/capes, POST /admin/capes, /admin/capes/delete, POST /admin/resolve, /admin/skin,
//        GET|POST /admin/items, POST /admin/items/delete, GET /admin/render, POST /admin/announce,
//        GET /admin/clients, POST /admin/limits
//        (HTTP Basic auth with password = ADMIN_PASSWORD, or Authorization: Bearer <ADMIN_PASSWORD>
//        for upload-cape.mjs) - what the page uses
//
// A key names a cosmetic. The mod applies a colour only while the player wears that cosmetic.
//
// The bell collar and the two ArkoSharks are ordinary items (below), made the first time this
// version starts from the files in ASSETS_DIR and the access settings in EXTRAS_FILE (or, before
// that, GRANTS_FILE). Older mod versions call them "extras": for them the sync still answers
// granted: [extra] and wear: { uuid: { extra: { jingle } } } from those items, and takes their
// wear, so old and new versions see each other's.
//
// Capes are PNGs in CAPES_DIR (<id>.png) with their settings in CAPES_FILE:
//   { "capes": { id: { name, fps, enabled, anyone, allowed: [{ uuid, name }], variantOf?, recolourable?, swatch?, smooth? } },
//     "players": { uuid: id } }
// A player may pick a cape that's enabled and either open to anyone or lists them; "players" is
// what each player picked (written by the server). Both are read again within 30 s of a change.
//
// Other uploaded cosmetics (items) are in ITEMS_DIR/<id>/ with their settings in ITEMS_FILE:
//   { "items": { id: { type, name, slot, attach, offset, rotation, scale, enabled, anyone, allowed } },
//     "players": { uuid: [id] }, "quiet": [uuid] }
// type is geo (a Blockbench/GeckoLib model.geo.json, texture.png and optional animation.json),
// obj (model.obj and texture.png), elytra (texture.png in the vanilla elytra layout), collar (the
// bell collar: bell.png, clasp.png, strap.png and up to four jingles, sound1-4.ogg) or plush (the
// ArkoShark Plush model's texture.png). A player wears at most one per slot. "quiet" lists the
// players whose collars don't jingle. Both are read again within 30 s of a change.
//
// Written to disk: each player's chosen colours, in COLOURS_FILE, and cape settings and picks in
// CAPES_FILE (with the names the admin typed for allowed players), and the players' rate limits in
// LIMITS_FILE. No IPs. The user agents the admin page lists are kept in memory.
// What players wear is kept in memory; the mod sends it again after logging in.

import { createServer } from "node:http";
import { createHash, randomBytes, timingSafeEqual } from "node:crypto";
import { mkdirSync, readFileSync, readdirSync, renameSync, rmSync, statSync, unlinkSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { Worker } from "node:worker_threads";
import { decodePng, encodePng, upscale } from "./render.mjs";

const HOST = process.env.HOST ?? "127.0.0.1";
const PORT = Number(process.env.PORT ?? 8788);
// Behind a Cloudflare Tunnel every request comes from cloudflared, so the real address is in
// CF-Connecting-IP. It's only believed from TRUSTED_PROXIES (this machine by default).
const TRUST_CF = (process.env.TRUST_CF ?? "1") === "1";
const TRUSTED_PROXIES = new Set(["127.0.0.1", "::1", ...(process.env.TRUSTED_PROXIES ?? "").split(",")]
  .map((ip) => ip.trim())
  .filter(Boolean)
  .flatMap((ip) => (ip.includes(":") ? [ip] : [ip, `::ffff:${ip}`])));
const COLOURS_FILE = process.env.COLOURS_FILE ?? fileURLToPath(new URL("./colours.json", import.meta.url));
const GRANTS_FILE = process.env.GRANTS_FILE ?? fileURLToPath(new URL("./grants.json", import.meta.url));
// Only read once, to make the bell collar and ArkoShark items (see migrateExtras).
const EXTRAS_FILE = process.env.EXTRAS_FILE ?? fileURLToPath(new URL("./extras.json", import.meta.url));
// The ids older mod versions know as "extras"; they draw them themselves, from ASSETS_DIR.
const LEGACY_EXTRAS = ["bell_collar", "arkoshark", "arkoshark_tech"];
// The bell collar's and ArkoSharks' files for older mod versions (and where their items were made
// from). Replacing one here only changes it for those versions; newer ones use the items.
const ASSETS_DIR = process.env.ASSETS_DIR ?? fileURLToPath(new URL("./assets/", import.meta.url));
const ASSET_NAME_RE = /^[a-z0-9_-]{1,64}(\/[a-z0-9_-]{1,64}){0,3}\.(png|obj|ogg|mcmeta|json)$/;
const MAX_ASSET_BYTES = 8 * 1024 * 1024;
const CAPES_DIR = process.env.CAPES_DIR ?? fileURLToPath(new URL("./capes/", import.meta.url));
const CAPES_FILE = process.env.CAPES_FILE ?? fileURLToPath(new URL("./capes.json", import.meta.url));
// Other uploaded cosmetics: each in ITEMS_DIR/<id>/ (the files named in ITEM_TYPES), settings in ITEMS_FILE.
const ITEMS_DIR = process.env.ITEMS_DIR ?? fileURLToPath(new URL("./items/", import.meta.url));
const ITEMS_FILE = process.env.ITEMS_FILE ?? fileURLToPath(new URL("./items.json", import.meta.url));
// What each kind of upload is made of. "required" files must be there for it to be handed out.
const ITEM_TYPES = {
  geo: { label: "Blockbench model", files: { model: "model.geo.json", texture: "texture.png", animation: "animation.json" }, required: ["model", "texture"] },
  obj: { label: "OBJ model", files: { model: "model.obj", texture: "texture.png" }, required: ["model", "texture"] },
  elytra: { label: "Elytra", files: { texture: "texture.png" }, required: ["texture"] },
  collar: {
    label: "Bell collar",
    files: { bell: "bell.png", clasp: "clasp.png", strap: "strap.png", sound1: "sound1.ogg", sound2: "sound2.ogg", sound3: "sound3.ogg", sound4: "sound4.ogg" },
    required: ["bell", "clasp", "strap"],
  },
  plush: { label: "ArkoShark Plush model", files: { texture: "texture.png" }, required: ["texture"] },
};
// A player wears at most one cosmetic per slot.
const ITEM_SLOTS = ["hat", "face", "neck", "back", "wings", "body", "legs", "feet", "left_shoulder", "right_shoulder"];
// Where a model hangs from. geo "bones": bones named head, body, right_arm ... follow those parts.
const ITEM_ATTACH = { geo: ["bones", "head", "body"], obj: ["head", "body", "feet"], elytra: ["body"], collar: ["body"], plush: ["body"] };
const MAX_ITEM_FILE = 4 * 1024 * 1024;
const MAX_ITEM_TEXTURE = 4096;
const MAX_ITEMS_WORN = ITEM_SLOTS.length;
// Turns on the /admin cape manager page and the endpoints behind it (and upload-cape.mjs).
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD ?? "";
const ADMIN_PAGE = readFileSync(new URL("./admin.html", import.meta.url), "utf8");
// Posts each new cape and cosmetic to a Discord channel through this webhook, drawn on DISCORD_SKIN's
// player, once it has been on for DISCORD_DELAY_SECONDS (time to finish setting it up, or take it
// back). ANNOUNCED_FILE lists what was posted, and what was already here when posting began.
const DISCORD_WEBHOOK_URL = checkWebhook(process.env.DISCORD_WEBHOOK_URL);
const DISCORD_SKIN = (process.env.DISCORD_SKIN ?? "ootruffle").trim();
const DISCORD_DELAY_MS = Math.max(0, Number(process.env.DISCORD_DELAY_SECONDS ?? 60) || 0) * 1000;
const ANNOUNCED_FILE = process.env.ANNOUNCED_FILE ?? fileURLToPath(new URL("./announced.json", import.meta.url));

// How many syncs a minute a player may do, set on the admin page.
const LIMITS_FILE = process.env.LIMITS_FILE ?? fileURLToPath(new URL("./limits.json", import.meta.url));
const DEFAULT_PER_MINUTE = 30; // the mod does 12 at most
const MAX_PER_MINUTE = 6000;

const TOKEN_TTL_MS = 6 * 60 * 60 * 1000;
const PRESENCE_TTL_MS = 90 * 1000; // clients sync every 30 s
const SERVER_ID_TTL_MS = 5 * 60 * 1000;
const MAX_BODY = 64 * 1024;
const MAX_ADMIN_BODY = 24 * 1024 * 1024; // base64 uploads: a cape, or a model with its files
const MAX_CAPE_BYTES = 2 * 1024 * 1024;
const MAX_CAPE_WIDTH = 2048;
const MAX_CAPE_FRAMES = 64;
const CAPE_ID_RE = /^[a-z0-9_-]{1,32}$/;
const MAX_LOOKUP = 512;
const MAX_COLOURS = 64;
const KEY_RE = /^(lunar:\d{1,10}|dawn:[A-Za-z0-9_.-]{1,64}|essential:[A-Za-z0-9_.-]{1,64}|labymod:\d{1,10}|clientmetics:[a-z0-9_-]{1,32}|cmcape:[a-z0-9_-]{1,32}(~[1-7])?)$/;
const COLOUR_RE = /^#[0-9a-f]{6}$/;
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

// token -> { uuid, expires }
const tokens = new Map();
// uuid -> expires: players whose mod is running right now
const presence = new Map();
// uuid -> { key: "#rrggbb" }; kept in COLOURS_FILE
const colours = loadColours();
let saveTimer = null;
// uuid -> { extra: { jingle } }: the extras live players are wearing
const wear = new Map();
// cape id -> { hash, fps, bytes, mtime, size }: the PNGs in CAPES_DIR
let capes = new Map();
// cape id -> { name, fps, enabled, anyone, allowed: Map uuid -> name }; from CAPES_FILE
let capeSettings = new Map();
// uuid -> the cape id they picked; from CAPES_FILE, changed by syncs
let capeOwners = new Map();
let capesFileMtime = -1;
let capesSaveTimer = null;
// item id -> { files: { kind: { hash, bytes, mtime, size } } }: what's in ITEMS_DIR for each item
let items = new Map();
// sha256 -> bytes: every item file, for /v1/items/<hash>
let itemFiles = new Map();
// item id -> { type, name, slot, attach, offset, rotation, scale, enabled, anyone, allowed }; from ITEMS_FILE
let itemSettings = new Map();
// uuid -> [item id]: what each player picked; from ITEMS_FILE, changed by syncs
let itemOwners = new Map();
// uuids whose collars don't jingle; in ITEMS_FILE
let itemQuiet = new Set();
// whether the bell collar and ArkoSharks were made into items; in ITEMS_FILE
let itemsMigrated = false;
let itemsFileMtime = -1;
let itemsSaveTimer = null;
// uuid -> { name, at }: names from logins and Mojang lookups (memory only), for the admin page.
// Names the admin page shows are also saved next to the UUIDs in CAPES_FILE and ITEMS_FILE.
const names = new Map();
// uuid -> the Mojang lookup in flight
const nameLookups = new Map();
const NAME_TTL_MS = 24 * 60 * 60 * 1000; // names change: look again after a day
const NAME_RETRY_MS = 60 * 60 * 1000; // a lookup that failed: try again after an hour
// asset name -> { hash, bytes, mtime, size }: the files in ASSETS_DIR
let assets = new Map();
// serverIds already used for a login, so a join can't be replayed
const usedServerIds = new Map();
// rate limit buckets: key -> { count, resetAt }
const buckets = new Map();
// { enabled, perMinute, players: Map uuid -> { name, perMinute } }: the limit for everyone (if
// enabled) and the players who have their own instead; kept in LIMITS_FILE
let limits = loadLimits();
// user agent -> { first, last, requests, limited }: who sent requests since the server started
const agents = new Map();
// uuid -> { agent, last, limited }: the user agent each player last used, and how often they were limited
const players = new Map();
const MAX_AGENTS = 200;
const MAX_AGENT_LENGTH = 200;
const SEEN_TTL_MS = 7 * 24 * 60 * 60 * 1000; // forget agents and players not seen for a week
const STARTED = Date.now();

function loadColours() {
  try {
    const data = JSON.parse(readFileSync(COLOURS_FILE, "utf8"));
    const out = new Map();
    for (const [uuid, map] of Object.entries(data ?? {})) {
      const clean = cleanColours(map);
      if (UUID_RE.test(uuid) && clean) out.set(uuid, clean);
    }
    return out;
  } catch (e) {
    if (e.code !== "ENOENT") console.error(`Couldn't read ${COLOURS_FILE}:`, e);
    return new Map();
  }
}

// The extras (for older mod versions) this player may wear: the legacy items they may use.
function grantsFor(uuid) {
  return new Set(LEGACY_EXTRAS.filter((id) => mayUseItem(uuid, id)));
}

// The extras a player sent that they're granted, as { extra: { jingle } }, or null for none.
function cleanWear(uuid, body) {
  const granted = grantsFor(uuid);
  if (!granted.size || !body || typeof body !== "object" || Array.isArray(body)) return null;
  const out = {};
  let n = 0;
  for (const [id, settings] of Object.entries(body)) {
    if (!granted.has(id)) continue;
    out[id] = { jingle: settings?.jingle !== false };
    n++;
  }
  return n ? out : null;
}

// The size and frame count of a cape PNG, or an error message. A cape is the vanilla 64x32 layout
// at any scale (width a multiple of 64), or a strip of such frames from top to bottom.
function checkCape(bytes) {
  if (bytes.length > MAX_CAPE_BYTES) return { error: `bigger than ${MAX_CAPE_BYTES} bytes` };
  const signature = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  if (bytes.length < 33 || !bytes.subarray(0, 8).equals(signature) || bytes.toString("latin1", 12, 16) !== "IHDR") {
    return { error: "not a PNG" };
  }
  const width = bytes.readUInt32BE(16);
  const height = bytes.readUInt32BE(20);
  if (width < 64 || width > MAX_CAPE_WIDTH || width % 64 !== 0) return { error: `width ${width} isn't a multiple of 64 up to ${MAX_CAPE_WIDTH}` };
  const frameHeight = width / 2;
  if (height % frameHeight !== 0) return { error: `height ${height} isn't a multiple of ${frameHeight} (half the width)` };
  const frames = height / frameHeight;
  if (frames > MAX_CAPE_FRAMES) return { error: `more than ${MAX_CAPE_FRAMES} frames` };
  return { width, height, frames };
}

function cleanFps(value) {
  const fps = Number(value);
  return Number.isFinite(fps) ? Math.max(1, Math.min(60, Math.round(fps))) : 10;
}

// Whether a recolour mask fits a cape: a PNG as wide as it and one frame or the whole cape high.
function checkMask(bytes, cape) {
  if (bytes.length > MAX_CAPE_BYTES) return { error: `mask bigger than ${MAX_CAPE_BYTES} bytes` };
  const signature = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  if (bytes.length < 33 || !bytes.subarray(0, 8).equals(signature) || bytes.toString("latin1", 12, 16) !== "IHDR") {
    return { error: "the mask isn't a PNG" };
  }
  const width = bytes.readUInt32BE(16);
  const height = bytes.readUInt32BE(20);
  if (width !== cape.width || (height !== cape.width / 2 && height !== cape.height)) {
    const sizes = cape.height === cape.width / 2 ? `${cape.width}x${cape.height}`
      : `${cape.width}x${cape.width / 2} (one frame) or ${cape.width}x${cape.height} (the whole cape)`;
    return { error: `the mask is ${width}x${height}: it must be ${sizes}` };
  }
  return { width, height };
}

// This cape's recolour mask (<id>.mask.png), or null if it has none or it doesn't fit.
function loadMask(id, cape, old) {
  const file = join(CAPES_DIR, `${id}.mask.png`);
  try {
    const { mtimeMs, size } = statSync(file);
    if (old && old.mtime === mtimeMs && old.size === size) return old;
    const bytes = readFileSync(file);
    const check = checkMask(bytes, cape);
    if (check.error) {
      console.error(`Ignoring the mask of cape ${id}: ${check.error}`);
      return null;
    }
    return { hash: createHash("sha256").update(bytes).digest("hex"), bytes, mtime: mtimeMs, size };
  } catch (e) {
    if (e.code !== "ENOENT") console.error(`Couldn't read the mask of cape ${id}:`, e.message);
    return null;
  }
}

// Reads CAPES_DIR and CAPES_FILE again where they changed. Bad PNGs, ids and UUIDs are skipped.
function loadCapes(force = false) {
  let names = [];
  try {
    names = readdirSync(CAPES_DIR);
  } catch (e) {
    if (e.code !== "ENOENT") console.error(`Couldn't read ${CAPES_DIR}:`, e.message);
  }
  const next = new Map();
  for (const name of names) {
    if (!name.endsWith(".png")) continue;
    const id = name.slice(0, -4);
    if (!CAPE_ID_RE.test(id)) continue;
    try {
      const file = join(CAPES_DIR, name);
      const { mtimeMs, size } = statSync(file);
      const old = capes.get(id);
      if (!force && old && old.mtime === mtimeMs && old.size === size) {
        next.set(id, { ...old, mask: loadMask(id, old, old.mask) });
        continue;
      }
      const bytes = readFileSync(file);
      const check = checkCape(bytes);
      if (check.error) {
        console.error(`Skipping cape ${name}: ${check.error}`);
        continue;
      }
      const hash = createHash("sha256").update(bytes).digest("hex");
      next.set(id, { hash, bytes, mtime: mtimeMs, size, width: check.width, height: check.height, mask: loadMask(id, check) });
    } catch (e) {
      console.error(`Couldn't read cape ${name}:`, e.message);
    }
  }
  capes = next;

  let mtime = -1;
  try {
    mtime = statSync(CAPES_FILE).mtimeMs;
  } catch (e) {
    if (e.code === "ENOENT") {
      capeOwners = new Map();
      capeSettings = new Map();
      capesFileMtime = -1;
    }
    return;
  }
  if (!force && mtime === capesFileMtime) return;
  try {
    const data = JSON.parse(readFileSync(CAPES_FILE, "utf8"));
    const owners = new Map();
    for (const [raw, id] of Object.entries(data?.players ?? {})) {
      const uuid = raw.toLowerCase();
      if (UUID_RE.test(uuid) && typeof id === "string" && CAPE_ID_RE.test(id)) owners.set(uuid, id);
    }
    const settings = new Map();
    for (const [id, raw] of Object.entries(data?.capes ?? {})) {
      if (CAPE_ID_RE.test(id)) settings.set(id, cleanCapeSettings(id, raw));
    }
    capeOwners = owners;
    capeSettings = settings;
    capesFileMtime = mtime;
    console.log(`Loaded ${CAPES_FILE}: ${capes.size} cape(s), ${owners.size} player(s) wearing one`);
  } catch (e) {
    console.error(`Couldn't read ${CAPES_FILE} (keeping the last good copy):`, e.message);
    capesFileMtime = mtime;
  }
}

// A cape's settings from CAPES_FILE or the admin page, with defaults: enabled, not open to anyone.
function cleanSettings(id, raw, base) {
  const out = base
    ? { ...base, allowed: new Map(base.allowed) }
    : { name: id, fps: 10, enabled: true, anyone: false, allowed: new Map() };
  if (!raw || typeof raw !== "object") return out;
  if (typeof raw.name === "string" && raw.name.trim()) out.name = raw.name.trim().slice(0, 48);
  if (raw.fps !== undefined) out.fps = cleanFps(raw.fps);
  if (typeof raw.enabled === "boolean") out.enabled = raw.enabled;
  if (typeof raw.anyone === "boolean") out.anyone = raw.anyone;
  if (Array.isArray(raw.allowed)) {
    out.allowed = new Map();
    for (const entry of raw.allowed.slice(0, 10_000)) {
      const uuid = (typeof entry === "string" ? entry : entry?.uuid)?.toLowerCase?.();
      if (!uuid || !UUID_RE.test(uuid)) continue;
      const name = typeof entry?.name === "string" && /^\w{1,16}$/.test(entry.name) ? entry.name : null;
      out.allowed.set(uuid, name);
    }
  }
  return out;
}

// Reads ASSETS_DIR again (only files that changed). Names must match ASSET_NAME_RE.
function loadAssets() {
  const next = new Map();
  const walk = (dir, prefix, depth) => {
    let entries;
    try {
      entries = readdirSync(dir, { withFileTypes: true });
    } catch (e) {
      if (e.code !== "ENOENT") console.error(`Couldn't read ${dir}:`, e.message);
      return;
    }
    for (const entry of entries) {
      const name = prefix + entry.name;
      const file = join(dir, entry.name);
      if (entry.isDirectory()) {
        if (depth < 3) walk(file, `${name}/`, depth + 1);
        continue;
      }
      if (!entry.isFile() || !ASSET_NAME_RE.test(name)) continue;
      try {
        const { mtimeMs, size } = statSync(file);
        if (size > MAX_ASSET_BYTES) {
          console.error(`Skipping asset ${name}: bigger than ${MAX_ASSET_BYTES} bytes`);
          continue;
        }
        const old = assets.get(name);
        if (old && old.mtime === mtimeMs && old.size === size) {
          next.set(name, old);
          continue;
        }
        const bytes = readFileSync(file);
        next.set(name, { hash: createHash("sha256").update(bytes).digest("hex"), bytes, mtime: mtimeMs, size });
      } catch (e) {
        console.error(`Couldn't read asset ${name}:`, e.message);
      }
    }
  };
  walk(ASSETS_DIR, "", 0);
  const changed = next.size !== assets.size || [...next].some(([name, a]) => assets.get(name)?.hash !== a.hash);
  assets = next;
  if (changed) console.log(`Loaded ${ASSETS_DIR}: ${next.size} asset(s)`);
}

const ASSET_TYPES = { png: "image/png", ogg: "audio/ogg", obj: "text/plain", mcmeta: "application/json", json: "application/json" };

function writeCapesFile() {
  const players = Object.fromEntries([...capeOwners].sort(([a], [b]) => a.localeCompare(b)));
  const settings = Object.fromEntries([...capeSettings].sort(([a], [b]) => a.localeCompare(b)).map(([id, c]) => [id, {
    name: c.name,
    fps: c.fps,
    enabled: c.enabled,
    anyone: c.anyone,
    allowed: [...c.allowed].map(([uuid, name]) => (name ? { uuid, name } : { uuid })),
    ...(c.variantOf ? { variantOf: c.variantOf } : {}),
    ...(c.recolourable ? { recolourable: true } : {}),
    ...(c.swatch ? { swatch: c.swatch } : {}),
    ...(c.smooth ? { smooth: true } : {}),
  }]));
  try {
    const tmp = `${CAPES_FILE}.tmp`;
    writeFileSync(tmp, `${JSON.stringify({ capes: settings, players }, null, 2)}\n`);
    renameSync(tmp, CAPES_FILE);
    capesFileMtime = statSync(CAPES_FILE).mtimeMs; // Ours: don't read it back in.
  } catch (e) {
    console.error(`Couldn't write ${CAPES_FILE}:`, e);
  }
}

// Straight away for admin changes; picks from syncs are batched.
function saveCapesFile(soon = false) {
  if (!soon) {
    clearTimeout(capesSaveTimer);
    capesSaveTimer = null;
    return writeCapesFile();
  }
  if (capesSaveTimer) return;
  capesSaveTimer = setTimeout(() => {
    capesSaveTimer = null;
    writeCapesFile();
  }, 5_000);
}

// A cape's settings from CAPES_FILE or the admin page: a cape's, plus variantOf (the id of the
// cape it's a variant of, or null) and recolourable (whether players may pick its colour).
function cleanCapeSettings(id, raw, base) {
  const out = cleanSettings(id, raw, base);
  out.recolourable = base?.recolourable ?? false;
  if (raw && typeof raw.recolourable === "boolean") out.recolourable = raw.recolourable;
  // The colour of its icon in the wardrobe ("#rrggbb"), or null for the average of its outside.
  out.swatch = base?.swatch ?? null;
  if (raw && "swatch" in raw) {
    const swatch = typeof raw.swatch === "string" ? raw.swatch.toLowerCase() : null;
    out.swatch = swatch && COLOUR_RE.test(swatch) ? swatch : null;
  }
  // Drawn with smooth filtering (blended between pixels) rather than sharp pixels: for soft,
  // glowing art; pixel art stays sharp.
  out.smooth = base?.smooth ?? false;
  if (raw && typeof raw.smooth === "boolean") out.smooth = raw.smooth;
  out.variantOf = base?.variantOf ?? null;
  if (raw && "variantOf" in raw) {
    out.variantOf = typeof raw.variantOf === "string" && CAPE_ID_RE.test(raw.variantOf) && raw.variantOf !== id ? raw.variantOf : null;
  }
  return out;
}

function settingsOf(id) {
  return capeSettings.get(id) ?? cleanSettings(id, null);
}

// The cape this one is a variant of, or null: one that's there and isn't a variant itself.
function mainOf(id) {
  const main = settingsOf(id).variantOf;
  return main && capes.has(main) && !settingsOf(main).variantOf ? main : null;
}

// Whether this player may pick this cape: it has a PNG, it's on, and it's open to anyone or lists
// them. A variant is on while it and its main cape are, and goes by its main cape's access.
function mayUse(uuid, id) {
  if (!capes.has(id) || !settingsOf(id).enabled) return false;
  const main = mainOf(id);
  const access = settingsOf(main ?? id);
  return access.enabled && (access.anyone || access.allowed.has(uuid));
}

// The recolour mask this cape uses: its own, else (for a variant) its main cape's if it fits.
function maskOf(id) {
  const cape = capes.get(id);
  if (!cape) return null;
  if (cape.mask) return cape.mask;
  const main = mainOf(id);
  const mainCape = main && capes.get(main);
  return mainCape?.mask && checkMask(mainCape.mask.bytes, cape).error === undefined ? mainCape.mask : null;
}

// Whether players may pick this cape's colours: it's marked so, or (for a variant) its main cape is.
function recolourable(id) {
  const main = mainOf(id);
  return !!(settingsOf(id).recolourable || (main && settingsOf(main).recolourable));
}

function capeInfo(id) {
  const main = mainOf(id);
  const settings = settingsOf(id);
  const mask = maskOf(id);
  return {
    id, name: settings.name, hash: capes.get(id).hash, fps: settings.fps,
    ...(main ? { variantOf: main } : {}),
    ...(recolourable(id) ? { recolourable: true } : {}),
    ...(settings.swatch ? { swatch: settings.swatch } : {}),
    ...(settings.smooth ? { smooth: true } : {}),
    ...(mask ? { mask: mask.hash } : {}),
  };
}

// The cape this player wears (what they picked, while they still may), or undefined.
function capeOf(uuid) {
  const id = capeOwners.get(uuid);
  return id && mayUse(uuid, id) ? capeInfo(id) : undefined;
}

// Every cape this player may pick.
function availableTo(uuid) {
  return [...capes.keys()].sort().filter((id) => mayUse(uuid, id)).map(capeInfo);
}

// ---- other uploaded cosmetics (items) ----

// "a Blockbench model", "an Elytra".
const aType = (type) => `${/^[aeiou]/i.test(ITEM_TYPES[type].label) ? "an" : "a"} ${ITEM_TYPES[type].label}`;

// Checks one file of an item: { width, height } for a texture, {} for a model, or { error }.
function checkItemFile(type, kind, bytes) {
  if (bytes.length > MAX_ITEM_FILE) return { error: `${kind} is bigger than ${MAX_ITEM_FILE / 1024 / 1024} MB` };
  const file = ITEM_TYPES[type].files[kind] ?? "";
  if (file.endsWith(".ogg")) {
    if (bytes.length < 4 || bytes.toString("latin1", 0, 4) !== "OggS") return { error: `${kind} isn't an Ogg Vorbis sound (.ogg)` };
    return {};
  }
  if (file.endsWith(".png")) {
    const signature = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
    if (bytes.length < 33 || !bytes.subarray(0, 8).equals(signature) || bytes.toString("latin1", 12, 16) !== "IHDR") {
      return { error: `the ${kind} isn't a PNG` };
    }
    const width = bytes.readUInt32BE(16);
    const height = bytes.readUInt32BE(20);
    if (!width || !height || width > MAX_ITEM_TEXTURE || height > MAX_ITEM_TEXTURE) {
      return { error: `the ${kind} is ${width}x${height}: at most ${MAX_ITEM_TEXTURE} each way` };
    }
    if (type === "elytra" && (width % 64 !== 0 || height * 2 !== width)) {
      return { error: `an elytra texture is the vanilla 64x32 layout or a multiple (128x64 ...), not ${width}x${height}` };
    }
    return { width, height };
  }
  const text = bytes.toString("utf8");
  if (kind === "model" && type === "obj") {
    if (!/^v\s/m.test(text) || !/^f\s/m.test(text)) return { error: "the model isn't an OBJ (no v or f lines)" };
    return {};
  }
  let json;
  try {
    json = JSON.parse(text);
  } catch (e) {
    return { error: `the ${kind} isn't valid JSON${/^[ -~]*$/.test(e.message) ? ` (${e.message.slice(0, 120)})` : ""}` };
  }
  if (kind === "model") {
    const geometry = json?.["minecraft:geometry"];
    const legacy = json && typeof json === "object" && Object.keys(json).some((key) => key.startsWith("geometry."));
    if (!(Array.isArray(geometry) && geometry.length) && !legacy) {
      return { error: "the model isn't a Bedrock/GeckoLib .geo.json (no minecraft:geometry) - in Blockbench use File > Export > Bedrock Geometry" };
    }
    return {};
  }
  if (kind === "animation") {
    if (!json?.animations || typeof json.animations !== "object") return { error: "the animation file has no \"animations\"" };
    return {};
  }
  return { error: `unknown file ${kind}` };
}

function cleanVector(value, limit, base) {
  if (!Array.isArray(value) || value.length !== 3) return base;
  return value.map((n, i) => {
    const v = Number(n);
    return Number.isFinite(v) ? Math.max(-limit, Math.min(limit, Math.round(v * 100) / 100)) : base[i];
  });
}

// An item's settings from ITEMS_FILE or the admin page. Its type is fixed once made.
function cleanItemSettings(id, raw, base) {
  const out = cleanSettings(id, raw, base);
  delete out.fps;
  if (!base) {
    out.type = ITEM_TYPES[raw?.type] ? raw.type : null;
    out.slot = { elytra: "wings", collar: "neck", plush: "left_shoulder" }[out.type] ?? "hat";
    out.attach = out.type ? ITEM_ATTACH[out.type][0] : "body";
    out.offset = [0, 0, 0];
    out.rotation = [0, 0, 0];
    out.scale = 1;
  }
  if (!raw || typeof raw !== "object") return out;
  if (ITEM_SLOTS.includes(raw.slot)) out.slot = raw.slot;
  else if (raw.slot === "shoulder") out.slot = "right_shoulder"; // Before there were two.
  if (out.type && ITEM_ATTACH[out.type].includes(raw.attach)) out.attach = raw.attach;
  out.offset = cleanVector(raw.offset, 64, out.offset);
  out.rotation = cleanVector(raw.rotation, 360, out.rotation);
  if (raw.scale !== undefined) {
    const scale = Number(raw.scale);
    if (Number.isFinite(scale)) out.scale = Math.max(0.05, Math.min(16, Math.round(scale * 1000) / 1000));
  }
  return out;
}

// Reads ITEMS_FILE again if it changed, and the files of every item in it (only files that changed).
function loadItems(force = false) {
  let mtime = -1;
  try {
    mtime = statSync(ITEMS_FILE).mtimeMs;
  } catch (e) {
    if (e.code !== "ENOENT") return;
  }
  if (mtime === -1) {
    itemSettings = new Map();
    itemOwners = new Map();
    itemsFileMtime = -1;
  } else if (force || mtime !== itemsFileMtime) {
    try {
      const data = JSON.parse(readFileSync(ITEMS_FILE, "utf8"));
      const settings = new Map();
      for (const [id, raw] of Object.entries(data?.items ?? {})) {
        if (!CAPE_ID_RE.test(id)) continue;
        const clean = cleanItemSettings(id, raw);
        if (clean.type) settings.set(id, clean);
      }
      const owners = new Map();
      for (const [raw, list] of Object.entries(data?.players ?? {})) {
        const uuid = raw.toLowerCase();
        if (UUID_RE.test(uuid) && Array.isArray(list)) {
          const ids = list.filter((id) => typeof id === "string" && settings.has(id)).slice(0, MAX_ITEMS_WORN);
          if (ids.length) owners.set(uuid, ids);
        }
      }
      itemSettings = settings;
      itemOwners = owners;
      itemQuiet = new Set((Array.isArray(data?.quiet) ? data.quiet : []).map((u) => String(u).toLowerCase()).filter((u) => UUID_RE.test(u)));
      itemsMigrated = data?.migrated === true;
      itemsFileMtime = mtime;
    } catch (e) {
      console.error(`Couldn't read ${ITEMS_FILE} (keeping the last good copy):`, e.message);
      itemsFileMtime = mtime;
    }
  }

  const next = new Map();
  for (const [id, settings] of itemSettings) {
    const old = items.get(id);
    const files = {};
    for (const [kind, name] of Object.entries(ITEM_TYPES[settings.type].files)) {
      const file = join(ITEMS_DIR, id, name);
      try {
        const { mtimeMs, size } = statSync(file);
        const before = old?.files[kind];
        if (!force && before && before.mtime === mtimeMs && before.size === size) {
          files[kind] = before;
          continue;
        }
        const bytes = readFileSync(file);
        const check = checkItemFile(settings.type, kind, bytes);
        if (check.error) {
          console.error(`Skipping ${id}/${name}: ${check.error}`);
          continue;
        }
        files[kind] = { hash: createHash("sha256").update(bytes).digest("hex"), bytes, mtime: mtimeMs, size, ...check };
      } catch (e) {
        if (e.code !== "ENOENT") console.error(`Couldn't read ${id}/${name}:`, e.message);
      }
    }
    next.set(id, { files });
  }
  items = next;
  itemFiles = new Map();
  for (const item of items.values()) for (const file of Object.values(item.files)) itemFiles.set(file.hash, file.bytes);
}

// Who could wear the old extras: EXTRAS_FILE, or before that GRANTS_FILE (where the bell collar's
// grant also unlocked both ArkoSharks). id -> settings.
function oldExtraSettings() {
  const out = new Map();
  try {
    const data = JSON.parse(readFileSync(EXTRAS_FILE, "utf8"));
    for (const [id, raw] of Object.entries(data?.extras ?? {})) {
      if (LEGACY_EXTRAS.includes(id)) out.set(id, cleanSettings(id, raw));
    }
    return out;
  } catch (e) {
    if (e.code !== "ENOENT") console.error(`Couldn't read ${EXTRAS_FILE}:`, e.message);
  }
  try {
    const data = JSON.parse(readFileSync(GRANTS_FILE, "utf8"));
    const allowed = Object.entries(data ?? {}).filter(([uuid, list]) => UUID_RE.test(uuid.toLowerCase())
      && Array.isArray(list) && list.includes("bell_collar")).map(([uuid]) => uuid.toLowerCase());
    for (const id of LEGACY_EXTRAS) out.set(id, cleanSettings(id, { allowed }));
  } catch {
    // Neither: nobody had them.
  }
  return out;
}

// An OBJ in the player model's axes (Y down, X to the left), as the mod used to draw ArkoShark
// Tech, turned into Blockbench's (Y up, X to the right): X and Y of every position and normal flip.
function toBlockbenchAxes(bytes) {
  return Buffer.from(bytes.toString("utf8").split("\n").map((line) => {
    const parts = line.trim().split(/\s+/);
    if ((parts[0] !== "v" && parts[0] !== "vn") || parts.length < 4) return line;
    return [parts[0], -Number(parts[1]) || 0, -Number(parts[2]) || 0, ...parts.slice(3)].join(" ");
  }).join("\n"));
}

// Makes the bell collar and the ArkoSharks into items, once: their files from ASSETS_DIR, placed
// as the mod used to draw them, and who may wear them as before.
function migrateExtras() {
  if (itemsMigrated) return;
  const plan = {
    bell_collar: {
      type: "collar", name: "Bell Collar",
      files: {
        bell: "cosmetics/bell_collar_bell.png", clasp: "cosmetics/bell_collar_clasp.png", strap: "cosmetics/bell_collar_strap.png",
        sound1: "sounds/bell_collar_1.ogg", sound2: "sounds/bell_collar_2.ogg", sound3: "sounds/bell_collar_3.ogg", sound4: "sounds/bell_collar_4.ogg",
      },
    },
    arkoshark: { type: "plush", name: "ArkoShark Plush", files: { texture: "cosmetics/arkoshark.png" } },
    // Was drawn 6.6 px to the right and 0.4 px up from the neck, turned 10 degrees, half a block per OBJ unit.
    arkoshark_tech: {
      type: "obj", name: "ArkoShark Tech", slot: "right_shoulder", attach: "body",
      offset: [6.6, 12.4, 0], rotation: [0, -10, 0], scale: 0.5,
      files: { model: "cosmetics/arkoshark_tech.obj", texture: "cosmetics/arkoshark_tech.png" }, convert: { model: toBlockbenchAxes },
    },
  };
  const old = oldExtraSettings();
  const made = [];
  for (const [id, item] of Object.entries(plan)) {
    if (itemSettings.has(id)) continue;
    const writes = [];
    let missing = null;
    for (const [kind, asset] of Object.entries(item.files)) {
      let bytes;
      try {
        bytes = readFileSync(join(ASSETS_DIR, asset));
      } catch {
        if (ITEM_TYPES[item.type].required.includes(kind)) missing = asset;
        continue;
      }
      writes.push([ITEM_TYPES[item.type].files[kind], item.convert?.[kind] ? item.convert[kind](bytes) : bytes]);
    }
    if (missing) {
      console.error(`Couldn't make the ${id} item: ${missing} isn't in ${ASSETS_DIR}`);
      continue;
    }
    mkdirSync(join(ITEMS_DIR, id), { recursive: true });
    for (const [name, bytes] of writes) writeFileSync(join(ITEMS_DIR, id, name), bytes);
    const access = old.get(id) ?? cleanSettings(id, null);
    itemSettings.set(id, cleanItemSettings(id, {
      ...item,
      enabled: access.enabled,
      anyone: access.anyone,
      allowed: [...access.allowed].map(([uuid, name]) => ({ uuid, name })),
    }));
    made.push(id);
  }
  itemsMigrated = true;
  writeItemsFile();
  loadItems(true);
  if (made.length) console.log(`Made ${made.join(", ")} into items in ${ITEMS_DIR}, with who could wear them before`);
}

function writeItemsFile() {
  const players = Object.fromEntries([...itemOwners].sort(([a], [b]) => a.localeCompare(b)));
  const settings = Object.fromEntries([...itemSettings].sort(([a], [b]) => a.localeCompare(b)).map(([id, c]) => [id, {
    type: c.type,
    name: c.name,
    slot: c.slot,
    attach: c.attach,
    offset: c.offset,
    rotation: c.rotation,
    scale: c.scale,
    enabled: c.enabled,
    anyone: c.anyone,
    allowed: [...c.allowed].map(([uuid, name]) => (name ? { uuid, name } : { uuid })),
  }]));
  try {
    const tmp = `${ITEMS_FILE}.tmp`;
    const quiet = [...itemQuiet].sort();
    writeFileSync(tmp, `${JSON.stringify({ items: settings, players, quiet, migrated: itemsMigrated }, null, 2)}\n`);
    renameSync(tmp, ITEMS_FILE);
    itemsFileMtime = statSync(ITEMS_FILE).mtimeMs;
  } catch (e) {
    console.error(`Couldn't write ${ITEMS_FILE}:`, e);
  }
}

// Straight away for admin changes; picks from syncs are batched.
function saveItemsFile(soon = false) {
  if (!soon) {
    clearTimeout(itemsSaveTimer);
    itemsSaveTimer = null;
    return writeItemsFile();
  }
  if (itemsSaveTimer) return;
  itemsSaveTimer = setTimeout(() => {
    itemsSaveTimer = null;
    writeItemsFile();
  }, 5_000);
}

// Whether an item has every file it needs.
function itemComplete(id) {
  const settings = itemSettings.get(id);
  const item = items.get(id);
  return Boolean(settings && item && ITEM_TYPES[settings.type].required.every((kind) => item.files[kind]));
}

function mayUseItem(uuid, id) {
  if (!itemComplete(id)) return false;
  const settings = itemSettings.get(id);
  return settings.enabled && (settings.anyone || settings.allowed.has(uuid));
}

// What the mod needs to draw an item: its settings and the hashes of its files (as files, and the
// model, texture and animation on their own too). jingle: whether this wearer's collar jingles.
function itemInfo(id, jingle) {
  const s = itemSettings.get(id);
  const out = { id, type: s.type, name: s.name, slot: s.slot, attach: s.attach, offset: s.offset, rotation: s.rotation, scale: s.scale, files: {} };
  for (const [kind, file] of Object.entries(items.get(id).files)) {
    out.files[kind] = file.hash;
    if (kind === "model" || kind === "texture" || kind === "animation") out[kind] = file.hash;
  }
  if (s.type === "collar" && jingle !== undefined) out.jingle = jingle;
  return out;
}

// The items a player wears, one per slot: what they picked that they still may, and what an older
// mod version sent as extras.
function itemsOf(uuid) {
  const slots = new Set();
  const out = [];
  const add = (id, jingle) => {
    if (!mayUseItem(uuid, id) || out.some((item) => item.id === id)) return;
    const { slot } = itemSettings.get(id);
    if (slots.has(slot)) return;
    slots.add(slot);
    out.push(itemInfo(id, jingle));
  };
  for (const id of itemOwners.get(uuid) ?? []) add(id, !itemQuiet.has(uuid));
  for (const [id, settings] of Object.entries(wear.get(uuid) ?? {})) add(id, settings.jingle !== false);
  return out;
}

// What older mod versions are told a player wears: { extra: { jingle } }, from their items.
function legacyWear(worn) {
  const out = {};
  for (const item of worn) {
    if (LEGACY_EXTRAS.includes(item.id)) out[item.id] = { jingle: item.jingle !== false };
  }
  return out;
}

function availableItemsTo(uuid) {
  return [...itemSettings.keys()].sort().filter((id) => mayUseItem(uuid, id)).map((id) => itemInfo(id));
}

// Batched, and written to a temporary file first so a crash mid-write can't lose everything.
function saveColours() {
  if (saveTimer) return;
  saveTimer = setTimeout(() => {
    saveTimer = null;
    try {
      const tmp = `${COLOURS_FILE}.tmp`;
      writeFileSync(tmp, JSON.stringify(Object.fromEntries(colours)));
      renameSync(tmp, COLOURS_FILE);
    } catch (e) {
      console.error(`Couldn't write ${COLOURS_FILE}:`, e);
    }
  }, 5_000);
}

// The valid entries of a { key: "#rrggbb" } object (at most MAX_COLOURS), or null if there are none.
function cleanColours(map) {
  if (!map || typeof map !== "object" || Array.isArray(map)) return null;
  const out = {};
  let n = 0;
  for (const [key, value] of Object.entries(map)) {
    if (n >= MAX_COLOURS) break;
    if (typeof value !== "string") continue;
    const colour = value.toLowerCase();
    if (KEY_RE.test(key) && COLOUR_RE.test(colour)) {
      out[key] = colour;
      n++;
    }
  }
  return n ? out : null;
}

function limited(key, max, windowMs) {
  const now = Date.now();
  let bucket = buckets.get(key);
  if (!bucket || now >= bucket.resetAt) {
    bucket = { count: 0, resetAt: now + windowMs };
    buckets.set(key, bucket);
  }
  return ++bucket.count > max;
}

function cleanPerMinute(value, base) {
  const n = Math.round(Number(value));
  return typeof value === "number" && Number.isFinite(n) ? Math.max(1, Math.min(MAX_PER_MINUTE, n)) : base;
}

// Rate limits from LIMITS_FILE or the admin page; what's missing or malformed stays as in base.
function cleanLimits(raw, base = { enabled: true, perMinute: DEFAULT_PER_MINUTE, players: new Map() }) {
  const out = { ...base };
  if (typeof raw?.enabled === "boolean") out.enabled = raw.enabled;
  out.perMinute = cleanPerMinute(raw?.perMinute, base.perMinute);
  if (Array.isArray(raw?.players)) {
    out.players = new Map();
    for (const entry of raw.players.slice(0, 10_000)) {
      const uuid = typeof entry?.uuid === "string" ? entry.uuid.toLowerCase() : "";
      if (!UUID_RE.test(uuid)) continue;
      const name = typeof entry.name === "string" && /^\w{1,16}$/.test(entry.name) ? entry.name : null;
      out.players.set(uuid, { name, perMinute: cleanPerMinute(entry.perMinute, DEFAULT_PER_MINUTE) });
    }
  }
  return out;
}

function loadLimits() {
  try {
    return cleanLimits(JSON.parse(readFileSync(LIMITS_FILE, "utf8")));
  } catch (e) {
    if (e.code !== "ENOENT") console.error(`Couldn't read ${LIMITS_FILE} (using the default limit):`, e.message);
    return cleanLimits(null);
  }
}

const listLimits = ({ enabled, perMinute, players }, nameFor = (uuid, name) => name) => ({
  enabled, perMinute, players: [...players].map(([uuid, p]) => ({ uuid, name: nameFor(uuid, p.name), perMinute: p.perMinute })),
});

// The most syncs a minute this player may do: their own limit, or everyone's if that's on.
function perMinuteFor(uuid) {
  return limits.players.get(uuid)?.perMinute ?? (limits.enabled ? limits.perMinute : Infinity);
}

// Counts a request under its user agent, and once answered whether it was rate limited.
function countAgent(req, res) {
  const agent = (req.headers["user-agent"] ?? "").trim().slice(0, MAX_AGENT_LENGTH);
  const now = Date.now();
  let entry = agents.get(agent);
  if (!entry) {
    if (agents.size >= MAX_AGENTS) {
      // Anyone can send made-up ones, so those no player uses go first, longest unseen first.
      const used = new Set([...players.values()].map((p) => p.agent));
      const [oldest] = [...agents].sort(([a, x], [b, y]) => used.has(a) - used.has(b) || x.last - y.last)[0];
      agents.delete(oldest);
    }
    entry = { first: now, last: now, requests: 0, limited: 0 };
    agents.set(agent, entry);
  }
  entry.last = now;
  entry.requests++;
  res.on("finish", () => {
    if (res.statusCode === 429) entry.limited++;
  });
  return agent;
}

function dashed(id) {
  return `${id.slice(0, 8)}-${id.slice(8, 12)}-${id.slice(12, 16)}-${id.slice(16, 20)}-${id.slice(20)}`.toLowerCase();
}

async function login(body, ip) {
  if (limited(`login:${ip}`, 10, 60_000)) return [429, { error: "slow down" }];
  const { name, serverId } = body;
  if (typeof name !== "string" || !/^\w{1,16}$/.test(name)) return [400, { error: "bad name" }];
  if (typeof serverId !== "string" || !/^[A-Za-z]{32}$/.test(serverId)) return [400, { error: "bad serverId" }];
  if (usedServerIds.has(serverId)) return [401, { error: "serverId already used" }];
  usedServerIds.set(serverId, Date.now() + SERVER_ID_TTL_MS);

  const url = `https://sessionserver.mojang.com/session/minecraft/hasJoined?username=${encodeURIComponent(name)}&serverId=${serverId}`;
  const response = await fetch(url, { signal: AbortSignal.timeout(10_000) });
  if (response.status !== 200) return [401, { error: "session not verified" }];
  const profile = await response.json();
  if (typeof profile?.id !== "string" || !/^[0-9a-fA-F]{32}$/.test(profile.id)) return [502, { error: "bad Mojang response" }];

  const uuid = dashed(profile.id);
  if (typeof profile.name === "string") names.set(uuid, { name: profile.name, at: Date.now() });
  const token = randomBytes(32).toString("base64url");
  tokens.set(token, { uuid, expires: Date.now() + TOKEN_TTL_MS });
  return [200, { token, uuid, expiresIn: TOKEN_TTL_MS / 1000 }];
}

function sync(session, body) {
  if (limited(`sync:${session.uuid}`, perMinuteFor(session.uuid), 60_000)) {
    players.get(session.uuid).limited++;
    return [429, { error: "slow down" }];
  }
  const now = Date.now();
  presence.set(session.uuid, now + PRESENCE_TTL_MS);
  if (body.colours !== undefined) {
    const clean = cleanColours(body.colours);
    if (clean) colours.set(session.uuid, clean);
    else colours.delete(session.uuid);
    saveColours();
  }
  if (body.cape !== undefined) {
    const before = capeOwners.get(session.uuid);
    if (typeof body.cape === "string" && mayUse(session.uuid, body.cape)) capeOwners.set(session.uuid, body.cape);
    else capeOwners.delete(session.uuid);
    if (capeOwners.get(session.uuid) !== before) saveCapesFile(true);
  }
  if (body.items !== undefined) {
    // What they picked, kept only where they may wear it, one per slot.
    const before = JSON.stringify(itemOwners.get(session.uuid) ?? []);
    const picked = [];
    const slots = new Set();
    for (const id of Array.isArray(body.items) ? body.items.slice(0, 64) : []) {
      if (typeof id !== "string" || picked.includes(id) || !mayUseItem(session.uuid, id)) continue;
      const { slot } = itemSettings.get(id);
      if (slots.has(slot)) continue;
      slots.add(slot);
      picked.push(id);
    }
    if (picked.length) itemOwners.set(session.uuid, picked);
    else itemOwners.delete(session.uuid);
    if (JSON.stringify(picked) !== before) saveItemsFile(true);
  }
  if (typeof body.jingle === "boolean" && body.jingle === itemQuiet.has(session.uuid)) {
    if (body.jingle) itemQuiet.delete(session.uuid);
    else itemQuiet.add(session.uuid);
    saveItemsFile(true);
  }
  if (body.wear === undefined && body.items !== undefined) {
    wear.delete(session.uuid); // A newer mod: what it wears is all in items.
  } else if (body.wear !== undefined) {
    const clean = cleanWear(session.uuid, body.wear);
    if (clean) wear.set(session.uuid, clean);
    else wear.delete(session.uuid);
  }

  const out = {};
  const worn = {};
  const capesOut = {};
  const itemsOut = {};
  if (Array.isArray(body.lookup)) {
    for (const raw of body.lookup.slice(0, MAX_LOOKUP)) {
      if (typeof raw !== "string") continue;
      const uuid = raw.toLowerCase();
      if (!UUID_RE.test(uuid) || uuid === session.uuid) continue;
      const live = presence.get(uuid);
      if (!live || live <= now) continue;
      const map = colours.get(uuid);
      if (map) out[uuid] = map;
      const cape = capeOf(uuid);
      if (cape) capesOut[uuid] = cape;
      // Checked again here, so taking access away hides it straight away.
      const wornItems = itemsOf(uuid);
      if (wornItems.length) itemsOut[uuid] = wornItems;
      const extras = legacyWear(wornItems);
      if (Object.keys(extras).length) worn[uuid] = extras;
    }
  }
  return [200, {
    colours: out,
    wear: worn,
    granted: [...grantsFor(session.uuid)],
    capes: capesOut,
    cape: capeOf(session.uuid) ?? null,
    available: availableTo(session.uuid),
    items: itemsOut,
    availableItems: availableItemsTo(session.uuid),
  }];
}

function authenticate(req) {
  const header = req.headers.authorization ?? "";
  const token = header.startsWith("Bearer ") ? header.slice(7) : null;
  const session = token && tokens.get(token);
  if (!session || session.expires <= Date.now()) return null;
  return session;
}

// ---- admin (admin.html and upload-cape.mjs) ----

// The password from HTTP Basic auth (the browser's prompt, any username) or a Bearer header (the
// upload script), checked against ADMIN_PASSWORD. "basic" says which, for the cross-site check.
function adminAuth(req) {
  const header = req.headers.authorization ?? "";
  let given = null;
  let basic = false;
  if (header.startsWith("Basic ")) {
    const decoded = Buffer.from(header.slice(6), "base64").toString("utf8");
    given = decoded.slice(decoded.indexOf(":") + 1);
    basic = true;
  } else if (header.startsWith("Bearer ")) {
    given = header.slice(7);
  }
  const hash = (text) => createHash("sha256").update(text).digest();
  return { sent: given !== null, ok: given !== null && timingSafeEqual(hash(given), hash(ADMIN_PASSWORD)), basic };
}

function hostOf(url) {
  try {
    return new URL(url).host;
  } catch {
    return null;
  }
}

function adminList() {
  const list = [...capes].sort(([a], [b]) => a.localeCompare(b)).map(([id, cape]) => {
    const settings = settingsOf(id);
    return {
      id,
      name: settings.name,
      fps: settings.fps,
      enabled: settings.enabled,
      anyone: settings.anyone,
      allowed: [...settings.allowed].map(([uuid, name]) => ({ uuid, name: nameOf(uuid, name) })),
      variantOf: mainOf(id),
      recolourable: !!settings.recolourable,
      swatch: settings.swatch ?? null,
      smooth: !!settings.smooth,
      mask: cape.mask ? cape.mask.hash : null,
      inheritsMask: !cape.mask && !!maskOf(id),
      wearers: [...capeOwners].filter(([uuid, owned]) => owned === id && mayUse(uuid, id))
        .map(([uuid]) => ({ uuid, name: nameOf(uuid), online: (presence.get(uuid) ?? 0) > Date.now() })),
      hash: cape.hash,
      bytes: cape.bytes.length,
      ...checkCape(cape.bytes),
    };
  });
  return [200, {
    capes: list, players: capeOwners.size, online: [...presence.values()].filter((t) => t > Date.now()).length, discord: !!DISCORD_WEBHOOK_URL,
  }];
}

// Creates a cape (png required) or changes one (png optional); the other fields are its settings.
function adminSave(body) {
  const { id, png } = body;
  if (typeof id !== "string" || !CAPE_ID_RE.test(id)) return [400, { error: "id must be 1-32 of a-z 0-9 _ -" }];
  let check = null;
  if (png !== undefined) {
    if (typeof png !== "string") return [400, { error: "png must be base64" }];
    const bytes = Buffer.from(png, "base64");
    check = checkCape(bytes);
    if (check.error) return [400, { error: check.error }];
    mkdirSync(CAPES_DIR, { recursive: true });
    const file = join(CAPES_DIR, `${id}.png`);
    writeFileSync(`${file}.tmp`, bytes);
    renameSync(`${file}.tmp`, file);
  } else if (!capes.has(id)) {
    return [404, { error: `no cape ${id} (upload a PNG to make it)` }];
  }
  if (typeof body.variantOf === "string" && body.variantOf) {
    const main = body.variantOf;
    if (main === id) return [400, { error: "a cape can't be a variant of itself" }];
    if (!capes.has(main)) return [400, { error: `no cape ${main}` }];
    if (settingsOf(main).variantOf) return [400, { error: `${main} is a variant itself: pick its main cape` }];
    if ([...capeSettings.values()].some((c) => c.variantOf === id)) {
      return [400, { error: `${id} has variants of its own: make those their own capes first` }];
    }
  }
  const maskFile = join(CAPES_DIR, `${id}.mask.png`);
  if (typeof body.mask === "string") {
    const bytes = Buffer.from(body.mask, "base64");
    const cape = check ?? capes.get(id);
    const maskCheck = checkMask(bytes, cape);
    if (maskCheck.error) return [400, { error: maskCheck.error }];
    writeFileSync(`${maskFile}.tmp`, bytes);
    renameSync(`${maskFile}.tmp`, maskFile);
    if (body.recolourable === undefined) body = { ...body, recolourable: true }; // A mask is for recolouring.
  } else if (body.mask === null) {
    rmSync(maskFile, { force: true });
  }
  capeSettings.set(id, cleanCapeSettings(id, body, capeSettings.get(id)));
  saveCapesFile();
  loadCapes(true);
  if (check) console.log(`Cape ${id} uploaded (${check.width}x${check.height}, ${check.frames} frame(s))`);
  return adminList();
}

function adminDelete(body) {
  const { id } = body;
  if (typeof id !== "string" || !CAPE_ID_RE.test(id)) return [400, { error: "bad id" }];
  try {
    unlinkSync(join(CAPES_DIR, `${id}.png`));
  } catch (e) {
    if (e.code !== "ENOENT") throw e;
  }
  rmSync(join(CAPES_DIR, `${id}.mask.png`), { force: true });
  for (const [uuid, owned] of capeOwners) if (owned === id) capeOwners.delete(uuid);
  // Its variants become capes of their own, open to whoever it was.
  const main = settingsOf(id);
  for (const [other, settings] of capeSettings) {
    if (settings.variantOf !== id) continue;
    capeSettings.set(other, { ...settings, variantOf: null, recolourable: settings.recolourable || main.recolourable, anyone: main.anyone, allowed: new Map(main.allowed), enabled: settings.enabled && main.enabled });
  }
  capeSettings.delete(id);
  saveCapesFile();
  loadCapes(true);
  return adminList();
}

function adminItems() {
  const now = Date.now();
  const list = [...itemSettings].sort(([a], [b]) => a.localeCompare(b)).map(([id, s]) => {
    const files = {};
    for (const [kind, file] of Object.entries(items.get(id)?.files ?? {})) {
      files[kind] = { hash: file.hash, bytes: file.bytes.length, width: file.width, height: file.height };
    }
    return {
      id,
      type: s.type,
      typeLabel: ITEM_TYPES[s.type].label,
      name: s.name,
      slot: s.slot,
      attach: s.attach,
      offset: s.offset,
      rotation: s.rotation,
      scale: s.scale,
      enabled: s.enabled,
      anyone: s.anyone,
      allowed: [...s.allowed].map(([uuid, name]) => ({ uuid, name: nameOf(uuid, name) })),
      wearers: [...itemOwners.keys()].filter((uuid) => itemsOf(uuid).some((item) => item.id === id))
        .map((uuid) => ({ uuid, name: nameOf(uuid), online: (presence.get(uuid) ?? 0) > now })),
      files,
      missing: ITEM_TYPES[s.type].required.filter((kind) => !files[kind]),
    };
  });
  return [200, {
    items: list,
    types: Object.fromEntries(Object.entries(ITEM_TYPES).map(([type, t]) => [type, {
      label: t.label, files: Object.keys(t.files), required: t.required, attach: ITEM_ATTACH[type],
    }])),
    slots: ITEM_SLOTS,
    players: itemOwners.size,
    discord: !!DISCORD_WEBHOOK_URL,
  }];
}

// Makes an item (type and its required files needed) or changes one. files: { kind: base64 }, or
// null for an optional file to take it away. The other fields are its settings.
function adminSaveItem(body) {
  const { id } = body;
  if (typeof id !== "string" || !CAPE_ID_RE.test(id)) return [400, { error: "id must be 1-32 of a-z 0-9 _ -" }];
  const existing = itemSettings.get(id);
  const type = existing?.type ?? body.type;
  if (!ITEM_TYPES[type]) return [400, { error: `type must be one of ${Object.keys(ITEM_TYPES).join(", ")}` }];
  if (existing && body.type !== undefined && body.type !== existing.type) {
    return [400, { error: `${id} is ${aType(existing.type)}: delete it to upload a different kind` }];
  }
  const files = body.files && typeof body.files === "object" ? body.files : {};
  const writes = [];
  for (const [kind, value] of Object.entries(files)) {
    const name = ITEM_TYPES[type].files[kind];
    if (!name) return [400, { error: `${aType(type)} has no ${kind} file` }];
    if (value === null) {
      if (ITEM_TYPES[type].required.includes(kind)) return [400, { error: `the ${kind} can be replaced but not removed` }];
      writes.push({ name, bytes: null });
      continue;
    }
    if (typeof value !== "string") return [400, { error: `${kind} must be base64` }];
    const bytes = Buffer.from(value, "base64");
    const check = checkItemFile(type, kind, bytes);
    if (check.error) return [400, { error: check.error }];
    writes.push({ name, bytes });
  }
  if (!existing) {
    const missing = ITEM_TYPES[type].required.filter((kind) => typeof files[kind] !== "string");
    if (missing.length) return [400, { error: `${aType(type)} needs its ${missing.join(" and ")}` }];
  }
  const dir = join(ITEMS_DIR, id);
  mkdirSync(dir, { recursive: true });
  for (const { name, bytes } of writes) {
    const file = join(dir, name);
    if (bytes === null) {
      rmSync(file, { force: true });
    } else {
      writeFileSync(`${file}.tmp`, bytes);
      renameSync(`${file}.tmp`, file);
    }
  }
  itemSettings.set(id, cleanItemSettings(id, { ...body, type }, existing));
  saveItemsFile();
  loadItems(true);
  if (writes.length) console.log(`Item ${id} (${type}): ${writes.map((w) => w.name).join(", ")} ${existing ? "replaced" : "uploaded"}`);
  return adminItems();
}

function adminDeleteItem(body) {
  const { id } = body;
  if (typeof id !== "string" || !CAPE_ID_RE.test(id)) return [400, { error: "bad id" }];
  rmSync(join(ITEMS_DIR, id), { recursive: true, force: true });
  for (const [uuid, ids] of itemOwners) {
    const rest = ids.filter((owned) => owned !== id);
    if (rest.length) itemOwners.set(uuid, rest);
    else itemOwners.delete(uuid);
  }
  itemSettings.delete(id);
  saveItemsFile();
  loadItems(true);
  return adminItems();
}

// The user agents seen since the server started, with the players last seen on each, and the limits.
function adminClients() {
  const now = Date.now();
  const byAgent = new Map();
  for (const [uuid, p] of players) {
    if (!byAgent.has(p.agent)) byAgent.set(p.agent, []);
    byAgent.get(p.agent).push({ uuid, name: nameOf(uuid), online: (presence.get(uuid) ?? 0) > now });
  }
  return [200, {
    since: STARTED,
    agents: [...agents].sort(([, a], [, b]) => b.last - a.last).map(([agent, a]) => ({
      agent, mod: /^Clientmetics\//.test(agent), ...a, players: byAgent.get(agent) ?? [],
    })),
    limits: listLimits(limits, nameOf),
    limitedPlayers: [...players].filter(([, p]) => p.limited).sort(([, a], [, b]) => b.limited - a.limited)
      .map(([uuid, p]) => ({ uuid, name: nameOf(uuid), limited: p.limited })),
  }];
}

// Changes the limits: { enabled?, perMinute?, players?: [{ uuid, name, perMinute }] } (players replaces the list).
function adminSaveLimits(body) {
  const next = cleanLimits(body, limits);
  const tmp = `${LIMITS_FILE}.tmp`;
  writeFileSync(tmp, `${JSON.stringify(listLimits(next), null, 2)}\n`);
  renameSync(tmp, LIMITS_FILE);
  limits = next;
  return adminClients();
}

// ---- player names ----

function nameOf(uuid, stored = null) {
  return names.get(uuid)?.name ?? stored ?? null;
}

// Asks Mojang for this player's current name (once at a time per player).
function lookupName(uuid) {
  if (nameLookups.has(uuid)) return nameLookups.get(uuid);
  const lookup = (async () => {
    try {
      const response = await fetch(`https://sessionserver.mojang.com/session/minecraft/profile/${uuid.replace(/-/g, "")}`,
        { signal: AbortSignal.timeout(5_000) });
      const profile = response.status === 200 ? await response.json() : null;
      const name = typeof profile?.name === "string" && /^\w{1,16}$/.test(profile.name) ? profile.name : null;
      // A failed lookup keeps what we knew, and is tried again sooner.
      names.set(uuid, { name: name ?? names.get(uuid)?.name ?? null, at: name ? Date.now() : Date.now() - NAME_TTL_MS + NAME_RETRY_MS });
      if (name) storeName(uuid, name);
    } catch {
      names.set(uuid, { name: names.get(uuid)?.name ?? null, at: Date.now() - NAME_TTL_MS + NAME_RETRY_MS });
    } finally {
      nameLookups.delete(uuid);
    }
  })();
  nameLookups.set(uuid, lookup);
  return lookup;
}

// Saves a looked-up name next to the UUID wherever it's an allowed player.
function storeName(uuid, name) {
  let capesChanged = false;
  for (const settings of capeSettings.values()) {
    if (settings.allowed.has(uuid) && settings.allowed.get(uuid) !== name) {
      settings.allowed.set(uuid, name);
      capesChanged = true;
    }
  }
  let itemsChanged = false;
  for (const settings of itemSettings.values()) {
    if (settings.allowed.has(uuid) && settings.allowed.get(uuid) !== name) {
      settings.allowed.set(uuid, name);
      itemsChanged = true;
    }
  }
  if (capesChanged) saveCapesFile(true);
  if (itemsChanged) saveItemsFile(true);
}

// Looks up the names the admin page is about to show that are unknown or a day old, waiting up to
// 3 s (anything slower shows its UUID until the next refresh).
async function fillNames() {
  const shown = new Set([...capeOwners.keys(), ...itemOwners.keys()]);
  for (const settings of [...capeSettings.values(), ...itemSettings.values()]) {
    for (const uuid of settings.allowed.keys()) shown.add(uuid);
  }
  for (const uuid of wear.keys()) shown.add(uuid);
  for (const uuid of limits.players.keys()) shown.add(uuid);
  const now = Date.now();
  const stale = [...shown].filter((uuid) => now - (names.get(uuid)?.at ?? 0) > NAME_TTL_MS).slice(0, 50);
  if (!stale.length) return;
  await Promise.race([Promise.all(stale.map(lookupName)), new Promise((resolve) => setTimeout(resolve, 3_000))]);
}

// A Minecraft name or UUID to { uuid, name }, through Mojang.
async function adminResolve(body) {
  const query = typeof body.player === "string" ? body.player.trim() : "";
  const hex = query.replace(/-/g, "").toLowerCase();
  let url;
  if (/^[0-9a-f]{32}$/.test(hex)) url = `https://sessionserver.mojang.com/session/minecraft/profile/${hex}`;
  else if (/^\w{1,16}$/.test(query)) url = `https://api.mojang.com/users/profiles/minecraft/${encodeURIComponent(query)}`;
  else return [400, { error: "not a Minecraft name or UUID" }];
  const response = await fetch(url, { signal: AbortSignal.timeout(10_000) });
  // A UUID Mojang doesn't know is still allowed, just without a name.
  if ((response.status === 404 || response.status === 204) && /^[0-9a-f]{32}$/.test(hex)) return [200, { uuid: dashed(hex), name: null }];
  if (response.status === 404 || response.status === 204) return [404, { error: `no Minecraft account ${query}` }];
  if (!response.ok) return [502, { error: `Mojang returned HTTP ${response.status}` }];
  const profile = await response.json();
  if (typeof profile?.id !== "string" || !/^[0-9a-fA-F]{32}$/.test(profile.id)) return [502, { error: "bad Mojang response" }];
  return [200, { uuid: dashed(profile.id), name: profile.name }];
}

// name or uuid (lower case) -> { at, result }: skins for the admin page's cape preview.
const skinCache = new Map();
const SKIN_CACHE_MS = 10 * 60_000;

// A player's skin, for the cape preview: { name, slim, png: base64 }. Through here because the
// page can't fetch Mojang's skin images itself (they send no CORS headers).
async function adminSkin(body) {
  const query = typeof body.player === "string" ? body.player.trim().toLowerCase() : "";
  const cached = skinCache.get(query);
  if (cached && Date.now() - cached.at < SKIN_CACHE_MS) return cached.result;
  const [status, player] = await adminResolve({ player: query });
  if (status !== 200) return [status, player];
  const response = await fetch(`https://sessionserver.mojang.com/session/minecraft/profile/${player.uuid.replace(/-/g, "")}`,
    { signal: AbortSignal.timeout(10_000) });
  if (!response.ok) return [502, { error: `Mojang returned HTTP ${response.status}` }];
  const profile = await response.json();
  let skin = null;
  try {
    const textures = profile.properties.find((prop) => prop.name === "textures");
    skin = JSON.parse(Buffer.from(textures.value, "base64").toString("utf8")).textures?.SKIN ?? null;
  } catch {
    // No textures: the default skin.
  }
  let result;
  if (!skin) {
    result = [200, { name: profile.name ?? player.name, slim: false, png: null }];
  } else {
    const url = new URL(skin.url);
    if (url.hostname !== "textures.minecraft.net") return [502, { error: "unexpected skin host" }];
    url.protocol = "https:";
    const image = await fetch(url, { signal: AbortSignal.timeout(10_000) });
    if (!image.ok) return [502, { error: `the skin server returned HTTP ${image.status}` }];
    const bytes = Buffer.from(await image.arrayBuffer());
    if (bytes.length > 256 * 1024 || bytes.subarray(1, 4).toString("latin1") !== "PNG") return [502, { error: "the skin isn't a PNG" }];
    result = [200, { name: profile.name ?? player.name, slim: skin.metadata?.model === "slim", png: bytes.toString("base64") }];
  }
  if (skinCache.size > 200) skinCache.clear();
  skinCache.set(query, { at: Date.now(), result });
  return result;
}

// ---- Discord announcements ----

// The webhook URL if it looks like a Discord one, else "" (and says why).
function checkWebhook(raw) {
  const value = (raw ?? "").trim();
  if (!value) return "";
  try {
    const url = new URL(value);
    if (url.protocol === "https:" && /^((canary|ptb)\.)?discord(app)?\.com$/.test(url.hostname)
        && /^\/api(\/v\d+)?\/webhooks\/\d+\/[\w-]+$/.test(url.pathname)) {
      return url.href;
    }
  } catch {
    // Reported below.
  }
  console.error("DISCORD_WEBHOOK_URL isn't a Discord webhook URL (https://discord.com/api/webhooks/<id>/<token>): not announcing");
  return "";
}

// "cape:<id>" and "item:<id>" of what's been posted (or was here before posting began); null when
// not announcing (no webhook, or ANNOUNCED_FILE is unreadable).
let announced = null;
// key -> when it was first seen on and not yet posted (it waits DISCORD_DELAY_MS).
const announceSeen = new Map();
// key -> when to try again after a failed post.
const announceRetry = new Map();
let announceQueue = Promise.resolve();
const SLOT_NAMES = { left_shoulder: "Left shoulder / pet", right_shoulder: "Right shoulder / pet" };

function loadAnnounced() {
  if (!DISCORD_WEBHOOK_URL) return;
  try {
    const data = JSON.parse(readFileSync(ANNOUNCED_FILE, "utf8"));
    announced = new Set((Array.isArray(data?.announced) ? data.announced : []).filter((key) => typeof key === "string"));
  } catch (e) {
    if (e.code !== "ENOENT") {
      console.error(`Couldn't read ${ANNOUNCED_FILE}, so not announcing (fix or delete it):`, e.message);
      return;
    }
    // Posting starts now: what's already here isn't new.
    announced = new Set([...[...capes.keys()].map((id) => `cape:${id}`), ...[...itemSettings.keys()].map((id) => `item:${id}`)]);
    saveAnnounced();
    console.log(`Discord: announcing new cosmetics from now on (${announced.size} already here won't be)`);
  }
}

function saveAnnounced() {
  try {
    writeFileSync(`${ANNOUNCED_FILE}.tmp`, `${JSON.stringify({ announced: [...announced].sort() }, null, 2)}\n`);
    renameSync(`${ANNOUNCED_FILE}.tmp`, ANNOUNCED_FILE);
  } catch (e) {
    console.error(`Couldn't write ${ANNOUNCED_FILE}:`, e.message);
  }
}

// Every cape and item players could get now: on (a variant: and its main cape), with its files.
function announceable() {
  const out = [];
  for (const id of capes.keys()) {
    if (settingsOf(id).enabled && settingsOf(mainOf(id) ?? id).enabled) out.push(`cape:${id}`);
  }
  for (const [id, settings] of itemSettings) if (settings.enabled && itemComplete(id)) out.push(`item:${id}`);
  return out;
}

// Posts what has newly been on for DISCORD_DELAY_MS. Run every 15 s and after each admin change.
function checkAnnouncements() {
  if (!announced) return;
  const now = Date.now();
  const ready = new Set(announceable());
  // Turned off or deleted while waiting: the wait starts again if it comes back.
  for (const key of announceSeen.keys()) if (!ready.has(key)) announceSeen.delete(key);
  for (const key of ready) {
    if (announced.has(key) || (announceRetry.get(key) ?? 0) > now) continue;
    if (!announceSeen.has(key)) announceSeen.set(key, now);
    if (now - announceSeen.get(key) < DISCORD_DELAY_MS) continue;
    announceSeen.delete(key);
    announced.add(key);
    saveAnnounced();
    const [kind, id] = key.split(":");
    announce(kind, id).catch((e) => {
      console.error(`Discord: couldn't announce ${kind} ${id} (trying again in 10 minutes):`, e.message);
      announced.delete(key);
      saveAnnounced();
      announceRetry.set(key, Date.now() + 10 * 60_000);
    });
  }
}

// One post at a time, so Discord's rate limit is easy to keep to.
function announce(kind, id) {
  const run = announceQueue.then(() => postAnnouncement(kind, id));
  announceQueue = run.catch(() => {});
  return run;
}

// Draws a cosmetic on a player in a worker thread: { type: "image/png" | "image/gif", data: Buffer }
// (a GIF for an animated cape, which takes a drawing per frame, so it gets longer).
function renderInWorker(cosmetic, skin) {
  const limit = (cosmetic.kind === "cape" && cosmetic.frames > 1 ? 120 : 30) * 1000;
  return new Promise((resolve, reject) => {
    const worker = new Worker(new URL("./render.mjs", import.meta.url), {
      workerData: { render: { cosmetic, skin } },
      resourceLimits: { maxOldGenerationSizeMb: 512 },
    });
    const timer = setTimeout(() => {
      worker.terminate();
      reject(new Error(`rendering took over ${limit / 1000} seconds`));
    }, limit);
    worker.once("message", (message) => {
      clearTimeout(timer);
      worker.terminate();
      if (message.error) reject(new Error(message.error));
      else resolve({ type: message.type, data: Buffer.from(message.data) });
    });
    worker.once("error", (e) => {
      clearTimeout(timer);
      reject(e);
    });
    worker.once("exit", () => {
      clearTimeout(timer);
      reject(new Error("the renderer stopped")); // Nothing if it already answered.
    });
  });
}

// A texture blown up (pixels kept sharp) to about 256 across, for an embed's thumbnail.
function thumbnail(bytes) {
  try {
    const image = decodePng(bytes);
    const factor = Math.max(1, Math.min(16, Math.floor(256 / Math.max(image.width, image.height))));
    const big = upscale(image, factor);
    return encodePng(big.width, big.height, big.data);
  } catch {
    return null;
  }
}

// uuid -> { at, breasts }: Feminine Gender Mod settings from its cloud sync, kept 10 minutes.
const genderCache = new Map();
const GENDER_CLOUD = "https://wfgm.celestialfault.dev/v2/player/";

// This player's breasts for the pictures, from the Feminine (Female) Gender Mod's public cloud sync:
// { size, offset, cleavage, uniboob, bounce }, or null (no profile there, a gender without, or the
// cloud can't be reached). Defaults as the mod's.
async function genderSettings(uuid) {
  const cached = genderCache.get(uuid);
  if (cached && Date.now() - cached.at < SKIN_CACHE_MS) return cached.breasts;
  let breasts = null;
  try {
    const response = await fetch(GENDER_CLOUD + uuid, { headers: { Accept: "application/json" }, signal: AbortSignal.timeout(10_000) });
    if (response.ok) {
      const profile = await response.json();
      const b = profile?.breasts ?? {};
      const num = (value, min, max, fallback) => (Number.isFinite(Number(value)) ? Math.max(min, Math.min(max, Number(value))) : fallback);
      const offset = Array.isArray(b.offset) ? b.offset : [];
      if (profile?.gender === "female" || profile?.gender === "other") {
        breasts = {
          size: num(b.size, 0, 1.5, 0.6),
          offset: [0, 1, 2].map((i) => num(offset[i], -1, 1, 0)),
          cleavage: num(b.cleavage, 0, 0.1, 0),
          uniboob: b.physics?.uniboob === true,
          bounce: b.physics?.enabled !== false,
        };
      }
    } else if (response.status !== 404) {
      console.error(`Discord: the Feminine Gender Mod cloud answered HTTP ${response.status} for ${uuid}`);
    }
  } catch (e) {
    console.error("Discord: couldn't reach the Feminine Gender Mod cloud:", e.message);
  }
  if (genderCache.size > 200) genderCache.clear();
  genderCache.set(uuid, { at: Date.now(), breasts });
  return breasts;
}

// DISCORD_SKIN's skin for the pictures: { skin: { png, slim, breasts } | null, skinName }.
async function discordSkin() {
  if (DISCORD_SKIN) {
    try {
      const [status, data] = await adminSkin({ player: DISCORD_SKIN });
      if (status === 200) {
        const [found, player] = await adminResolve({ player: DISCORD_SKIN });
        const breasts = found === 200 ? await genderSettings(player.uuid) : null;
        return { skin: { png: data.png ? Buffer.from(data.png, "base64") : null, slim: data.slim, breasts }, skinName: data.name ?? DISCORD_SKIN };
      }
      console.error(`Discord: couldn't get ${DISCORD_SKIN}'s skin (drawing a plain one): ${data.error}`);
    } catch (e) {
      console.error(`Discord: couldn't get ${DISCORD_SKIN}'s skin (drawing a plain one):`, e.message);
    }
  }
  return { skin: null, skinName: null };
}

const discordFooter = (skinName) => ({ text: skinName ? `Clientmetics · shown on ${skinName}` : "Clientmetics" });

// The post for a cape or item: { embed, render ({ type, data }: a GIF for an animated cape, else a
// PNG), thumb (PNG or null) }.
async function announcement(kind, id) {
  const { skin, skinName } = await discordSkin();
  const fields = [];
  let title, cosmetic, thumb = null, access;
  if (kind === "cape") {
    const cape = capes.get(id);
    if (!cape) throw new Error(`no cape ${id}`);
    const settings = settingsOf(id);
    const main = mainOf(id);
    access = settingsOf(main ?? id);
    const { frames } = checkCape(cape.bytes);
    title = main ? `New cape variant: ${settings.name}` : `New cape: ${settings.name}`;
    fields.push({ name: "Type", value: frames > 1 ? `Animated cape (${frames} frames)` : "Cape", inline: true });
    if (main) fields.push({ name: "Variant of", value: settingsOf(main).name, inline: true });
    if (recolourable(id)) fields.push({ name: "Recolourable", value: "Pick its colours in the wardrobe", inline: true });
    cosmetic = { kind: "cape", png: cape.bytes, frames, fps: settings.fps, smooth: !!settings.smooth };
  } else if (kind === "item") {
    const settings = itemSettings.get(id);
    const item = items.get(id);
    if (!settings || !item || !itemComplete(id)) throw new Error(`no complete item ${id}`);
    access = settings;
    title = `New cosmetic: ${settings.name}`;
    const slot = SLOT_NAMES[settings.slot] ?? settings.slot[0].toUpperCase() + settings.slot.slice(1);
    fields.push({ name: "Type", value: ITEM_TYPES[settings.type].label, inline: true }, { name: "Slot", value: slot, inline: true });
    const files = item.files;
    if (settings.type === "geo") cosmetic = { kind: "geo", model: files.model.bytes.toString("utf8"), texture: files.texture.bytes };
    else if (settings.type === "obj") {
      cosmetic = {
        kind: "obj", model: files.model.bytes.toString("utf8"), texture: files.texture.bytes,
        item: { attach: settings.attach, offset: settings.offset, rotation: settings.rotation, scale: settings.scale },
      };
    } else if (settings.type === "elytra") cosmetic = { kind: "elytra", texture: files.texture.bytes };
    else {
      // The collar and the plush are drawn by the mod's own code: show their texture instead.
      cosmetic = { kind: "none" };
      thumb = thumbnail((files.texture ?? files.bell).bytes);
    }
  } else {
    throw new Error(`unknown kind ${kind}`);
  }
  fields.push({
    name: "Who can wear it",
    value: access.anyone ? "Anyone with Clientmetics" : `${access.allowed.size} player${access.allowed.size === 1 ? "" : "s"}`,
    inline: true,
  });
  let render;
  try {
    render = await renderInWorker(cosmetic, skin);
  } catch (e) {
    console.error(`Discord: couldn't draw ${kind} ${id} (posting the player alone):`, e.message);
    render = await renderInWorker({ kind: "none" }, skin);
    thumb ??= cosmetic.texture ? thumbnail(cosmetic.texture) : null;
  }
  const embed = {
    title,
    color: 0x9b5cf6,
    fields,
    image: { url: `attachment://${renderName(render)}` },
    ...(thumb ? { thumbnail: { url: "attachment://texture.png" } } : {}),
    footer: discordFooter(skinName),
    timestamp: new Date().toISOString(),
  };
  return { embed, render, thumb };
}

async function postAnnouncement(kind, id) {
  await sendToDiscord(await announcement(kind, id));
  console.log(`Discord: announced ${kind} ${id}`);
}

const renderName = (render) => (render.type === "image/gif" ? "render.gif" : "render.png");

// Posts one embed with its picture (render.png, or render.gif when animated) and, if any,
// thumbnail (texture.png).
async function sendToDiscord({ embed, render, thumb }) {
  const form = new FormData();
  form.append("payload_json", JSON.stringify({ embeds: [embed], allowed_mentions: { parse: [] } }));
  form.append("files[0]", new Blob([render.data], { type: render.type }), renderName(render));
  if (thumb) form.append("files[1]", new Blob([thumb], { type: "image/png" }), "texture.png");
  for (let attempt = 0; ; attempt++) {
    const response = await fetch(DISCORD_WEBHOOK_URL, { method: "POST", body: form, signal: AbortSignal.timeout(30_000) });
    if (response.status === 429 && attempt < 3) {
      const wait = Number((await response.json().catch(() => ({}))).retry_after) || 2;
      await new Promise((resolve) => setTimeout(resolve, Math.min(60, wait) * 1000 + 250));
      continue;
    }
    if (!response.ok) throw new Error(`Discord answered HTTP ${response.status}: ${(await response.text().catch(() => "")).slice(0, 200)}`);
    return;
  }
}

// The admin page's "Test Discord": a post of the player alone, to check the webhook works.
async function adminDiscordTest() {
  if (!DISCORD_WEBHOOK_URL) return [400, { error: "set DISCORD_WEBHOOK_URL on the server first" }];
  const post = async () => {
    const { skin, skinName } = await discordSkin();
    const render = await renderInWorker({ kind: "none" }, skin);
    await sendToDiscord({
      embed: {
        title: "Clientmetics webhook test",
        description: "This channel gets a post for each new cape and cosmetic.",
        color: 0x9b5cf6,
        image: { url: "attachment://render.png" },
        footer: discordFooter(skinName),
        timestamp: new Date().toISOString(),
      },
      render,
      thumb: null,
    });
  };
  const run = announceQueue.then(post);
  announceQueue = run.catch(() => {});
  try {
    await run;
  } catch (e) {
    return [502, { error: e.message }];
  }
  console.log("Discord: posted a test");
  return [200, { ok: true }];
}

// The admin page's "Post all to Discord": posts every cape and cosmetic that's on now, posted
// before or not (one after another, in the background). Answers how many are on their way.
function adminDiscordPostAll() {
  if (!DISCORD_WEBHOOK_URL) return [400, { error: "set DISCORD_WEBHOOK_URL on the server first" }];
  // Capes first (each main cape before its variants), then items, by id.
  const keys = announceable().sort((a, b) => {
    const rank = (key) => {
      const [kind, id] = key.split(":");
      return kind === "cape" ? `0:${mainOf(id) ?? id}:${mainOf(id) ? 1 : 0}:${id}` : `1:${id}`;
    };
    return rank(a).localeCompare(rank(b));
  });
  for (const key of keys) {
    const [kind, id] = key.split(":");
    announceSeen.delete(key);
    announce(kind, id).catch((e) => console.error(`Discord: couldn't post ${kind} ${id}:`, e.message));
  }
  if (announced) {
    for (const key of keys) announced.add(key);
    saveAnnounced();
  }
  console.log(`Discord: posting all ${keys.length} cosmetic(s) that are on`);
  return [200, { queued: keys.length }];
}

// The admin page's "Post to Discord": posts now, whether or not it was posted before.
async function adminAnnounce(body) {
  if (!DISCORD_WEBHOOK_URL) return [400, { error: "set DISCORD_WEBHOOK_URL on the server first" }];
  const { kind, id } = body;
  if ((kind !== "cape" && kind !== "item") || typeof id !== "string" || !CAPE_ID_RE.test(id)) return [400, { error: "bad kind or id" }];
  if (kind === "cape" ? !capes.has(id) : !itemComplete(id)) return [404, { error: `no ${kind} ${id}` }];
  try {
    await announce(kind, id);
  } catch (e) {
    return [502, { error: e.message }];
  }
  if (announced && !announced.has(`${kind}:${id}`)) {
    announced.add(`${kind}:${id}`);
    saveAnnounced();
  }
  return [200, { ok: true }];
}

// The picture a post would have, for the admin page: GET /admin/render?kind=cape|item&id=...
async function adminRender(req, res) {
  const query = new URL(req.url ?? "/", "http://x").searchParams;
  const kind = query.get("kind"), id = query.get("id") ?? "";
  if ((kind !== "cape" && kind !== "item") || !CAPE_ID_RE.test(id)) return send(res, 400, { error: "bad kind or id" });
  if (kind === "cape" ? !capes.has(id) : !itemComplete(id)) return send(res, 404, { error: `no ${kind} ${id}` });
  const { render } = await announcement(kind, id);
  res.writeHead(200, { "Content-Type": render.type, "Content-Length": render.data.length, "Cache-Control": "no-store" });
  return res.end(render.data);
}

async function admin(req, res, path, ip) {
  if (!ADMIN_PASSWORD) return send(res, 404, { error: "not found" });
  const auth = adminAuth(req);
  if (!auth.ok) {
    // Only wrong passwords count, not the browser's first try without one.
    if (auth.sent && limited(`admin-fail:${ip}`, 10, 10 * 60_000)) return send(res, 429, { error: "too many wrong passwords, wait 10 minutes" });
    res.writeHead(401, { "WWW-Authenticate": 'Basic realm="Clientmetics admin", charset="UTF-8"', "Content-Type": "application/json" });
    return res.end(JSON.stringify({ error: "unauthorized" }));
  }
  if (limited(`admin:${ip}`, 300, 60_000)) return send(res, 429, { error: "slow down" });
  // Browsers send Basic auth to cross-site form posts too, so changes only come as JSON from our
  // own page: cross-site JSON needs a CORS preflight this server never answers.
  if (req.method === "POST" && auth.basic) {
    const origin = req.headers.origin;
    if (!String(req.headers["content-type"] ?? "").startsWith("application/json")
        || (origin && hostOf(origin) !== req.headers.host)) {
      return send(res, 403, { error: "forbidden" });
    }
  }
  if (req.method === "GET" && path === "/admin") {
    res.writeHead(200, {
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store",
      "Content-Security-Policy": "default-src 'self'; img-src 'self' data: blob:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'",
      "X-Frame-Options": "DENY",
    });
    return res.end(ADMIN_PAGE);
  }
  if (path !== "/admin") await fillNames();
  if (req.method === "GET" && path === "/admin/capes") return send(res, ...adminList());
  if (req.method === "GET" && path === "/admin/items") return send(res, ...adminItems());
  if (req.method === "GET" && path === "/admin/clients") return send(res, ...adminClients());
  if (req.method === "GET" && path === "/admin/render") return adminRender(req, res);
  if (req.method !== "POST") return send(res, 404, { error: "not found" });
  let body;
  try {
    body = await readBody(req, MAX_ADMIN_BODY);
  } catch {
    return send(res, 400, { error: "bad body" });
  }
  if (typeof body !== "object" || body === null) return send(res, 400, { error: "bad body" });
  const changed = (result) => {
    checkAnnouncements(); // Starts the wait for anything new or newly on.
    return send(res, ...result);
  };
  if (path === "/admin/capes") return changed(adminSave(body));
  if (path === "/admin/capes/delete") return changed(adminDelete(body));
  if (path === "/admin/items") return changed(adminSaveItem(body));
  if (path === "/admin/items/delete") return changed(adminDeleteItem(body));
  if (path === "/admin/limits") return send(res, ...adminSaveLimits(body));
  if (path === "/admin/announce") return send(res, ...(await adminAnnounce(body)));
  if (path === "/admin/discord/test") return send(res, ...(await adminDiscordTest()));
  if (path === "/admin/discord/post-all") return send(res, ...adminDiscordPostAll());
  if (path === "/admin/resolve") return send(res, ...(await adminResolve(body)));
  if (path === "/admin/skin") return send(res, ...(await adminSkin(body)));
  return send(res, 404, { error: "not found" });
}

function readBody(req, max = MAX_BODY) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > max) {
        reject(new Error("too large"));
        req.destroy();
      } else {
        chunks.push(chunk);
      }
    });
    req.on("end", () => {
      try {
        const text = Buffer.concat(chunks).toString("utf8");
        resolve(text ? JSON.parse(text) : {});
      } catch (e) {
        reject(e);
      }
    });
    req.on("error", reject);
  });
}

function send(res, status, body) {
  const text = JSON.stringify(body);
  res.writeHead(status, { "Content-Type": "application/json", "Content-Length": Buffer.byteLength(text) });
  res.end(text);
}

const server = createServer(async (req, res) => {
  const viaTunnel = TRUSTED_PROXIES.has(req.socket.remoteAddress);
  const ip = (TRUST_CF && viaTunnel && req.headers["cf-connecting-ip"]) || req.socket.remoteAddress;
  const path = (req.url ?? "/").split("?")[0];
  try {
    if (req.method === "GET" && path === "/health") return send(res, 200, { ok: true });
    if (path === "/admin" || path.startsWith("/admin/")) return await admin(req, res, path, ip);
    const agent = countAgent(req, res);
    if (req.method === "GET" && path === "/v1/assets") {
      if (limited(`asset:${ip}`, 240, 60_000)) return send(res, 429, { error: "slow down" });
      return send(res, 200, { files: Object.fromEntries([...assets].map(([name, a]) => [name, a.hash])) });
    }
    if (req.method === "GET" && path.startsWith("/v1/assets/")) {
      if (limited(`asset:${ip}`, 240, 60_000)) return send(res, 429, { error: "slow down" });
      const asset = assets.get(path.slice("/v1/assets/".length));
      if (!asset) return send(res, 404, { error: "not found" });
      res.writeHead(200, {
        "Content-Type": ASSET_TYPES[path.split(".").pop()] ?? "application/octet-stream",
        "Content-Length": asset.bytes.length,
        "Cache-Control": "public, max-age=300",
        ETag: `"${asset.hash}"`,
      });
      return res.end(asset.bytes);
    }
    const capeMatch = req.method === "GET" && /^\/v1\/capes\/([a-z0-9_-]{1,32})(\.mask)?\.png$/.exec(path);
    if (capeMatch) {
      if (limited(`cape:${ip}`, 120, 60_000)) return send(res, 429, { error: "slow down" });
      // A variant without a mask of its own serves its main cape's (the one the sync named).
      const cape = capeMatch[2] ? maskOf(capeMatch[1]) : capes.get(capeMatch[1]);
      if (!cape) return send(res, 404, { error: "not found" });
      res.writeHead(200, {
        "Content-Type": "image/png",
        "Content-Length": cape.bytes.length,
        "Cache-Control": "public, max-age=300",
        ETag: `"${cape.hash}"`,
      });
      return res.end(cape.bytes);
    }
    const itemMatch = req.method === "GET" && /^\/v1\/items\/([0-9a-f]{64})$/.exec(path);
    if (itemMatch) {
      if (limited(`item:${ip}`, 240, 60_000)) return send(res, 429, { error: "slow down" });
      const bytes = itemFiles.get(itemMatch[1]);
      if (!bytes) return send(res, 404, { error: "not found" });
      res.writeHead(200, {
        "Content-Type": bytes.subarray(0, 4).toString("latin1") === "PNG" ? "image/png" : "application/octet-stream",
        "Content-Length": bytes.length,
        // Named by its hash: it never changes.
        "Cache-Control": "public, max-age=31536000, immutable",
      });
      return res.end(bytes);
    }
    if (req.method !== "POST") return send(res, 404, { error: "not found" });

    let body;
    try {
      body = await readBody(req);
    } catch {
      return send(res, 400, { error: "bad body" });
    }
    if (typeof body !== "object" || body === null) return send(res, 400, { error: "bad body" });

    if (path === "/v1/login") return send(res, ...(await login(body, ip)));

    const session = authenticate(req);
    if (!session) return send(res, 401, { error: "unauthorized" });
    players.set(session.uuid, { agent, last: Date.now(), limited: players.get(session.uuid)?.limited ?? 0 });
    if (path === "/v1/sync") return send(res, ...sync(session, body));
    if (path === "/v1/leave") {
      presence.delete(session.uuid);
      wear.delete(session.uuid);
      return send(res, 200, {});
    }
    return send(res, 404, { error: "not found" });
  } catch (e) {
    console.error(`${req.method} ${req.url} failed:`, e);
    if (!res.headersSent) send(res, 500, { error: "internal error" });
  }
});

// Drop everything that has expired once a minute.
setInterval(() => {
  const now = Date.now();
  for (const [key, value] of tokens) if (value.expires <= now) tokens.delete(key);
  for (const [key, expires] of presence) {
    if (expires <= now) {
      presence.delete(key);
      wear.delete(key);
    }
  }
  for (const [key, expires] of usedServerIds) if (expires <= now) usedServerIds.delete(key);
  for (const [key, bucket] of buckets) if (bucket.resetAt <= now) buckets.delete(key);
  for (const seen of [agents, players]) {
    for (const [key, { last }] of seen) if (last <= now - SEEN_TTL_MS) seen.delete(key);
  }
}, 60_000).unref();

loadCapes(true);
setInterval(loadCapes, 30_000).unref();
loadAssets();
setInterval(loadAssets, 30_000).unref();
loadItems(true);
migrateExtras();
setInterval(loadItems, 30_000).unref();
loadAnnounced();
setInterval(checkAnnouncements, 15_000).unref();

server.listen(PORT, HOST, () => {
  console.log(`Clientmetics recolour server listening on http://${HOST}:${PORT}`);
  if (!ADMIN_PASSWORD) console.log("Set ADMIN_PASSWORD to turn on cape uploads (upload-cape.mjs).");
});
