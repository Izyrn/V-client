package com.vclient.mod.mixin;

import com.vclient.mod.Module;
import com.vclient.mod.VConfig;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No Pumpkin Blur: skips the pumpkin overlay only (powder snow and other overlays are untouched). */
@Mixin(InGameHud.class)
public abstract class NoPumpkinMixin {
    @Inject(method = "renderOverlay(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/util/Identifier;F)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void vclient$noPumpkin(DrawContext context, Identifier texture, float opacity, CallbackInfo info) {
        if (VConfig.enabled(Module.NO_PUMPKIN) && texture != null && texture.getPath().contains("pumpkinblur")) info.cancel();
    }
}
