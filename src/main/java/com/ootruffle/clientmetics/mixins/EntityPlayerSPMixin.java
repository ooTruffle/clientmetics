package com.ootruffle.clientmetics.mixins;

import com.ootruffle.clientmetics.Clientmetics;
import java.util.Locale;
import net.minecraft.client.entity.EntityPlayerSP;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code /lunarwardrobe}, {@code /dawnwardrobe}, {@code /essentialwardrobe} and {@code /labywardrobe}, {@code /clientmetics cosmetics [player]} and {@code /clientmetics hideothers [on|off]} (each {@code /clientmetics} one also as {@code /cm}): handled on the client, never sent to the server. Works without OneConfig. */
@Mixin(EntityPlayerSP.class)
public abstract class EntityPlayerSPMixin {

    @Inject(method = "sendChatMessage", at = @At("HEAD"), cancellable = true)
    private void clientmetics$wardrobeCommand(String message, CallbackInfo ci) {
        String trimmed = message.trim();
        // "/cm ..." is short for "/clientmetics ...". Only the subcommands below are taken; anything
        // else (a server's own /cm, say) still goes to the server.
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("/cm ")) {
            trimmed = "/clientmetics" + trimmed.substring("/cm".length());
        }
        final String m = trimmed.toLowerCase(Locale.ROOT);
        if (m.equals("/lunarwardrobe") || m.equals("/clientmetics wardrobe")) {
            Clientmetics.openWardrobe();
            ci.cancel();
        } else if (m.equals("/dawnwardrobe") || m.equals("/clientmetics wardrobe dawn")) {
            Clientmetics.openDawnWardrobe();
            ci.cancel();
        } else if (m.equals("/essentialwardrobe") || m.equals("/clientmetics wardrobe essential")) {
            Clientmetics.openEssentialWardrobe();
            ci.cancel();
        } else if (m.equals("/labywardrobe") || m.equals("/clientmetics wardrobe labymod")) {
            Clientmetics.openLabyModWardrobe();
            ci.cancel();
        } else if (m.equals("/clientmetics essential") || m.equals("/essentialdebug")) {
            // Prints what Essential support actually has, so a log answers "why is this empty?".
            com.ootruffle.clientmetics.cosmetic.EssentialDiagnostics.report();
            ci.cancel();
        } else if (m.equals("/clientmetics cosmetics") || m.startsWith("/clientmetics cosmetics ")) {
            com.ootruffle.clientmetics.cosmetic.CosmeticList.run(trimmed.substring("/clientmetics cosmetics".length()));
            ci.cancel();
        } else if (m.equals("/clientmetics hideothers") || m.startsWith("/clientmetics hideothers ")) {
            final String arg = m.substring("/clientmetics hideothers".length()).trim();
            final com.ootruffle.clientmetics.Config config = com.ootruffle.clientmetics.Config.get();
            config.hideOthers = arg.equals("on") || (!arg.equals("off") && !config.hideOthers);
            com.ootruffle.clientmetics.Config.save();
            com.ootruffle.clientmetics.compat.OneConfigCompat.setHideOthers(config.hideOthers);
            ((EntityPlayerSP) (Object) this).addChatMessage(new net.minecraft.util.ChatComponentText(config.hideOthers
                    ? "\u00a7e[Clientmetics] \u00a77Other players' cosmetics from other clients hidden. Yours and Clientmetics cosmetics still show."
                    : "\u00a7e[Clientmetics] \u00a77Other players' cosmetics shown again."));
            ci.cancel();
        }
    }

}
