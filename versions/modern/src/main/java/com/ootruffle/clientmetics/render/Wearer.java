package com.ootruffle.clientmetics.render;

import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/**
 * What the cosmetics layer needs to know about a player that their render state doesn't carry.
 * The layer is only handed the state, so this is copied from the player when the state is made
 * (see {@code AvatarRendererMixin}) and kept on it under {@link #KEY}.
 */
public final class Wearer {

    public static final RenderStateDataKey<Wearer> KEY = RenderStateDataKey.create(() -> "clientmetics:wearer");

    /** The player: their Molang variables are kept per player, and Mini Me cosmetics read their skin. */
    final AbstractClientPlayer player;
    final UUID uuid;
    /** This is you. */
    final boolean self;
    /** Armour worn, by 1.8.9's slot numbers, which the cosmetics' data uses: 0 boots ... 3 helmet. */
    final boolean[] armor;
    final boolean sprinting;
    final boolean onGround;
    /** Blocks per second since the last tick. */
    final double dx;
    final double dy;
    final double dz;
    final float distanceWalked;

    private Wearer(AbstractClientPlayer player) {
        this.player = player;
        this.uuid = player.getUUID();
        this.self = player == Minecraft.getInstance().player;
        this.armor = armor(player);
        this.sprinting = player.isSprinting();
        this.onGround = player.onGround();
        this.dx = (player.getX() - player.xo) * 20;
        this.dy = (player.getY() - player.yo) * 20;
        this.dz = (player.getZ() - player.zo) * 20;
        this.distanceWalked = player.moveDist;
    }

    public static Wearer of(AbstractClientPlayer player) {
        return new Wearer(player);
    }

    /** What {@code entity} has in each armour slot, by 1.8.9's slot numbers (0 boots ... 3 helmet). */
    static boolean[] armor(LivingEntity entity) {
        return new boolean[]{
                !entity.getItemBySlot(EquipmentSlot.FEET).isEmpty(),
                !entity.getItemBySlot(EquipmentSlot.LEGS).isEmpty(),
                !entity.getItemBySlot(EquipmentSlot.CHEST).isEmpty(),
                !entity.getItemBySlot(EquipmentSlot.HEAD).isEmpty(),
        };
    }

}
