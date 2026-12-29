# Clientmetics recolour server

Clientmetics users pick a colour for cosmetics they wear (in the wardrobe), and look up the
colours of the Clientmetics users around them, so everyone with the mod sees the same colours.
It's separate from the ClientTag server and doesn't need it.

No dependencies, Node 18 or newer (`render.mjs` draws the Discord pictures):

```bash
node server.mjs
```

| Variable   | Default     | Meaning |
|------------|-------------|---------|
| `HOST`     | `127.0.0.1` | Address to listen on. |
| `PORT`     | `8788`      | Port to listen on (one above ClientTag's, so both can run on one machine). |
| `TRUST_CF` | `1`         | Read the client IP from `CF-Connecting-IP` (for login rate limits), only on requests from cloudflared - see `TRUSTED_PROXIES`. |
| `TRUSTED_PROXIES` | (unset) | Comma-separated IPs of other machines running cloudflared for this server. This machine is always trusted. |
| `COLOURS_FILE` | `colours.json` next to `server.mjs` | Each player's chosen colours, by UUID. |
| `ASSETS_DIR` | `assets/` next to `server.mjs` | The mod's own cosmetic files (see [Cosmetic files](#cosmetic-files)). |
| `CAPES_DIR` | `capes/` next to `server.mjs` | Uploaded capes, as `<id>.png`. |
| `CAPES_FILE` | `capes.json` next to `server.mjs` | Each cape's settings and who may use it, and which cape each player picked (see [Capes](#capes)). |
| `ITEMS_DIR` | `items/` next to `server.mjs` | Other uploaded cosmetics, a folder per id (see [Other cosmetics](#other-cosmetics)). |
| `ITEMS_FILE` | `items.json` next to `server.mjs` | Their settings, who may use them, and what each player picked. |
| `ADMIN_PASSWORD` | (unset) | Turns on the `/admin` page (behind the browser's password prompt) and the endpoints behind it (also used by `upload-cape.mjs`). Without it everything can still be set by hand in the JSON files. |
| `EXTRAS_FILE` | `extras.json` next to `server.mjs` | Who could wear the bell collar and the ArkoSharks before they became items; read once (see [Clientmetics cosmetics](#clientmetics-cosmetics)). |
| `LIMITS_FILE` | `limits.json` next to `server.mjs` | The players' rate limits, set on the admin page (see [User agents and rate limits](#user-agents-and-rate-limits)). |
| `DISCORD_WEBHOOK_URL` | (unset) | Posts each new cape and cosmetic to a Discord channel (see [Discord announcements](#discord-announcements)). |
| `DISCORD_SKIN` | `ootruffle` | The Minecraft account whose skin the posts show the cosmetic on. |
| `DISCORD_DELAY_SECONDS` | `60` | How long a new cosmetic must be on before it's posted. |
| `ANNOUNCED_FILE` | `announced.json` next to `server.mjs` | What has been posted (and what was already here when posting began). |

Tokens and who's online are kept in memory; a restart just means everyone logs in again on
their next sync.

## Cosmetic files

`assets/` holds the files of the mod's own cosmetics (the bell collar and the ArkoSharks) for mod
versions before they became uploaded items, which download them from here:

```
assets/cosmetics/arkoshark.png            assets/sounds/bell_collar_1.ogg ... _4.ogg
assets/cosmetics/arkoshark_tech.obj/.png
assets/cosmetics/bell_collar_{bell,clasp,strap}.png
```

The server notices a replaced file within 30 seconds, and those players pick it up on their next
launch (the mod keeps files in `config/clientmetics/server-assets/` by hash). Newer versions use
the items instead, so change those on the admin page.

## Clientmetics cosmetics

The bell collar, ArkoShark Plush and ArkoShark Tech are ordinary items (see
[Other cosmetics](#other-cosmetics)), with ids `bell_collar`, `arkoshark` and `arkoshark_tech`, set
up on the admin page like any other: who may wear them, their files, slot and placement. The first
time this server version starts, it makes them from the files in `assets/` and copies over who could
wear them from `extras.json` (or, before that, `grants.json`, where the bell collar's grant gave
all three). Then it sets `"migrated": true` in `items.json` and never does it again, so deleting
one of them on the page is for good.

Mod versions from before this change still see and wear them: the sync answers them with
`granted` and `wear` as before, worked out from these three items, and what those versions wear
counts as picking the item. They still draw them from `assets/`, so a new texture uploaded on the
page shows only in newer versions.

## Capes

The server can hand out capes of your own. Each cape is either open to **anyone** with
Clientmetics or to a list of **allowed players**. Players pick one in the wardrobe's
**Clientmetics** tab, and every Clientmetics user then sees it on them, on top of any other
client's cape. Capes come with the colour sync, so cosmetic colours must be on.

A cape is a PNG in the vanilla cape layout: 64x32, or any multiple of it (128x64, 256x128, ...).
For an animated cape, stack the frames top to bottom (a 128x256 PNG is four 128x64 frames).
At most 2048 wide, 64 frames and 2 MB.

Capes are drawn as sharp pixels, like the game's own. Turn on **Smooth** for soft or glowing art
(neon, gradients): it's drawn blended between pixels instead (linear filtering), so it looks smooth
up close without a bigger PNG, and its Discord pictures are drawn the same way. Leave pixel art
sharp. Mod versions before this draw every cape sharp.

A cape can have **variants** (other colours of it, say): each is a cape of its own, with its own PNG,
name, frames per second and **Enabled** switch, but it goes by its main cape's access, and the
wardrobe shows the cape and its variants as one card, with an icon for each down its side (and a
list in its settings) to pick which. Set **Variant of** when uploading, or on a cape that has none
of its own. Deleting a main cape makes its variants capes of their own, open to the same players.
Mod versions before this list variants as capes of their own. Each icon is the average colour of
that cape's outside unless you set an **Icon** colour (on the variant, or "own icon" on the main
cape under its variants); **Auto** goes back to the average.

A cape can be **recolourable**: players pick its colours in the wardrobe, and everyone sees them,
so one cape can stand in for a variant per colour. Turn on **Recolourable** to recolour the whole
cape as one. For parts that recolour on their own, upload a **recolour mask** on the cape's card: a
PNG the size of one frame (or of the whole cape, for a mask per frame), with each part painted in
its own flat colour and everything else transparent. Each colour is a section, with its own colour
picker, numbered by where it first shows up row by row (8 at most). Shades close to each other
count as one colour, so anti-aliased edges are fine, but give different parts clearly different
colours (red, blue, green ...). A part drawn in black, white or grey on the cape takes the picked
colour itself (keeping its shading); a coloured part has its hue turned to the picked one. Uploading a mask turns
Recolourable on. Masks are saved next to the PNG as `<id>.mask.png`.

Variants work on top of this: a variant with no mask of its own uses its main cape's (if it's the
same size), is recolourable while its main cape is, and shares the main cape's colours, so
switching variants keeps your colours. Colours sync under `cmcape:<main id>` (the first section)
and `cmcape:<main id>~<n>` (section n+1). Mod versions before this show recolourable capes in their
own colours.

### The admin page

Set `ADMIN_PASSWORD` where the server runs and open `https://clientmetics.fluffykiwi.net/admin`.
The browser asks for a username and password: any username, and that password. The browser
remembers it until you close it. The page has three tabs: **Stats** (counts, user agents and rate
limits), **Cosmetics** (everything uploaded, to edit) and **Upload** (add a new one). Cosmetics and
Upload each switch between capes and other cosmetics. Besides the Clientmetics cosmetics above, the
page manages capes.
From there you can:

- upload a cape (drag in a PNG) with a preview of its front and each frame, and **Preview on a player**:
  a 3D player wearing it that you can turn by dragging, standing or walking (also on every cape below). The player
  wears ootruffle's skin; type another Minecraft name under it to use theirs (the page remembers it)
- set its name in the wardrobe and its frames per second, and turn **Smooth** on for soft art
- turn **Enabled** off to hide it from everyone without deleting it
- turn **Anyone can use it** on, or list **allowed players** by Minecraft name or UUID
- see who's wearing it (green dot: online now), replace its PNG, or delete it

Changes apply on each player's next sync (about 30 seconds). Taking a player off the list, or
turning a cape off, takes it off them too. Ten wrong passwords from one address lock the page
for 10 minutes.

For a second lock, put `/admin*` behind Cloudflare Access. The Access application must cover
`clientmetics.fluffykiwi.net/admin` *and* everything under it (`/admin/*`), since the page's
data comes from `/admin/capes`. Leave `/v1/*` and `/health` outside it: the mod uses those.
`upload-cape.mjs` can't sign in to Access in a browser, so give it a service token (Zero Trust >
Access > Service credentials), add a **Service Auth** policy for that token to the application,
and set `CF_ACCESS_CLIENT_ID` and `CF_ACCESS_CLIENT_SECRET` when running the script.

### User agents and rate limits

**User agents** on the admin page's **Stats** tab lists every user agent that has sent the server a request since it
started, with its requests, how many were rate limited, when it was last seen, and the players last
seen on it (green dot: online now). The mod reports itself as `Clientmetics/<version> (Minecraft
1.8.9; Ornithe)`; versions up to 1.2.13 all say 1.1.1. Anything else is marked **Not the mod**. A
user agent is only what the program says it is, so don't take it as proof. Requests to `/admin` and
`/health` aren't counted, but your browser still shows up, since the admin page loads cosmetics'
pictures from `/v1`. The list is kept in memory: at most 200, for a week after they're last seen.

**Player rate limit** is how many syncs a minute each player may do: 30 unless you change it, and
off with the switch. A player can also have their own limit, higher or lower, which counts even
while the switch is off. Changes apply straight away and are saved in `limits.json` (read when the
server starts). The mod syncs up to 12 times a minute; when it's refused it waits 10 seconds, then
longer each time (up to 5 minutes). Logins and downloads don't say which player they're for, so
those are limited per IP and can't be changed here.

### From the command line

`upload-cape.mjs` does the same from a terminal:

```bash
export ADMIN_PASSWORD=...                                  # the server's password
export CLIENTMETICS_SERVER=https://clientmetics.fluffykiwi.net  # the default

node upload-cape.mjs kiwi.png --name "Kiwi" --allow Notch --allow <uuid>
node upload-cape.mjs sparkle.png --fps 12 --anyone
node upload-cape.mjs neon.png --fps 16 --smooth --anyone   # --sharp turns it off with --edit
node upload-cape.mjs --edit kiwi --disallow Notch --disable
node upload-cape.mjs --delete kiwi
node upload-cape.mjs --list
```

### By hand

Put `<id>.png` in `capes/` and its settings in `capes.json`:

```json
{
  "capes": {
    "kiwi": { "name": "Kiwi", "fps": 10, "enabled": true, "anyone": false,
              "allowed": [{ "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5", "name": "Notch" }] }
  },
  "players": { "069a79f4-44e9-4726-a5be-fca90e38aaf5": "kiwi" }
}
```

`players` is what each player picked; the server writes it. Both are read again within 30
seconds of a change. A cape with no entry in `capes` is enabled and has nobody allowed.

## Other cosmetics

Besides capes, the admin page's **Upload** tab (under **Other cosmetics**) takes five other kinds. Players pick
them in the wardrobe's **Clientmetics** tab, one per **slot** (hat, face, neck, back, wings, body,
legs, feet, left and right shoulder / pet), and every Clientmetics user sees them on them. Access works as for capes:
**Enabled**, **Anyone can use it** and **allowed players**.

- **Blockbench model:** in Blockbench, *File > Export > Bedrock Geometry* (`.geo.json`), its
  texture PNG and, optionally, *Export Animations* (`.animation.json`). Drop all of them on the
  page at once. Bones named `head`, `body`, `right_arm`, `left_arm`, `right_leg` or `left_leg` follow
  those parts of the player (or set **Attached to** Head or Body to hang the whole model there).
  A clip whose name ends in `walk` or `move` plays while moving, one ending in `idle` otherwise;
  without those the first clip loops.
- **OBJ model:** an `.obj` and its texture, in Blockbench's units and axes: 1 unit is a block, Y is
  up and the player's feet are at the origin, so a model built around Blockbench's player lines up.
  It hangs from the head, body or feet, and the page's position (pixels: x right, y up, z back),
  rotation and scale move it from there, turning about the neck.
- **Elytra:** a texture in the vanilla elytra layout (64x32 or a multiple). 1.8.9 has no elytra,
  so the mod draws 1.9's on the player's back, and it takes the place of their cape.
- **Bell collar:** the bell, clasp and strap textures (PNGs whose names end in `bell`, `clasp` and
  `strap`) and one to four `.ogg` jingles. The strap takes the player's colour (set in the
  wardrobe), the bell swings as they move, and a jingle plays now and then while they walk, unless
  they turned **Jingle** off.
- **ArkoShark Plush model:** a 128x128 texture for the plush model built into the mod.

Hats, bodywear, legwear and shoes hide under that piece of armour. Each file is at most 4 MB, and
textures at most 4096 pixels each way. **Replace files** swaps any of an item's files and keeps
its settings; its type is fixed (delete it to upload a different kind).

By hand, each item is a folder `items/<id>/` holding `model.geo.json`, `texture.png` and
`animation.json` (Blockbench), `model.obj` and `texture.png` (OBJ), `texture.png` (elytra and
plush) or `bell.png`, `clasp.png`, `strap.png` and `sound1.ogg` ... `sound4.ogg` (collar), with its
settings in `items.json`:

```json
{
  "items": {
    "party_hat": { "type": "geo", "name": "Party Hat", "slot": "hat", "attach": "bones",
                   "offset": [0, 0, 0], "rotation": [0, 0, 0], "scale": 1,
                   "enabled": true, "anyone": true, "allowed": [] }
  },
  "players": { "069a79f4-44e9-4726-a5be-fca90e38aaf5": ["party_hat"] }
}
```

`players` is what each player picked, and `quiet` who turned their collar's jingle off; the
server writes both. All are read again within 30 seconds of a change. Players need a mod version
with this feature to see or pick them.

## Discord announcements

Set `DISCORD_WEBHOOK_URL` to a channel's webhook (Discord: channel settings > Integrations >
Webhooks > New Webhook > Copy Webhook URL) and the server posts every new cape, cape variant and
cosmetic there: its name, type, slot and who can wear it ("Anyone with Clientmetics" or how many
allowed players, never their names), with a picture of `DISCORD_SKIN`'s player wearing it from the
front and the back. The picture is drawn on the server (`render.mjs`, no dependencies) the way the
mod places it: capes, elytras, Blockbench and OBJ models. The bell collar and ArkoShark Plush are
drawn by the mod's own code, so their posts show the player and the texture instead. An animated
cape's picture is a looping GIF, drawn once per frame at the cape's fps (a 48-frame cape takes a few
seconds to draw); GIF has no soft see-through, so the edges and the shadow are dithered.

If `DISCORD_SKIN`'s player uses the Feminine (Female) Gender Mod with cloud sync on, the picture has
their breasts too, as that mod draws them at rest: size, offsets and cleavage come from its public
cloud (`wfgm.celestialfault.dev`), looked up by UUID and kept 10 minutes. No cloud profile, a
male profile, or the cloud not answering just means a picture without them.

- A cosmetic is posted once it has been on (enabled, with its files; a variant's main cape on too)
  for `DISCORD_DELAY_SECONDS`, so there's a minute to finish setting it up, or turn it off, first.
  Something turned on later for the first time counts as new.
- Each is posted once, whatever changes after; `announced.json` lists them. The first start with a
  webhook writes everything already there into it, so turning this on doesn't post the old ones.
  Take an id out of it (`cape:<id>` or `item:<id>`) to post that one again.
- Added by hand (files and JSON) works too: it's noticed on the next reload, within 30 seconds.
- A failed post is tried again 10 minutes later.
- On the admin page, **Discord render** shows a cosmetic's picture, and **Post to Discord** (with a
  webhook set) posts it again now.
- With a webhook set, the top of the admin page has **Test Discord** (posts a test message with the
  player on their own, to check the webhook) and **Post all to Discord** (posts every cape and
  cosmetic that's on now, posted before or not, one after another).

The webhook URL is a password for that channel: set it like `ADMIN_PASSWORD`, in pm2's
environment, not in a file deploys send.

## Deploying updates

`deploy.mjs` pushes this folder to the server machine and restarts it with pm2:

```bash
node deploy.mjs --dry-run   # list what would change
node deploy.mjs             # upload changes, restart, check /health
```

Fill in `deploy.config.json` first (it's kept out of git; `deploy.config.example.json` shows the
shape): the SSH `user` and `host`, the `dir` that holds `server.mjs` there, the `pm2` process
name, and the `port` for the health check. SSH should log in with a key, not a password.

- Only files that changed since the last deploy are sent (`--all` sends everything). Files
  deleted here are deleted there, but only ones a deploy put there.
- The server's data is never touched: `colours.json`, `extras.json`, `grants.json`, `capes.json`,
  `capes/`, `items.json`, `items/`, `announced.json` and `limits.json`.
- pm2 keeps the environment it already has (`ADMIN_PASSWORD` and so on). If there's no process
  by that name yet, it's started without any; set them and `pm2 save` on the server.
- If the server doesn't answer `/health` within 15 seconds, the replaced files are put back
  (from `.deploy-backup/` on the server), new ones removed, and the old version restarted.

## Running it behind a Cloudflare Tunnel

Add a hostname to the tunnel's ingress, before the catch-all:

```yaml
ingress:
  - hostname: clientmetics.fluffykiwi.net
    service: http://127.0.0.1:8788
  - service: http_status:404
```

The mod uses `https://clientmetics.fluffykiwi.net` (`RecolourApi.DEFAULT_URL`); launch with
`-Dclientmetics.server=http://127.0.0.1:8788` to test against a local copy instead.

## Protocol

| Request | Body | Response |
|---|---|---|
| `POST /v1/login` | `{ name, serverId }`, sent after a Mojang session join with `serverId` | `{ token, uuid, expiresIn }` |
| `POST /v1/sync` (Bearer token) | `{ colours?: { key: "#rrggbb" }, items?: [id], jingle?: bool, lookup: [uuid, ...] }` (at most 512 lookups, 64 colours) | `{ colours: { uuid: { key: "#rrggbb" } }, items: { uuid: [item] }, availableItems: [item], ... }`; an item carries its placement, `files: { kind: sha256 }` and, for a collar, `jingle` |
| `POST /v1/leave` (Bearer token) | `{}` | `{}` |
| `GET /health` | | `{ ok: true }` |
| `GET /v1/capes/<id>.png` | | the cape's PNG (no login needed) |
| `GET /v1/items/<sha256>` | | one file of an uploaded cosmetic (no login needed) |
| `GET /v1/assets` | | `{ files: { name: sha256 } }` (no login needed) |
| `GET /v1/assets/<name>` | | that file |
| `GET /admin` | | the admin page |
| `GET /admin/capes` (HTTP Basic with password `ADMIN_PASSWORD`, or Bearer `ADMIN_PASSWORD`) | | `{ capes: [{ id, name, fps, enabled, anyone, allowed, wearers, width, height, frames, hash }], players, online }` |
| `POST /admin/capes` (Basic or Bearer) | `{ id, png?: base64, name?, fps?, enabled?, anyone?, allowed?: [uuid \| { uuid, name }] }` (png needed to make a new one) | same as `GET /admin/capes` |
| `POST /admin/capes/delete` (Basic or Bearer) | `{ id }` | same as `GET /admin/capes` |
| `GET /admin/items` (Basic or Bearer) | | `{ items: [{ id, type, name, slot, attach, offset, rotation, scale, enabled, anyone, allowed, wearers, files, missing }], types, slots, players }` |
| `POST /admin/items` (Basic or Bearer) | `{ id, type?, files?: { kind: base64 \| null }, name?, slot?, attach?, offset?, rotation?, scale?, enabled?, anyone?, allowed? }` (type and its required files needed to make a new one; null takes the animation off) | same as `GET /admin/items` |
| `POST /admin/items/delete` (Basic or Bearer) | `{ id }` | same as `GET /admin/items` |
| `GET /admin/clients` (Basic or Bearer) | | `{ since, agents: [{ agent, mod, first, last, requests, limited, players }], limits: { enabled, perMinute, players: [{ uuid, name, perMinute }] }, limitedPlayers: [{ uuid, name, limited }] }` |
| `POST /admin/limits` (Basic or Bearer) | `{ enabled?, perMinute?, players?: [{ uuid, name?, perMinute }] }` (`players` replaces the list) | same as `GET /admin/clients` |
| `POST /admin/resolve` (Basic or Bearer) | `{ player: name \| uuid }` | `{ uuid, name }`, from Mojang |
| `POST /admin/skin` (Basic or Bearer) | `{ player: name \| uuid }` | `{ name, slim, png: base64 \| null }`, their skin from Mojang (null: the default), kept 10 minutes |
| `GET /admin/render?kind=cape\|item&id=<id>` (Basic or Bearer) | | the picture a Discord post of it has: a PNG, or a GIF for an animated cape |
| `POST /admin/announce` (Basic or Bearer) | `{ kind: "cape" \| "item", id }` | `{ ok: true }` once it's posted to Discord (again, if it was before) |
| `POST /admin/discord/test` (Basic or Bearer) | `{}` | `{ ok: true }` once a test message is posted |
| `POST /admin/discord/post-all` (Basic or Bearer) | `{}` | `{ queued: n }`: every cape and cosmetic that's on, being posted one after another |

The sync takes `cape: id | null`, your pick, sent with your colours (ignored unless you may use
it). Its response also has `capes: { uuid: cape }` for the players looked up, `cape` (yours, or
`null`) and `available: [cape]`, the capes you may pick, where a cape is `{ id, name, hash, fps }`
(plus `smooth: true` for a smooth cape, among others) and `hash` is the PNG's SHA-256. The mod downloads it from
`/v1/capes/<id>.png`, checks the hash and keeps it in `config/clientmetics/server-capes/`.

The sync also takes `items: [id]`, your picks (sent with your colours; kept only where you may
wear them, one per slot). Its response has `items: { uuid: [item] }` for the players looked up
and `availableItems: [item]`, where an item is `{ id, type, name, slot, attach, offset, rotation,
scale, model?, texture, animation? }` and each file is its SHA-256. The mod downloads files from
`/v1/items/<sha256>`, checks the hash and keeps them in `config/clientmetics/server-items/`.

A key names a cosmetic, for example `lunar:<id>`, `dawn:<slug>`, `essential:<id>` or
`labymod:<catalogue-id>`. When `colours` is sent
it replaces all of the caller's colours (`{}` clears them); the mod sends it only after a change
and on its first sync. Keys or colours in the wrong shape are dropped.

Only players whose mod synced in the last 90 seconds are answered for, so someone who stops
using the mod stops showing colours. A colour does nothing on its own: the mod only applies it to
a cosmetic the player is wearing.

A sync refreshes your presence for 90 seconds. The mod syncs at most every 5 seconds (when new
players come into range) and at least every 30 while you're on a server, and leaves when you
disconnect. Logins are limited to 10 a minute per IP and syncs to 30 a minute per player, unless
[changed on the admin page](#user-agents-and-rate-limits).
