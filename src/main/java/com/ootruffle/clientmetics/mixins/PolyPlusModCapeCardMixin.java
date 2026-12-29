package com.ootruffle.clientmetics.mixins;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.ootruffle.clientmetics.compat.polyplus.ClientCapeCards;
import org.polyfrost.polyplus.client.cosmetics.capes.CapeProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * PolyPlus 2.8 marks the cape card whose provider won. When that's Clientmetics, the winner is the
 * client whose cape shows (see {@link ClientCapeCards}), so its card is the one marked. The class
 * name is generated; if it changes, only the mark is lost.
 */
@Mixin(targets = "org.polyfrost.polyplus.client.gui.wardrobe.WardrobeGridKt$WardrobeGrid_h_vLjUQ$lambda$2$0$0$$inlined$items$default$5", remap = false)
public abstract class PolyPlusModCapeCardMixin {

    @ModifyExpressionValue(method = "invoke*", at = @At(value = "INVOKE", remap = false,
            target = "Lorg/polyfrost/polyplus/client/gui/wardrobe/WardrobeCapesKt;rememberLocalCapeWinner(Landroidx/compose/runtime/Composer;I)Lorg/polyfrost/polyplus/client/cosmetics/capes/CapeProvider;"),
            remap = false)
    private CapeProvider clientmetics$shownClient(CapeProvider winner) {
        return ClientCapeCards.winner(winner);
    }
}
