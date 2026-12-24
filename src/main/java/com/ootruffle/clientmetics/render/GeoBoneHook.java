package com.ootruffle.clientmetics.render;

import com.ootruffle.clientmetics.model.GeoAnimation;
import com.ootruffle.clientmetics.model.GeoCosmetic;
import com.ootruffle.clientmetics.model.GeoModel;
import com.ootruffle.clientmetics.model.Molang;
import com.ootruffle.clientmetics.render.CosmeticRenderer.Part;
import java.util.Locale;
import java.util.Set;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;

/**
 * Draws a GeckoLib cosmetic's bones on a player for {@link CosmeticRenderer}: carries bones along with
 * the limbs they're named for (or anchored to), poses them from the animation, hides the ones the
 * wearer turned off, and moves the ones in the cape's way ({@link CapeShape}, {@link CapePush}).
 * One per drawing: it remembers each bone's pose for that drawing only.
 */
final class GeoBoneHook implements GeoModel.BoneHook {

    private final ModelPlayer model;
    private final GeoCosmetic geo;
    /** The part a whole model follows (Lunar's HEAD / SHOULDER), or null when its bones say. */
    private final Part rootPart;
    /** In first person, the one arm being drawn; null for the whole player. */
    private final Part only;
    private final float[] adjustment;
    private final Set<String> hiddenBones;
    private final GeoAnimation animation;
    private final double animTime;
    private final Molang.Scope scope;
    /** Whether the cape moves this cosmetic. */
    private final boolean pushed;
    private final boolean wings;

    GeoBoneHook(ModelPlayer model, GeoCosmetic geo, Part rootPart, Part only, float[] adjustment,
                Set<String> hiddenBones, GeoAnimation animation, double animTime, Molang.Scope scope,
                boolean pushed, boolean wings) {
        this.model = model;
        this.geo = geo;
        this.rootPart = rootPart;
        this.only = only;
        this.adjustment = adjustment;
        this.hiddenBones = hiddenBones;
        this.animation = animation;
        this.animTime = animTime;
        this.scope = scope;
        this.pushed = pushed;
        this.wings = wings;
    }

    private final GeoModel.Poses poses = new GeoModel.Poses();
    /** The bone being drawn that the cape has moved, with everything under it. */
    private GeoModel.Bone moved;

    @Override
    public void beforeBone(GeoModel.Bone bone) {
        attach(bone);
        if (!pushed || moved != null) {
            return;
        }
        if (bone.hangingHood != null) {
            moved = bone;
            return;
        }
        final Part own = rootPart != null ? bone.isRoot() ? rootPart : null
                : geo.anchored ? anchorFor(bone.name) : partFor(bone.name);
        final Part part = own != null ? own : partAbove(bone);
        if ((part == Part.HEAD || part == Part.BODY) && CapePush.bone(bone, this, part == Part.HEAD, wings, 0)) {
            moved = bone;
        }
    }

    @Override
    public void afterBone(GeoModel.Bone bone) {
        if (moved == bone) {
            moved = null;
        }
    }

    private void attach(GeoModel.Bone bone) {
        if (bone.hangingHood != null && pushed) {
            final Part hangsFrom = partAbove(bone);
            if (hangsFrom != null) {
                CapeShape.pushHood(bone.hangingHood, part(model, hangsFrom), adjustment);
            }
        }
        if (geo.anchored) {
            final Part anchor = anchorFor(bone.name);
            if (anchor != null) {
                followPart(part(model, anchor), anchor);
            }
            return;
        }
        if (rootPart != null) {
            if (bone.isRoot()) {
                followPart(part(model, rootPart), rootPart);
            }
            return;
        }
        final Part part = partFor(bone.name);
        if (part != null) {
            followPart(part(model, part), part);
        }
    }

    /** The player part this bone is carried along by, or null. */
    private Part partAbove(GeoModel.Bone bone) {
        if (rootPart != null) {
            return bone.isRoot() ? null : rootPart;
        }
        for (GeoModel.Bone b = bone.parent; b != null; b = b.parent) {
            final Part part = geo.anchored ? anchorFor(b.name) : partFor(b.name);
            if (part != null) {
                return part;
            }
        }
        return null;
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
            CosmeticRenderer.firstPersonBones++;
            return true;
        }
        return false;
    }

    @Override
    public GeoAnimation.Pose pose(GeoModel.Bone bone) {
        if (animation == null) {
            return null;
        }
        return poses.get(bone, b -> {
            final GeoAnimation.Pose pose = new GeoAnimation.Pose();
            return animation.pose(b.name, animTime, scope, pose) ? pose : null;
        });
    }

    // ---- the player's limbs ----

    /** Dawn's attachment bones: {@code anchor_head}, {@code anchor_body}, {@code anchor_leftarm}... */
    static Part anchorFor(String boneName) {
        return ANCHORS.computeIfAbsent(boneName, name -> {
            final String n = name.toLowerCase(Locale.ROOT);
            return java.util.Optional.ofNullable(n.startsWith("anchor_") ? partFor(n.substring(7)) : null);
        }).orElse(null);
    }

    /** {@link #partFor} and {@link #anchorFor} by bone name: asked for every bone, every frame. */
    private static final java.util.Map<String, java.util.Optional<Part>> PARTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, java.util.Optional<Part>> ANCHORS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Applies a vanilla limb's rotation about its pivot, converted from the player model's space
     * (Y and X flipped) into GeckoLib's: X and Y rotations change sign, Z doesn't. Units are pixels.
     */
    private static void followPart(ModelRenderer limb, Part part) {
        final float px = -limb.rotationPointX;
        final float py = CosmeticRenderer.MODEL_ORIGIN * 16 - limb.rotationPointY;
        final float pz = limb.rotationPointZ;
        // The cosmetic's bones sit where the limb's pivot is when standing. Sneaking (and some
        // animation mods) move the pivot itself, e.g. the legs back and up and the head down,
        // so carry the bones along: rotate about the pivot where it is now, starting from where
        // it was.
        final float[] rest = restPivot(limb, part);
        GlStateManager.translate(px, py, pz);
        if (limb.rotateAngleZ != 0) {
            GlStateManager.rotate((float) Math.toDegrees(limb.rotateAngleZ), 0, 0, 1);
        }
        if (limb.rotateAngleY != 0) {
            GlStateManager.rotate((float) -Math.toDegrees(limb.rotateAngleY), 0, 1, 0);
        }
        if (limb.rotateAngleX != 0) {
            GlStateManager.rotate((float) -Math.toDegrees(limb.rotateAngleX), 1, 0, 0);
        }
        GlStateManager.translate(-rest[0], -rest[1], -rest[2]);
    }

    /**
     * Where {@code limb}'s pivot is in the standing pose, in GeckoLib space. The arms never move
     * their pivot (and slim arms sit half a pixel lower), so they keep their own.
     */
    private static float[] restPivot(ModelRenderer limb, Part part) {
        final float x;
        final float y;
        final float z;
        switch (part) {
            case HEAD:
            case BODY:
                x = 0;
                y = 0;
                z = 0;
                break;
            case RIGHT_LEG:
                x = -1.9F;
                y = 12;
                z = 0.1F;
                break;
            case LEFT_LEG:
                x = 1.9F;
                y = 12;
                z = 0.1F;
                break;
            default:
                x = limb.rotationPointX;
                y = limb.rotationPointY;
                z = limb.rotationPointZ;
                break;
        }
        return new float[]{-x, CosmeticRenderer.MODEL_ORIGIN * 16 - y, z};
    }

    private static ModelRenderer part(ModelPlayer model, Part part) {
        switch (part) {
            case HEAD:
                return model.bipedHead;
            case BODY:
                return model.bipedBody;
            case RIGHT_ARM:
                return model.bipedRightArm;
            case LEFT_ARM:
                return model.bipedLeftArm;
            case RIGHT_LEG:
                return model.bipedRightLeg;
            default:
                return model.bipedLeftLeg;
        }
    }

    /** {@code bipedHead}, {@code armorHead}, {@code Head}, {@code right_arm}, {@code RightArm}... */
    static Part partFor(String boneName) {
        return PARTS.computeIfAbsent(boneName, name -> java.util.Optional.ofNullable(findPart(name))).orElse(null);
    }

    private static Part findPart(String boneName) {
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
}
