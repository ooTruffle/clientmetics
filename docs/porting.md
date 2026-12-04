# Porting Clientmetics to every OneConfig version

Goal: one Clientmetics build per Minecraft version that OneConfig 1.9+ (and PolyCompose 3) ships
for. All of them are on OneConfig 1.9.3 and PolyCompose 3.0.6 (checked on
`repo.polyfrost.org`, 2026-11-23):

| Target | Loader | Java | Notes |
| --- | --- | --- | --- |
| 1.8.9 | Ornithe (Fabric Loader + OSL) | 25 here (8+ for the game) | MCP names, GL1 display lists |
| 1.21.1 | Fabric | 21 | Entity render state not yet split out |
| 1.21.4 | Fabric | 21 | Entity render states (since 1.21.2) |
| 1.21.5 | Fabric | 21 | Render pipelines replace most `RenderSystem` state |
| 1.21.8 | Fabric | 21 | GUI rendering moved to render states (1.21.6) |
| 1.21.10 | Fabric | 21 | |
| 1.21.11 | Fabric | 21 | Last obfuscated release |
| 26.1, 26.3 | Fabric | 25 | Unobfuscated; no intermediary remapping |
| 26.2 | Fabric | 25 | **Done** (`versions/modern`): unobfuscated, Mojang names, Loom without remapping |

Modern versions use Mojang's official mappings. The notes in the table are from memory of the
release changelogs and need confirming against each version when it's ported. For 26.2 they
held: Java 25, no obfuscation, entity render states and GUI render states.

## Layout

```
core/            plain Java (no Minecraft): net/, asset/ catalogues and files, cosmetic/ state
                 and accounts, model/ parsing, Molang, animation, Config, Consent logic,
                 HostClients detection, the preview outfits (render.Preview) and the wardrobe's
                 data (render.WardrobeSource). Talks to the game only through `platform.Game`.
compose/         what's built against PolyCompose and OneConfig: the Kotlin/Compose wardrobe and
                 notice (kotlin/), the OneConfig page, update notifications and the updater
                 (java/). Each version compiles it against its own PolyCompose and OneConfig.
versions/1.8.9/  the 1.8.9 code: mixins, CosmeticRenderer, PreviewRenderer, Textures, GL drawing
                 of models, TermsNoticeScreen, entrypoint, autotests, and the 1.8.9 halves of the
                 Compose screens (offscreen previews, WardrobePlatform).
versions/modern/ 26.2: the same pieces on render states and the submit-node collector
                 (CosmeticRenderer, PoseCanvas, Wearer), Fabric's client commands, and the modern
                 halves of the Compose screens (previews through PolyCompose's McContent).
libs/devcompat/  jars for 1.8.9 dev runs (see the README).
```

`core` is its own Gradle project so it's compiled against the oldest libraries any version has
(1.8.9's Gson and Log4j) and can't reach Minecraft by accident; each version compiles its sources
(and `compose/`'s) into its own jar. The shared Compose screens are abstract (`WardrobeScreen`,
`NoticeScreen`), and each version's `ComposeWardrobeScreen`/`ComposeNoticeScreen` hosts them in
that version's `Screen` and supplies the previews.

## Order

1. Done: detect Lunar Client, Dawn Client and Essential (`HostClients`) and leave each one's
   cosmetics to it.
2. Done: every game call the core makes is behind `platform.Game` (session, join, screens,
   nearby players), with `platform.LegacyGame` on 1.8.9 and `platform.ModernGame` on 26.2.
3. Done: the core is in `core/` as a Gradle subproject, the rest in `versions/1.8.9/`.
4. Done: `GeoModel`/`ObjModel` are parsed data in core, drawn through `model.ModelCanvas`: 1.8.9
   keeps its display lists (`GlCanvas`); 26.2 sends vertices to the frame's collector
   (`PoseCanvas`).
5. Done, on 26.2 rather than 1.21.11 (the newest PolyCompose and OneConfig target when this was
   started): entrypoint, `Game`, textures (`NativeImage` + `DynamicTexture`), a player render
   layer fed from the render state, cape and skin hooks through `PlayerSkin`, client commands
   through Fabric's API, terms screen, wardrobe previews.
6. Next: the other modern versions. 26.1 and 26.3 are likely small diffs from 26.2; 1.21.x needs
   remapping and older rendering, so it may be worth Stonecutter (`//? if >=1.21.5 {` comments)
   at that point rather than copies.
7. Build and dev-run every target in CI; the 1.8.9 autotests become per-version smoke tests.

## Per-version differences to expect

- Capes: 1.20.2+ give each player a `PlayerSkin` (`SkinTextures` in Yarn); the cape is swapped
  there rather than through `getLocationCape`.
- Cosmetics layer: a `RenderLayer`/`FeatureRenderer` on the player renderer; from 1.21.2 it gets
  an entity render state instead of the entity, so per-player data (UUID, outfit, limb angles) has
  to be copied into the state with a mixin.
- Skin pixels hidden by a cosmetic: the masked skin copy is swapped in where the cape is (the
  `PlayerSkin` from 1.20.2), and skin images are `NativeImage`s rather than `BufferedImage`s.
- Commands: Fabric's client command API instead of a chat mixin.
- Essential, Lunar and Dawn all run on modern Fabric, so `HostClients` matters more there: in
  Lunar Client Lunar cosmetics stay off, with Essential installed Essential stays off, and so on.
