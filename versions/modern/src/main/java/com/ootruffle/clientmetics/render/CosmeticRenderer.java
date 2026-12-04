package com.ootruffle.clientmetics.render;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.Catalog;
import com.ootruffle.clientmetics.asset.DawnCatalog;
import com.ootruffle.clientmetics.asset.EssentialCatalog;
import com.ootruffle.clientmetics.asset.GpuTextures;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.cosmetic.EquippedCosmetic;
import com.ootruffle.clientmetics.cosmetic.EssentialSnapshot;
import com.ootruffle.clientmetics.cosmetic.Outfits;
import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.model.GeoAnimation;
import com.ootruffle.clientmetics.model.GeoCosmetic;
import com.ootruffle.clientmetics.model.GeoModel;
import com.ootruffle.clientmetics.model.Molang;
import com.ootruffle.clientmetics.model.ObjModel;
import com.ootruffle.clientmetics.model.PoseCanvas;
import com.ootruffle.clientmetics.model.SkinCover;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelType;

/**
 * Draws Lunar cosmetics on a player, added to every player renderer as a layer:
 * <ul>
 *     <li><b>OBJ hats and bodywear</b> attach to the head or body part, like vanilla's head layer,
 *     then apply the model's {@code player} transformations from {@code hats.json} /
 *     {@code bodywear.json} in order. Lunar authors these in that part's space: blocks, Y down.</li>
 *     <li><b>GeckoLib cosmetics</b> are drawn in GeckoLib's space (feet at the origin, Y up, pixels),
 *     made by undoing the player renderer's flip. HEAD and SHOULDER items follow the head or body;
 *     bones named after a player part (head, body, arms, legs) follow that part.</li>
 * </ul>
 * Dawn cosmetics are GeckoLib-style models too, drawn the same way, except that only bones named
 * {@code anchor_head}, {@code anchor_body}, {@code anchor_leftarm}... follow the player's parts.
 * <p>
 * Cloaks aren't drawn here: they replace the vanilla cape texture (see {@link Cloaks}).
 * <p>
 * The layer only gets the player's render state; what else it needs about the player comes with
 * the state as a {@link Wearer}. Nothing is drawn straight away: each part is submitted to the
 * frame's {@link SubmitNodeCollector} with the matrix it has now.
 */
public final class CosmeticRenderer extends RenderLayer<AvatarRenderState, PlayerModel> {

    /** The player renderer's model-space origin sits this far above the feet. */
    private static final float MODEL_ORIGIN = 1.501F;
    /**
     * Blocks per unit of {@code hat_height_offset}. Lunar's own value isn't documented; the
     * models' {@code heightOffsetRange} (about -1 to 0.5) suggests a small step, so 1/8 block.
     */
    private static final float HEIGHT_OFFSET_UNIT = 0.125F;

    private enum Part {
        HEAD, BODY, RIGHT_ARM, LEFT_ARM, RIGHT_LEG, LEFT_LEG
    }

    public CosmeticRenderer(RenderLayerParent<AvatarRenderState, PlayerModel> renderer) {
        super(renderer);
    }

    /**
     * The outer skin layer pixels hidden by the Essential cosmetics this player wears, as
     * {@link SkinCover} rows, or null if none are. Only cosmetics that are actually drawn count:
     * their type is shown, they've loaded, and armour isn't hiding them. Render thread.
     */
    public static long[] skinMask(AbstractClientPlayer player, boolean slim) {
        long[] hidden = null;
        for (GeoCosmetic geo : maskingCosmetics(player)) {
            hidden = SkinCover.union(hidden, slim ? geo.skinMaskAlex : geo.skinMaskSteve);
        }
        return hidden;
    }

    /** The worn Essential cosmetics that are drawn and ship a skin mask: type shown, loaded, not hidden by armor. */
    private static List<GeoCosmetic> maskingCosmetics(AbstractClientPlayer player) {
        final Config config = Config.get();
        if (!config.enabled || !config.essentialOn() || player.isInvisible()) {
            return Collections.emptyList();
        }
        final EssentialSnapshot snapshot = Preview.essentialOutfitFor(player.getUUID());
        final EssentialCatalog catalog = snapshot == null ? null : EssentialCatalog.get();
        if (catalog == null) {
            return Collections.emptyList();
        }
        final boolean[] armor = Wearer.armor(player);
        List<GeoCosmetic> out = null;
        for (String cosmeticId : snapshot.equipped.values()) {
            final EssentialCatalog.Entry entry = catalog.entry(cosmeticId);
            if (!EssentialCatalog.isWearable(entry) || "CAPE".equals(entry.type) || !Outfits.essentialTypeShown(entry.type, config)) {
                continue;
            }
            final GeoCosmetic geo = Assets.get("geo", GeoCosmetic.essentialKey(entry.id, snapshot.variantOf(entry.id)),
                    GeoCosmetic::load);
            if (geo == null || (geo.skinMaskSteve == null && geo.skinMaskAlex == null)
                    || hiddenByArmor(armor, geo.hiddenByArmor)) {
                continue;
            }
            if (out == null) {
                out = new java.util.ArrayList<>(2);
            }
            out.add(geo);
        }
        return out == null ? Collections.<GeoCosmetic>emptyList() : out;
    }

    @Override
    public void submit(PoseStack pose, SubmitNodeCollector collector, int light, AvatarRenderState state,
                       float yRot, float xRot) {
        final Wearer wearer = state.getData(Wearer.KEY);
        final Config config = Config.get();
        if (wearer == null || !config.enabled || state.isInvisible) {
            return;
        }
        final Catalog catalog = Catalog.get();
        final List<EquippedCosmetic> outfit = catalog == null || !config.lunarOn() ? Collections.<EquippedCosmetic>emptyList()
                : Preview.outfitFor(wearer.uuid);
        // Wardrobe previews show one outfit (Lunar or Dawn) on its own.
        final DawnCatalog dawnCatalog = config.dawnOn() ? DawnCatalog.get() : null;
        final Collection<String> dawn = dawnCatalog == null ? null : Preview.dawnOutfitFor(wearer.uuid);
        final EssentialCatalog essentialCatalog = config.essentialOn() ? EssentialCatalog.get() : null;
        EssentialSnapshot essential = essentialCatalog == null ? null : Preview.essentialOutfitFor(wearer.uuid);
        if (wearer.self && !config.showOwn && !Preview.isRendering()) {
            essential = null;
        }
        final PlayerModel model = getParentModel();
        // This mod's own cosmetic, whatever else they wear.
        // The ArkoSharks: only on you, and only with the bell collar's grant (see the Clientmetics tab).
        if (wearer.self && Recolours.ownModelsUnlocked() && (config.showOwn || Preview.isRendering())) {
            if (Preview.showsOwn(WardrobeSource.ARKOSHARK_TECH, config.arkoSharkTech)) {
                ArkoSharkTech.render(pose, collector, light, model);
            }
            if (Preview.showsOwn(WardrobeSource.ARKOSHARK, config.arkoShark)) {
                ArkoShark.render(pose, collector, light, model);
            }
        }
        BellCollar.render(pose, collector, light, model, wearer);
        if (outfit.isEmpty() && (dawn == null || dawn.isEmpty()) && (essential == null || essential.equipped.isEmpty())) {
            return;
        }
        final Draw draw = new Draw(pose, collector, light, model, wearer, state.skin.model() == PlayerModelType.SLIM);
        Molang.Scope scope = null;
        for (EquippedCosmetic cosmetic : outfit) {
            final Catalog.Entry entry = catalog.entry(cosmetic.id);
            if (entry == null || "cloak".equals(entry.category)) {
                continue; // Unknown IDs (newer than this install's catalogue) are skipped.
            }
            if (entry.geckolib) {
                if (config.showGeckolib) {
                    if (scope == null) {
                        scope = scope(draw, state);
                    }
                    renderGeo(draw, Outfits.geo(entry), cosmetic, scope, null, null, "lunar:" + cosmetic.id, null, false);
                }
            } else {
                renderObj(draw, catalog, entry, cosmetic, state.showHat);
            }
        }
        if (dawn != null) {
            for (String slug : dawn) {
                final DawnCatalog.Entry entry = dawnCatalog.entry(slug);
                if (entry == null || entry.geo == null || !entry.hasReadableTexture() || !Outfits.dawnTypeShown(entry.type, config)) {
                    continue;
                }
                if (scope == null) {
                    scope = scope(draw, state);
                }
                renderGeo(draw, Assets.get("geo", GeoCosmetic.dawnKey(slug), GeoCosmetic::load), null, scope, null, null,
                        "dawn:" + slug, null, false);
            }
        }
        if (essential != null) {
            for (String cosmeticId : essential.equipped.values()) {
                final EssentialCatalog.Entry entry = essentialCatalog.entry(cosmeticId);
                // Minecraft capes and "Cape Disabled" aren't models; Essential capes go through the
                // vanilla cape layer (see Cloaks).
                if (!EssentialCatalog.isWearable(entry) || "CAPE".equals(entry.type)
                        || !Outfits.essentialTypeShown(entry.type, config)) {
                    continue;
                }
                final String variant = essential.variantOf(entry.id);
                final GeoCosmetic geo = Assets.get("geo", GeoCosmetic.essentialKey(entry.id, variant), GeoCosmetic::load);
                if (geo == null) {
                    continue;
                }
                if (scope == null) {
                    scope = scope(draw, state);
                }
                // Many Essential clothes have a cube exactly the size of the body, on the skin's own
                // surface; they're drawn pulled slightly towards the camera so they win instead of flickering.
                renderGeo(draw, geo, null, scope, essential.positionAdjustment(entry.id),
                        Outfits.hiddenBones(essential, entry.id, geo), "essential:" + entry.id, null, true);
            }
        }
    }

    /** Arm bones drawn in first person so far (dev checks). */
    public static volatile int firstPersonBones;

    /**
     * Draws the Essential cosmetics' parts that follow an arm (a shirt's sleeve, gloves, bracelets)
     * on your first-person arm, after the player renderer has submitted it. That leaves the model
     * posed for first person and the matrix in the player model's space, as in the world, so the
     * arm bones line up the same way. Render thread.
     */
    public static void renderFirstPersonArm(PlayerModel model, PoseStack pose, SubmitNodeCollector collector, int light,
                                            boolean right) {
        final Minecraft mc = Minecraft.getInstance();
        final AbstractClientPlayer player = mc.player;
        final Config config = Config.get();
        if (player == null || !config.enabled || !config.essentialOn() || player.isInvisible() || !config.showOwn) {
            return;
        }
        final EssentialCatalog catalog = EssentialCatalog.get();
        final EssentialSnapshot essential = catalog == null ? null : Preview.essentialOutfitFor(player.getUUID());
        if (essential == null || essential.equipped.isEmpty()) {
            return;
        }
        final Draw draw = new Draw(pose, collector, light, model, Wearer.of(player),
                player.getSkin().model() == PlayerModelType.SLIM);
        final Part arm = right ? Part.RIGHT_ARM : Part.LEFT_ARM;
        Molang.Scope scope = null;
        for (String cosmeticId : essential.equipped.values()) {
            final EssentialCatalog.Entry entry = catalog.entry(cosmeticId);
            if (!EssentialCatalog.isWearable(entry) || "CAPE".equals(entry.type) || !Outfits.essentialTypeShown(entry.type, config)) {
                continue;
            }
            final GeoCosmetic geo = Assets.get("geo", GeoCosmetic.essentialKey(entry.id, essential.variantOf(entry.id)),
                    GeoCosmetic::load);
            if (geo == null) {
                continue;
            }
            if (scope == null) {
                final float age = player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
                scope = scope(draw, 0, 0, age, 0, 0, player.yBodyRot, player.isCrouching(), player.isInWater());
            }
            // As in the world: the sleeve sits on the arm's own surface, so it's pulled towards the camera.
            renderGeo(draw, geo, null, scope, essential.positionAdjustment(entry.id),
                    Outfits.hiddenBones(essential, entry.id, geo), "essential:" + entry.id, arm, true);
        }
    }

    /** Where a cosmetic is drawn: the frame's matrix and collector, and whose model it follows. */
    private static final class Draw {
        final PoseStack pose;
        final SubmitNodeCollector collector;
        final int light;
        final PlayerModel model;
        final Wearer wearer;
        final boolean slim;

        Draw(PoseStack pose, SubmitNodeCollector collector, int light, PlayerModel model, Wearer wearer, boolean slim) {
            this.pose = pose;
            this.collector = collector;
            this.light = light;
            this.model = model;
            this.wearer = wearer;
            this.slim = slim;
        }

        PoseCanvas canvas(Identifier texture, boolean pulledForward) {
            final RenderType type = pulledForward ? RenderTypes.entityCutoutZOffset(texture) : RenderTypes.entityTranslucent(texture);
            return new PoseCanvas(pose, collector, type, light);
        }
    }

    // ---- OBJ ----

    private static void renderObj(Draw draw, Catalog catalog, Catalog.Entry entry, EquippedCosmetic cosmetic, boolean hatLayer) {
        final Catalog.ModelSettings settings = catalog.model(entry.modelName);
        if (settings == null) {
            return; // Old non-GeckoLib wings and similar have no shared model to draw.
        }
        final boolean head = "HEAD".equalsIgnoreCase(settings.bodyPart);
        final Config config = Config.get();
        if (head ? !config.showHats : !config.showBodywear) {
            return;
        }
        final boolean[] armor = draw.wearer.armor;
        final boolean helmet = armor[3];
        if (!Preview.isPreviewing()
                && (head ? helmet && !cosmetic.showOverHelmet : armor[2] && !cosmetic.showOverChestplate)) {
            return;
        }
        final ObjModel obj = Outfits.obj(settings);
        final Identifier texture = GpuTextures.get(entry.resource, Textures.Kind.MODEL,
                Recolours.colour(draw.wearer.uuid, "lunar:" + cosmetic.id));
        if (obj == null || texture == null) {
            return;
        }
        final PoseCanvas canvas = draw.canvas(texture, false);
        draw.pose.pushPose();
        (head ? draw.model.head : draw.model.body).translateAndRotate(draw.pose);
        if (head && cosmetic.hatHeightOffset != 0) {
            float offset = cosmetic.hatHeightOffset;
            if (settings.minHeightOffset < settings.maxHeightOffset) {
                offset = Mth.clamp(offset, settings.minHeightOffset, settings.maxHeightOffset);
            }
            draw.pose.translate(0, -offset * HEIGHT_OFFSET_UNIT, 0); // Model space is Y down.
        }
        if (head) {
            // Lunar's head attachment is turned a quarter turn from the vanilla head part: its
            // head models face +Z and their transforms begin with a 90 degree turn, which only
            // lands masks, glasses and bandanna knots right with this base turn.
            canvas.rotate(90, 0, 1, 0);
        }
        applyTransforms(canvas, settings.transformations, helmet, hatLayer);
        obj.render(canvas);
        draw.pose.popPose();
    }

    /**
     * Applies {@code transformations} in order. Each one's values are either plain (always used),
     * or keyed: {@code player} (in-world), {@code helmet} / {@code skin_layer} (scale variants while
     * a helmet or the hat layer is on) and {@code gui} (menus only, ignored here).
     */
    private static void applyTransforms(PoseCanvas canvas, Iterable<JsonElement> transforms, boolean helmet, boolean hatLayer) {
        for (JsonElement t : transforms) {
            if (!t.isJsonObject()) {
                continue;
            }
            final JsonObject o = t.getAsJsonObject();
            final String type = o.has("transformType") ? o.get("transformType").getAsString() : "";
            final JsonObject values = o.has("values") && o.get("values").isJsonObject() ? o.getAsJsonObject("values") : null;
            if (values == null) {
                continue;
            }
            JsonObject v = null;
            if (values.has("player") && values.get("player").isJsonObject()) {
                v = values.getAsJsonObject("player");
            } else if (helmet && values.has("helmet") && values.get("helmet").isJsonObject()) {
                v = values.getAsJsonObject("helmet");
            } else if (!helmet && hatLayer && values.has("skin_layer") && values.get("skin_layer").isJsonObject()) {
                v = values.getAsJsonObject("skin_layer");
            } else if (values.has("x") || values.has("angle")) {
                v = values;
            }
            if (v == null) {
                continue;
            }
            final float x = num(v, "x", "scale".equals(type) ? 1 : 0);
            final float y = num(v, "y", "scale".equals(type) ? 1 : 0);
            final float z = num(v, "z", "scale".equals(type) ? 1 : 0);
            switch (type) {
                case "translate":
                    canvas.translate(x, y, z);
                    break;
                case "scale":
                    canvas.scale(x, y, z);
                    break;
                case "rotate":
                    canvas.rotate(num(v, "angle", 0), x, y, z);
                    break;
                default:
                    break;
            }
        }
    }

    private static float num(JsonObject o, String key, float def) {
        final JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsFloat() : def;
    }

    // ---- GeckoLib ----

    /**
     * {@code cosmetic} is the Lunar equip settings, or null for a Dawn or Essential cosmetic (its own
     * data decides). {@code adjustment} is an extra offset in pixels (Y up), or null; {@code hiddenBones} are
     * bone names to leave out, or null. {@code key} names the cosmetic for {@link Recolours}.
     */
    private static void renderGeo(Draw draw, GeoCosmetic geo, EquippedCosmetic cosmetic, Molang.Scope scope,
                                  float[] adjustment, Set<String> hiddenBones, String key, Part only, boolean pulledForward) {
        scope.usePersistent(VARIABLES.computeIfAbsent(draw.wearer.player, p -> new java.util.HashMap<>())
                .computeIfAbsent(key, k -> new java.util.HashMap<>()));
        try {
            drawGeo(draw, geo, cosmetic, scope, adjustment, hiddenBones, key, only, pulledForward);
        } finally {
            scope.usePersistent(null);
        }
    }

    /**
     * Each player's cosmetics' Molang {@code variable.*} values, kept between frames as Lunar does
     * (the shoulder Minime eases onto the shoulder with them), by cosmetic key. Render thread.
     */
    private static final java.util.Map<AbstractClientPlayer, java.util.Map<String, java.util.Map<String, Double>>> VARIABLES =
            new java.util.WeakHashMap<>();

    private static void drawGeo(Draw draw, GeoCosmetic geo, EquippedCosmetic cosmetic, Molang.Scope scope,
                                float[] adjustment, Set<String> hiddenBones, String key, Part only, boolean pulledForward) {
        if (geo == null || geo.isEmptyModel()) {
            return; // Particle-only effects: nothing to draw, so don't upload their particle sheets.
        }
        final boolean[] armor = draw.wearer.armor;
        if (cosmetic != null ? hiddenByArmor(armor, geo.type, cosmetic) : hiddenByArmor(armor, geo.hiddenByArmor)) {
            return;
        }
        Identifier texture = GpuTextures.get(geo.texturePath, Textures.Kind.MODEL,
                Recolours.colour(draw.wearer.uuid, key));
        if (texture == null) {
            return;
        }
        if (geo.miniMe) {
            texture = MiniMeSkins.textureFor(draw.wearer.player, texture);
        }
        geo.applyOptions(scope);
        final GeoAnimation animation = Config.get().animate ? geo.currentAnimation(scope) : null;
        final double animTime = scope.get("query.anim_time");
        final Part rootPart = "HEAD".equalsIgnoreCase(geo.attachedBone) ? Part.HEAD
                : "SHOULDER".equalsIgnoreCase(geo.attachedBone) ? Part.BODY : null;
        if (only != null && (geo.anchored || rootPart != null)) {
            return; // Drawn whole on the head or body: nothing of it follows an arm.
        }

        final PoseCanvas canvas = draw.canvas(texture, pulledForward);
        final PlayerModel model = draw.model;
        canvas.push();
        // Undo the player renderer's flip: feet at the origin, Y up, X un-mirrored. Crouching moves
        // the whole model down before this (the renderer's offset), so nothing to add for it here.
        canvas.translate(0, MODEL_ORIGIN, 0);
        canvas.scale(-1, -1, 1);
        canvas.scale(1 / 16F, 1 / 16F, 1 / 16F);
        if (adjustment != null) {
            // Essential's PLAYER_POSITION_ADJUSTMENT is in pixels (its POSITION_RANGE is +-1 or +-2).
            canvas.translate(adjustment[0], adjustment[1], adjustment[2]);
        }
        for (float[] offset : geo.armorOffsets) {
            final int slot = (int) offset[0];
            if (slot >= 0 && slot < armor.length && armor[slot]) {
                canvas.translate(offset[1], offset[2], offset[3]);
            }
        }
        geo.model(scope).render(canvas, new GeoModel.BoneHook() {
            @Override
            public void beforeBone(GeoModel.Bone bone) {
                if (geo.anchored) {
                    final Part anchor = anchorFor(bone.name);
                    if (anchor != null) {
                        followPart(canvas, part(model, anchor));
                    }
                    return;
                }
                if (rootPart != null) {
                    if (bone.isRoot()) {
                        followPart(canvas, part(model, rootPart));
                    }
                    return;
                }
                final Part part = partFor(bone.name);
                if (part != null) {
                    followPart(canvas, part(model, part));
                }
            }

            @Override
            public boolean skip(GeoModel.Bone bone) {
                return hiddenBones != null && hiddenBones.contains(bone.name.toLowerCase(Locale.ROOT));
            }

            @Override
            public boolean draws(GeoModel.Bone bone) {
                if (only == null) {
                    return true;
                }
                if (partFor(bone.name) == only) {
                    firstPersonBones++;
                    return true;
                }
                return false;
            }

            @Override
            public GeoAnimation.Pose pose(GeoModel.Bone bone) {
                if (animation == null) {
                    return null;
                }
                final GeoAnimation.Pose pose = new GeoAnimation.Pose();
                return animation.pose(bone.name, animTime, scope, pose) ? pose : null;
            }
        });
        canvas.pop();
    }

    private static boolean hiddenByArmor(boolean[] armor, String type, EquippedCosmetic cosmetic) {
        if (Preview.isPreviewing()) {
            return false; // Wardrobe previews always show the cosmetic.
        }
        switch (type.toLowerCase(Locale.ROOT)) {
            case "hat":
            case "glasses":
            case "mask":
                return !Config.get().showHats || armor[3] && !cosmetic.showOverHelmet;
            case "backpack":
            case "suits":
            case "bodywear":
            case "neckwear":
                return armor[2] && !cosmetic.showOverChestplate;
            case "belts":
                return armor[1] && !cosmetic.showOverLeggings;
            case "shoes":
                return armor[0] && !cosmetic.showOverBoots;
            default:
                return false;
        }
    }

    private static boolean hiddenByArmor(boolean[] armor, int[] slots) {
        if (Preview.isPreviewing()) {
            return false; // Wardrobe previews always show the cosmetic.
        }
        for (int slot : slots) {
            if (slot >= 0 && slot < armor.length && armor[slot]) {
                return true;
            }
        }
        return false;
    }

    /** Dawn's attachment bones: {@code anchor_head}, {@code anchor_body}, {@code anchor_leftarm}... */
    private static Part anchorFor(String boneName) {
        final String n = boneName.toLowerCase(Locale.ROOT);
        return n.startsWith("anchor_") ? partFor(n.substring(7)) : null;
    }

    /**
     * Applies a vanilla limb's rotation about its pivot, converted from the player model's space
     * (Y and X flipped) into GeckoLib's: X and Y rotations change sign, Z doesn't. Units are pixels.
     */
    private static void followPart(PoseCanvas canvas, ModelPart limb) {
        // The cosmetic's bones sit where the limb's pivot is when standing. Crouching (and some
        // animation mods) move the pivot itself, e.g. the legs back and up and the head down,
        // so carry the bones along: rotate about the pivot where it is now, starting from where
        // it was. The model's own rest pose says where that is (slim arms sit half a pixel lower).
        final PartPose rest = limb.getInitialPose();
        canvas.translate(-limb.x, MODEL_ORIGIN * 16 - limb.y, limb.z);
        if (limb.zRot != 0) {
            canvas.rotate((float) Math.toDegrees(limb.zRot), 0, 0, 1);
        }
        if (limb.yRot != 0) {
            canvas.rotate((float) -Math.toDegrees(limb.yRot), 0, 1, 0);
        }
        if (limb.xRot != 0) {
            canvas.rotate((float) -Math.toDegrees(limb.xRot), 1, 0, 0);
        }
        canvas.translate(rest.x(), -(MODEL_ORIGIN * 16 - rest.y()), -rest.z());
    }

    private static ModelPart part(PlayerModel model, Part part) {
        switch (part) {
            case HEAD:
                return model.head;
            case BODY:
                return model.body;
            case RIGHT_ARM:
                return model.rightArm;
            case LEFT_ARM:
                return model.leftArm;
            case RIGHT_LEG:
                return model.rightLeg;
            default:
                return model.leftLeg;
        }
    }

    /** {@code bipedHead}, {@code armorHead}, {@code Head}, {@code right_arm}, {@code RightArm}... */
    private static Part partFor(String boneName) {
        String n = boneName.toLowerCase(Locale.ROOT).replace("_", "");
        if (n.startsWith("biped")) {
            n = n.substring(5);
        } else if (n.startsWith("armor")) {
            n = n.substring(5);
        }
        switch (n) {
            case "head":
                return Part.HEAD;
            case "body":
                return Part.BODY;
            case "rightarm":
            case "armright": // Essential: arm_right
                return Part.RIGHT_ARM;
            case "leftarm":
            case "armleft":
                return Part.LEFT_ARM;
            case "rightleg":
            case "legright":
                return Part.RIGHT_LEG;
            case "leftleg":
            case "legleft":
                return Part.LEFT_LEG;
            default:
                return null;
        }
    }

    private static Molang.Scope scope(Draw draw, AvatarRenderState state) {
        return scope(draw, state.walkAnimationPos, state.walkAnimationSpeed, state.ageInTicks, state.yRot, state.xRot,
                state.bodyRot, state.isCrouching, state.isInWater);
    }

    /**
     * The Molang queries cosmetic animations read. Speeds are blocks per second; local velocities
     * are relative to the body (Z forward, X sideways). Anything not set here reads as 0.
     */
    private static Molang.Scope scope(Draw draw, float limbSwing, float limbSwingAmount, float ageInTicks,
                                      float netHeadYaw, float headPitch, float bodyYaw, boolean sneaking, boolean inWater) {
        final Wearer w = draw.wearer;
        final double time = ageInTicks / 20.0;
        final double yaw = Math.toRadians(bodyYaw);
        final double localX = w.dx * Math.cos(yaw) + w.dz * Math.sin(yaw);
        final double localZ = -w.dx * Math.sin(yaw) + w.dz * Math.cos(yaw);
        final double speed = Math.sqrt(w.dx * w.dx + w.dz * w.dz);
        final double moving = Math.min(1, limbSwingAmount * 2);
        return new Molang.Scope()
                .set("query.anim_time", time)
                .set("query.life_time", time)
                .set("query.head_y_rotation", netHeadYaw)
                .set("query.head_x_rotation", headPitch)
                // Relative to the body, like head_y_rotation: cosmetics are drawn in the body's own
                // frame, where its yaw is already applied. Lunar's shoulder pets turn their root by
                // -q.body_y_rotation, and an absolute yaw swung them around the wearer.
                .set("query.body_y_rotation", 0)
                .set("query.is_crouching", sneaking ? 1 : 0)
                .set("query.is_sneaking", sneaking ? 1 : 0)
                .set("query.is_running", w.sprinting ? 1 : 0)
                .set("query.is_sprinting", w.sprinting ? 1 : 0)
                .set("query.is_swimming", inWater ? 1 : 0)
                .set("query.is_in_water", inWater ? 1 : 0)
                .set("query.is_on_ground", w.onGround ? 1 : 0)
                .set("query.is_moving", speed > 0.1 ? 1 : 0)
                .set("query.ground_speed", speed)
                .set("query.ground_speed_smoothed", speed)
                .set("context.ground_speed_smoothed", speed)
                .set("query.modified_move_speed", limbSwingAmount)
                .set("query.modified_distance_moved", limbSwing)
                .set("query.y_velocity", w.dy)
                .set("query.local_x_velocity", localX)
                .set("query.local_z_velocity", localZ)
                .set("context.local_x_velocity_smoothed", localX)
                .set("context.local_y_velocity_smoothed", w.dy)
                .set("context.local_z_velocity_smoothed", localZ)
                .set("context.y_velocity_smoothed", w.dy)
                .set("context.lvs_x", localX)
                .set("context.lvs_y", w.dy)
                .set("context.lvs_z", localZ)
                .set("context.is_moving_smoothed", moving)
                .set("context.is_walking_smoothed", moving)
                .set("context.movement_speed_smoothed", speed)
                .set("context.normalized_ground_speed", Math.min(1, speed / 5.6))
                .set("context.distance_moved", w.distanceWalked)
                .set("context.timer", time)
                .set("variable.is_slim_skin", draw.slim ? 1 : 0)
                .set("query.is_slim_model", draw.slim ? 1 : 0)
                .set("variable.moving", speed > 0.1 ? 1 : 0)
                .set("variable.idle", speed > 0.1 ? 0 : 1);
    }

}
