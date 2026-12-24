package com.ootruffle.clientmetics.render;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.ootruffle.clientmetics.Config;
import com.ootruffle.clientmetics.asset.Assets;
import com.ootruffle.clientmetics.asset.LabyModCatalog.Item;
import com.ootruffle.clientmetics.asset.LabyModCatalog.PetPlacement;
import com.ootruffle.clientmetics.asset.LabyModFiles;
import com.ootruffle.clientmetics.asset.Textures;
import com.ootruffle.clientmetics.compat.OverflowAnimationsCompat;
import com.ootruffle.clientmetics.cosmetic.Recolours;
import com.ootruffle.clientmetics.model.GeoAnimation;
import com.ootruffle.clientmetics.model.GeoModel;
import com.ootruffle.clientmetics.model.LabyModModel;
import com.ootruffle.clientmetics.model.Molang;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.entity.player.EnumPlayerModelParts;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;

final class LabyModRenderer {

    private LabyModRenderer() {}

    static void render(List<Item> items, AbstractClientPlayer player, ModelPlayer model, Molang.Scope scope,
                       float partialTicks, boolean preview) {
        final Config config = Config.get();
        final boolean moving = scope.get("query.is_moving") != 0;
        for (Item item : items) {
            if (!shown(item.category(), config, preview)
                    || ("CLOAK".equals(item.category()) && !preview && !player.isWearing(EnumPlayerModelParts.CAPE))
                    || (!preview && (("IDLE_ONLY".equals(item.moveType()) && moving)
                    || ("MOVE_ONLY".equals(item.moveType()) && !moving)))) {
                continue;
            }
            final LabyModModel cosmetic = LabyModModel.get(item.id());
            final int colour = Recolours.colour(player.getUniqueID(), Recolours.labyModKey(item.id()));
            final ResourceLocation texture = texture(item, colour);
            if (cosmetic != null && texture != null) {
                final GeoAnimation clip = config.animate ? cosmetic.animation(scope) : null;
                draw(item, player, model, scope, partialTicks, preview, cosmetic.geometry(), clip, texture, colour);
            }
        }
    }

    static boolean supports(Item item) {
        return shown(item.category(), Config.get(), true);
    }

    static boolean hasRenderableCape(Item item) {
        return item.replacesCape() && LabyModModel.get(item.id()) != null
                && Textures.get(item.texture(), Textures.Kind.MODEL) != null;
    }

    private static ResourceLocation texture(Item item, int colour) {
        if (item.skin() == null) {
            return Textures.get(item.texture(), Textures.Kind.MODEL, item.colours().isEmpty() ? colour : -1);
        }
        final Minecraft game = Minecraft.getMinecraft();
        if (!LabyModFiles.offlineCatalog()) {
            final MinecraftProfileTexture skin = Assets.get("labymod-skin", item.skin().toString(), key -> {
                final var service = game.getSessionService();
                final var profile = service.fillProfileProperties(new GameProfile(item.skin(), null), true);
                return service.getTextures(profile, true).get(MinecraftProfileTexture.Type.SKIN);
            });
            if (skin != null) {
                return game.getSkinManager().loadSkin(skin, MinecraftProfileTexture.Type.SKIN);
            }
        }
        return DefaultPlayerSkin.getDefaultSkin(item.skin());
    }

    private static boolean shown(String category, Config config, boolean preview) {
        return switch (category) {
            case "HAT", "HEADWEAR", "HEADGEAR", "FACE" -> preview || config.showHats;
            case "BACK", "BODY", "BODYWEAR", "LANYARD" -> preview || config.showBodywear;
            case "CLOAK" -> preview || config.showCloaks;
            case "WING", "AURA", "AURAS", "UNDERGLOW", "PETS" -> preview || config.showGeckolib;
            default -> false;
        };
    }

    private static void draw(Item item, AbstractClientPlayer player, ModelPlayer model, Molang.Scope scope,
                             float partialTicks, boolean preview, GeoModel geometry, GeoAnimation clip,
                             ResourceLocation texture, int colour) {
        Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
        GlStateManager.pushMatrix();
        try {
            if (item.pet() != PetPlacement.GROUND
                    && !"CLOAK".equals(item.category()) && OverflowAnimationsCompat.modelDropsWhenSneaking(player)) {
                GlStateManager.translate(0, 0.2F, 0);
            }
            final float unit = 1 / 16F;
            position(item, player, model, unit, partialTicks, preview);
            final float scale = item.scale();
            // LabyMod cuboids are authored around the attachment pivot. GeoModel flips X for Java.
            GlStateManager.scale(-scale * unit, -scale * unit, scale * unit);
            final float[] offset = item.offset();
            if (offset != null) {
                GlStateManager.translate(-offset[0], offset[1], offset[2]);
            }
            final int light = preview || player.isBurning() ? 0x00f000f0 : player.getBrightnessForRender(partialTicks);
            final BoneAppearance appearance = new BoneAppearance(item, "slim".equals(player.getSkinType()),
                    clip, scope, light, colour);
            try {
                geometry.render(appearance);
            } finally {
                appearance.setGlow(0);
            }
        } finally {
            GlStateManager.color(1, 1, 1, 1);
            GlStateManager.popMatrix();
        }
    }

    private static void position(Item item, AbstractClientPlayer player, ModelPlayer model,
                                 float unit, float partialTicks, boolean preview) {
        final int side = item.rightSide() ? -1 : 1;
        switch (item.pet()) {
            case GROUND:
                GlStateManager.translate(side * 0.85F, 24 * unit, 0.25F);
                return;
            case SHOULDER:
                if ("ARM".equals(item.attachment())) {
                    (item.rightSide() ? model.bipedRightArm : model.bipedLeftArm).postRender(unit);
                    GlStateManager.translate(side * unit, -2 * unit, 0);
                } else {
                    model.bipedBody.postRender(unit);
                    GlStateManager.translate(side * 6 * unit, -unit, 0);
                }
                return;
            default:
                break;
        }
        if ("CLOAK".equals(item.category())) {
            capePose(player, partialTicks, preview, item.replacesCape());
        } else if ("HEAD".equals(item.attachment())) {
            model.bipedHead.postRender(unit);
        } else {
            model.bipedBody.postRender(unit);
        }
    }

    /** Follow the vanilla cape's swing so overlay meshes sit on capes worn underneath them. */
    private static void capePose(AbstractClientPlayer player, float partialTicks, boolean preview, boolean replacesCape) {
        GlStateManager.translate(0, 0, 0.125F);
        float lift = 0;
        float swing = 0;
        float sway = 0;
        if (!preview) {
            final double dx = lerp(player.prevChasingPosX, player.chasingPosX, partialTicks)
                    - lerp(player.prevPosX, player.posX, partialTicks);
            final double dy = lerp(player.prevChasingPosY, player.chasingPosY, partialTicks)
                    - lerp(player.prevPosY, player.posY, partialTicks);
            final double dz = lerp(player.prevChasingPosZ, player.chasingPosZ, partialTicks)
                    - lerp(player.prevPosZ, player.posZ, partialTicks);
            final double yaw = Math.toRadians(lerp(player.prevRenderYawOffset, player.renderYawOffset, partialTicks));
            final double sin = Math.sin(yaw);
            final double cos = -Math.cos(yaw);
            lift = MathHelper.clamp_float((float) dy * 10, -6, 32);
            swing = Math.max(0, (float) (dx * sin + dz * cos) * 100);
            sway = (float) (dx * cos - dz * sin) * 100;
            final float stride = (float) lerp(player.prevDistanceWalkedModified, player.distanceWalkedModified, partialTicks);
            final float bob = (float) lerp(player.prevCameraYaw, player.cameraYaw, partialTicks);
            lift += MathHelper.sin(stride * 6) * 32 * bob;
            if (player.isSneaking()) {
                lift += 25;
                GlStateManager.translate(0, 0.142F, -0.0178F);
            }
        }
        GlStateManager.rotate(6 + swing / 2 + lift, 1, 0, 0);
        GlStateManager.rotate(sway / 2, 0, 0, 1);
        GlStateManager.rotate(-sway / 2, 0, 1, 0);
        // Model cloaks start one pixel behind their pivot. Keep overlays just outside vanilla cloth.
        GlStateManager.translate(0, 0, replacesCape ? -1 / 16F : 0.002F);
    }

    private static double lerp(double previous, double current, float partialTicks) {
        return previous + (current - previous) * partialTicks;
    }

    private static final java.util.regex.Pattern TEXTURE_ID = java.util.regex.Pattern.compile("[0-9a-f]{32}");
    private static final java.util.regex.Pattern STRENGTH = java.util.regex.Pattern.compile("[0-9]{1,3}");

    /** LabyMod's named layer bones show alternate meshes for textures, skin types, and positions. */
    static boolean visibleLayer(String bone, String textureId, boolean slim, boolean rightSide) {
        if (!bone.startsWith("layer_")) {
            return true;
        }
        final String[] parts = bone.split("_", 4);
        if (parts.length < 2) {
            return true;
        }
        final String selector = parts[1];
        final boolean matches;
        switch (selector) {
            case "slim":
                matches = slim;
                break;
            case "right":
                matches = rightSide;
                break;
            default:
                final String variant = selector.replace("-", "");
                if (!TEXTURE_ID.matcher(variant).matches()) {
                    return true;
                }
                matches = variant.equals(textureId);
        }
        return parts.length >= 3 && "negate".equals(parts[2]) ? !matches : matches;
    }

    static int colourIndex(String name) {
        final String[] parts = name.split("_", 3);
        if (parts.length >= 2 && "color".equals(parts[0])) {
            try {
                return Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    /** The RGB options tint named bones and their children. */
    private static final class BoneAppearance implements GeoModel.BoneHook {
        private final Item item;
        private final GeoModel.Poses poses = new GeoModel.Poses();
        private final boolean pushed;
        /** The bone being drawn that the cape has moved, with everything under it. */
        private GeoModel.Bone moved;
        private final boolean slim;
        private final GeoAnimation animation;
        private final Molang.Scope scope;
        private final Deque<Integer> tints = new ArrayDeque<>();
        private final Deque<Integer> glows = new ArrayDeque<>();
        private final double time;
        private final float lightX;
        private final float lightY;
        private final int customColour;
        private int tint = 0xffffff;
        private int glow;

        BoneAppearance(Item item, boolean slim, GeoAnimation animation, Molang.Scope scope, int light, int customColour) {
            this.item = item;
            this.pushed = CapeShape.isActive() && item.pet() == PetPlacement.NONE
                    && !List.of("CLOAK", "PETS", "AURA", "AURAS", "UNDERGLOW").contains(item.category());
            this.slim = slim;
            this.animation = animation;
            this.scope = scope;
            this.time = scope.get("query.anim_time");
            this.lightX = light & 0xffff;
            this.lightY = light >>> 16;
            this.customColour = customColour;
            if (item.skin() != null && item.colours().isEmpty() && customColour >= 0) {
                setTint(customColour);
            }
        }

        @Override
        public boolean skip(GeoModel.Bone bone) {
            return !visibleLayer(bone.name.toLowerCase(Locale.ROOT), item.textureId(), slim, item.rightSide());
        }

        @Override
        public void beforeBone(GeoModel.Bone bone) {
            tints.push(tint);
            glows.push(glow);
            // Its geometry is measured from the shoulders.
            if (pushed && moved == null && CapePush.bone(bone, this, "HEAD".equals(item.attachment()),
                    "WING".equals(item.category()), 24)) {
                moved = bone;
            }
            final String name = bone.name.toLowerCase(Locale.ROOT);
            if ("glow".equals(name) || name.startsWith("glow_")) {
                final String[] parts = name.split("_", 3);
                final int strength = parts.length > 1 && STRENGTH.matcher(parts[1]).matches()
                        ? Math.min(100, Integer.parseInt(parts[1])) : 100;
                setGlow(strength);
            }
            final int index = colourIndex(name);
            if (index >= 0 && index < item.colours().size()) {
                setTint(index == 0 && customColour >= 0 ? customColour : item.colours().get(index));
            }
        }

        @Override
        public void afterBone(GeoModel.Bone bone) {
            if (moved == bone) {
                moved = null;
            }
            setTint(tints.pop());
            setGlow(glows.pop());
        }

        private void setTint(int rgb) {
            if (tint != rgb) {
                tint = rgb;
                GlStateManager.color((rgb >> 16 & 255) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F, 1);
            }
        }

        private void setGlow(int strength) {
            if (glow != strength) {
                glow = strength;
                final float fraction = strength / 100F;
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit,
                        lightX + (240 - lightX) * fraction, lightY + (240 - lightY) * fraction);
            }
        }

        @Override
        public GeoAnimation.Pose pose(GeoModel.Bone bone) {
            if (animation == null) {
                return null;
            }
            return poses.get(bone, b -> {
                final GeoAnimation.Pose pose = new GeoAnimation.Pose();
                return animation.poseRepeating(b.name, time, scope, pose) ? pose : null;
            });
        }
    }
}
