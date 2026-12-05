# Badlion nametag icons in ClientTag

This is the implementation guide for showing a player's Badlion nametag icon next to their name in
ClientTag. The data comes from the same `HasCosmeticBulk` RPC Clientmetics now uses; the missing
piece is the icon texture atlas.

## 1. Get the Badlion JWT

Reuse Clientmetics' `net/BadlionAuth` if ClientTag can take a soft dependency on it, or copy the
flow:

1. `LunarAuthenticator.fetchToken(uuid, name, SessionJoins::join, "LAUNCHER_BADLION_AUTHENTICATE")`
2. WebSocket `wss://owlmessenger.badlion.net/socket.io/?EIO=4&transport=websocket`
3. `40`, then `42["grpc", {"event":"auth-Auth-moonsworthAuth","uid":"…","payload":{"jwt":"<lunar>","fill_ip":true}}]`
4. Take `payload.jwt` (about 223 chars).
5. `42["auth", {"jwt":"<badlion>"}]` and wait for the permissions event.

Cache it for ~20 minutes; refresh on 401/403 or `grpc-status 16`.

## 2. Ask for the icons

```
POST https://launchermessenger.badlion.net/cosmetics.CosmeticsService/HasCosmeticBulk
authorization: Bearer <badlion jwt>
content-type: application/grpc
te: trailers

00 <len:4> 0A <len> {"uuids":["uuid1","uuid2",…]}
```

The response's `d` array is aligned with the request UUIDs:

```json
{"d":[{"d":[{"i":1,"t":"BLC_NAMETAG_ICON","o":{}}]},{"d":[]}]}
```

`t` values that matter for nametags:

| Type | Meaning |
| --- | --- |
| `BLC_NAMETAG_ICON` | Classic Badlion icon (2 known IDs) |
| `INSIDER_NAMETAG_ICON` | Insider/rank icon (76 known IDs) |
| `INSIDER_NAMETAG_BORDER` | Optional border around the icon |

Do **not** use `CheckCosmeticsBulk`; the load balancer only routes `HasCosmeticBulk`.

## 3. Icon IDs

The full catalogue is `blc_cosmetics_cosmetics.json` (`registeredCosmetics.BLC_NAMETAG_ICON` and
`registeredCosmetics.INSIDER_NAMETAG_ICON`). The current IDs:

`BLC_NAMETAG_ICON`

| ID | Name |
| --- | --- |
| 1 | BLC Icon |
| 2 | Gingerbread Man Icon |

`INSIDER_NAMETAG_ICON` (first and last shown; 1–76 are contiguous)

| ID | Name |
| --- | --- |
| 1 | Insider Icon |
| 2 | Youtube Icon |
| 3 | Twitch Icon |
| 4 | Mod Icon |
| 5 | SrMod Icon |
| 6 | Admin Icon |
| 7 | Trial Icon |
| 8 | Manager Icon |
| 9 | Dev Icon |
| 10 | Translator Icon |
| 11 | Tester Manager Icon |
| 12 | Tester Icon |
| … | … |
| 72 | DOOFNUSS Icon |
| 73 | Premium Shine Icon |
| 74 | RGB Admin Icon |
| 75 | RGB Star Icon |
| 76 | Sgs Winner Icon |

`INSIDER_NAMETAG_BORDER` has a single entry, ID 1 ("Insider Nametag Border").

## 4. Icon art

Badlion does not ship these as ordinary cape-style images. Its catalogue marks them
`hasModel: true`, and its webview's `getDirName` returns an **empty** directory for
`BLC_NAMETAG_ICON`, `INSIDER_NAMETAG_ICON` and `INSIDER_NAMETAG_BORDER`. The native client renders
the icon model next to the nametag.

Two practical approaches for ClientTag:

1. **Bake once (recommended).** Write a small offline tool that renders each icon model to a
   transparent 16×16 PNG, ship that atlas in ClientTag, and map `(type, id)` → sprite. This keeps
   the in-game path a simple texture blit.
2. **Render at runtime.** Load the icon model and draw it to a framebuffer once per ID, then reuse
   the texture. This needs the same MD5/model loader as the cape work and is heavier.

The model textures live under `https://cosmetics.badlion.net` (the same host as capes); for
model-textured types the pattern is:

```
https://cosmetics.badlion.net/<dir>/<id>/<dir>_<id>-<frame>.png   (animated)
https://cosmetics.badlion.net/<dir>/<dir>_<id>.png                (static)
```

For nametag icons `<dir>` is empty, which is why a direct sprite URL is not obvious; baking from
the model is the reliable route.

## 5. ClientTag integration

If ClientTag can see Clientmetics, the smallest change is:

```java
// Clientmetics already keeps the outfits and knows the icon type.
BadlionCosmetic icon = BadlionCosmeticManager.icon(uuid);
if (icon != null) {
    drawIcon(atlas.sprite(icon.type, icon.id), nameX + nameWidth + 2, nameY);
}
```

`Clientmetics` exposes `BadlionCosmeticManager.icon(UUID)` for exactly this, and
`outfit(UUID)` if you also want capes/other types.

If ClientTag stays independent:

1. Add a `BadlionIconManager` with a `Map<UUID, Icon>` cache.
2. On player-list change (and every 10–15s), call `HasCosmeticBulk` **once** for all visible UUIDs.
3. Parse `d[i].d`, keep the entry whose `t` ends with `NAMETAG_ICON`, remember `i`.
4. Render an 8×8 or 10×10 sprite after the name (and after any existing Lunar icon).
5. Respect ClientTag's existing icon visibility setting; don't call per-player.

Rate limiting is real: one bulk call per refresh is fine, one call per player is not.

## 6. Example

For `ooTriffle` (BLC Icon, ID 1) the response entry is:

```json
{"i":1,"t":"BLC_NAMETAG_ICON","o":{}}
```

For a player with no icon, the entry is `{"d":[]}`. The icon index is per-player, so keep the
request order and align `d[i]` by index, not by UUID.
