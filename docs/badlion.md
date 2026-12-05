# Badlion Client support

Status: **auth, bulk lookup, the MD5 cape model and the wardrobe's outfit tab implemented.** Badlion
capes are drawn with Badlion's own `cloak_v2` mesh; a baked 22×17 fallback is used if the assets
can't be loaded. Other Badlion cosmetic types (hats, wings, pets, …) are not rendered yet.

## Wardrobe

Badlion's gateway only reports an account's **equipped** cosmetics (`HasCosmeticBulk`), not the ones
it owns: its native client asks the launcher's private `getAvailableCosmetics` service for that, and
that service isn't routed by the gateway (every `Get*`/`Check*` path tried answers `503`). The native
client's own logs show `[getAvailableCosmetics] Rate Limited`, but that is its launcher, not this
gateway. The wardrobe's **Badlion** tab therefore:

- asks `HasCosmeticBulk` for the local player's UUID and lists the equipped cosmetics, with names
  from the Badlion install's `blc/cosmetics/cosmetics.json` when it can be read;
- previews the outfit, drawing capes through `PreviewRenderer.drawBadlionCape` (other types show
  "No preview");
- lets you toggle **your own cape** on and off locally (the cape card writes
  `Config.badlionCape`; the same switch is on the OneConfig page). Badlion itself isn't changed,
  and the other equipped cosmetics stay read-only — equipping them remains in Badlion's Locker.

`UpdateCosmeticData` is a second method the gateway does route (`POST
/cosmetics.CosmeticsService/UpdateCosmeticData` with the same field-1 JSON wrapper). The request
shape the native client logs is:

```json
{"cosmetic":-1,"type":"CAPE","delete":false,"extra_data":{"cloakRenderType":"DYNAMIC_CURVE","shoulders":true,"color":-1}}
```

That one changed a cape setting (`cosmetic:-1`, type-wide); equipping a specific cosmetic would use
its ID. It is not used by the wardrobe because, without an owned list, the only cosmetics it could
offer are the ones already equipped. If Badlion ever exposes the owned list (or the launcher service
becomes reachable), this is the call to use for a full tab.


## Gateway

Badlion's native client talks gRPC over HTTP/2 to:

```
https://launchermessenger.badlion.net
```

The RPC this mod uses for lookups is:

```
POST /cosmetics.CosmeticsService/HasCosmeticBulk
```

Do **not** use `CheckCosmeticsBulk` (or the other `Get*`/`Check*` paths): the AWS ALB only routes
known paths and answers `503` with `server: awselb/2.0` for the rest. This is what made the service
look dead during early probing. `UpdateCosmeticData` is routed too (see Wardrobe).

## Request format

The gRPC message is a protobuf message with **field 1 = a JSON string**:

```
gRPC frame:
  00 <length:4 BE> 0A <length varint> {"uuids":["uuid1","uuid2"]}
```

Headers:

```
authorization: Bearer <Badlion JWT>
content-type: application/grpc
te: trailers
```

## Response format

Same shape, field 1 is JSON:

```
00 <length:4 BE> 0A <length varint> {"d":[{"d":[...]},{"d":[]}]}
```

`d[i]` lines up with the UUID at index `i` in the request. Each entry's `d` array contains the
equipped cosmetics:

```json
{"i":1438,"t":"CAPE","o":{},"h":{"cloakRenderType":"DYNAMIC_CURVE","shoulders":false,"color":-1}}
```

- `i` cosmetic ID
- `t` cosmetic type (`CAPE`, `HAT`, `WINGS`, `BLC_NAMETAG_ICON`, …)
- `o` per-cosmetic data (model overrides, pet data, …)
- `h` global data (colour, render type, …)

A real response for two players:

```json
{"d":[{"d":[{"i":1438,"t":"CAPE","o":{}},{"i":1,"t":"BLC_NAMETAG_ICON","o":{}}]},{"d":[]}]}
```

## Authentication

**Most lookups need no token.** `HasCosmeticBulk` answers public outfits without an
`authorization` header (verified for real and unknown UUIDs), so `BadlionApi` tries that first and
only signs in if the gateway refuses it (401/403 or gRPC UNAUTHENTICATED/PERMISSION_DENIED). That
keeps capes working when the player's Lunar session is offline or the token exchange is broken.

The fallback JWT is obtained exactly the way Badlion's launcher does it:

1. Ask Lunar's authenticator for a token with initiator
   `LAUNCHER_BADLION_AUTHENTICATE` (`LunarAuthenticator.fetchToken(..., initiator)`), proving the
   game's Mojang session.
2. Connect to `wss://owlmessenger.badlion.net/socket.io/?EIO=4&transport=websocket`
   (Engine.IO v4 / socket.io).
3. Send `40`, then emit `grpc`:
   `["grpc", {"event":"auth-Auth-moonsworthAuth","uid":"…","payload":{"jwt":"<lunar token>","fill_ip":true}}]`
4. Read `payload.jwt` from the reply. It is a Badlion JWT (about 223 characters) with permissions
   `["view","blc4","user"]`.
5. Send `["auth", {"jwt":"<badlion jwt>"}]` and read the permission event.

Implemented in `net/BadlionAuth.java` (cached 20 minutes; invalidated on rejection).

## Implementation in this mod

- `net/BadlionAuth` — Lunar token → Moonsworth exchange, JWT cache (only used when the public
  lookup is refused).
- `net/BadlionApi` — `HasCosmeticBulk` request/response, gRPC framing, field-1 JSON; public lookup
  first.
- `cosmetic/BadlionCosmetic` — one `i/t/o/h` entry.
- `cosmetic/BadlionCosmeticManager` — snapshots nearby players every 10s, one bulk call, stores
  outfits; `outfit(uuid)` and `icon(uuid)` accessors.
- `cosmetic/BadlionAccount` — your own equipped outfit for the wardrobe (one `HasCosmeticBulk` call),
  its status, and the busy/refresh state.
- `asset/BadlionCatalog` — cosmetic names from the local Badlion install's
  `blc/cosmetics/cosmetics.json`; nothing is downloaded or bundled.
- `Config.badlion` — on/off (default on).

The manager backs off 10s → 300s on failures and only asks again when the visible player set
changes or after 15s.

## Capes

Badlion's source art is a 3D model atlas (a front design panel and a plain back panel on a display
stand), not a vanilla cape texture. The mod **bakes both panels into the normal cape layout** at the
atlas's own scale instead of rendering the MD5 model:

- `asset/BadlionFiles` downloads `cloak_<id>-0.png` (or the static/legacy fallback), crops the two
  panels (the rectangles inside the yellow presentation frame, about x 6.8%–49% and 55.7%–97.7%,
  y 6.5%–70.6%), and writes a `22×17`-layout PNG at the source's scale: a 704×736 atlas (8x) gives
  176×136, so detailed capes keep their detail instead of being flattened to 22×17.
  front at x 0–9, back at x 11–20, both y 0–16, with edge pixels filled.
- `CosmeticManager`/`Cloaks` then use that file exactly like a Lunar cloak: `Textures.get(...,
  Kind.CLOAK)` pads it to `64×32` at the same scale, and the vanilla cape layer draws it with normal
  cape swing.
- Files are cached under `config/clientmetics/cache/badlion/<id>-v3.png`.

Only texture frame 0 is used for the baked fallback; animated Badlion cape textures and the display
stand are ignored. The real model path above uses the whole atlas and its own animation.

## Cape model

Badlion's real cape is not a vanilla cape texture on the vanilla box: it is `cloak_v2.md5mesh` with
a `rect`, `curved` or `dynamic` animation, drawn with the 88×92 atlas. The assets are public:

- index: `https://client-jars.badlion.net/common-assets-v2/<version>-assets.json`
- chunks: `https://client-jars.badlion.net/common-assets-v2/assets/chunks/<sha1>-<chunkId>.zip`
  (range requests work, so one `.md5mesh`/`.md5anim` can be read out of a 50 MB chunk)

`asset/BadlionCapeModel` parses the mesh and animation and poses every frame; `render/BadlionCapeRenderer`
draws it in the cape layer with Badlion's mesh and atlas. The files come from the local Badlion
install when present (so they load instantly), otherwise from Badlion's public asset index/chunks;
the server copy is downloaded once and cached under `config/clientmetics/cache/badlion/`, and the
atlas comes from `cosmetics.badlion.net`. The model loads off the client thread; until it is ready
the baked vanilla-layout cape is drawn instead. The posed vertices are mapped into the vanilla cape
part's own box so the cape stays attached to the back; the renderer uses the mesh's rest pose, since
animating the vertices without animating the UVs stretches the design.

WaveyCapes/LegacyWaveyCapes (including PolyPlus's copy) replaces the vanilla cape layer, so an
optional mixin into `org.polyfrost.waveycapes.CapeLayer` draws the Badlion model there too, using the
vanilla cape layer's transforms. Without WaveyCapes the normal `LayerCape` hook is used.

A Badlion cape takes priority over the vanilla and other clients' capes: `Cloaks.capeFor` returns it
first, `hidesVanillaCape` suppresses the vanilla fallback while it loads, and LabyMod's model capes
are skipped for that player.

## Presence

Badlion stores an account's outfit, not its session: `HasCosmeticBulk` answers for players who
aren't on Badlion right now, and the gateway has no presence call (candidate paths such as
`/presence.PresenceService/HasPresenceBulk` are answered `503`). "Are they on Badlion right now?"
cannot be answered for arbitrary players, so the mod shows the equipped Badlion outfit whenever it
is available rather than guessing with a presence check.

## Nametag icons

See [clienttag-badlion-nametag-icons.md](clienttag-badlion-nametag-icons.md) for the ClientTag
guide, including the icon IDs and how to get them out of `HasCosmeticBulk`.

## Testing

- `CLIENTMETICS_AUTOTEST=badlion-outfit` opens the wardrobe's Badlion tab with a demo cape and hat
  (`BadlionAccount.loadDemo`, no network) and screenshots it to
  `run/screenshots/clientmetics-badlion-wardrobe.png`.
- `CLIENTMETICS_AUTOTEST=badlion-cape` seeds a Badlion cape for the local player
  (`BadlionCosmeticManager.remember`, no lookup) and screenshots it from behind and the front
  (`clientmetics-badlion-cape-*`); `CLIENTMETICS_BADLION_CAPE_ID` picks the cape (default 1438).
- `BadlionProbe` with `-Dclientmetics.badlionProbe=true` (or `CLIENTMETICS_AUTOTEST=badlion`) can
  still be used as a diagnostic, but its gateway paths predate this document; update it to
  `HasCosmeticBulk` before relying on it.
- The working standalone test used a Rust `reqwest` client with the same framing; Java's
  `HttpClient` uses HTTP/2 and the same headers in `BadlionApi`.
