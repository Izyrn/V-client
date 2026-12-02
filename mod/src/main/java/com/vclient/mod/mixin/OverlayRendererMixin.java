package com.vclient.mod.mixin;

import com.vclient.mod.Module;
import com.vclient.mod.VConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.hud.InGameOverlayRenderer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.texture.Sprite;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Low Fire lowers the fire overlay; Clear Water hides the blue underwater overlay. */
@Mixin(InGameOverlayRenderer.class)
public abstract class OverlayRendererMixin {
    private static final String FIRE = "renderFireOverlay(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;Lnet/minecraft/client/texture/Sprite;)V";
    private static boolean vclient$pushed;

    @Inject(method = FIRE, at = @At("HEAD"), require = 0)
    private static void vclient$fireStart(MatrixStack matrices, VertexConsumerProvider provider, Sprite sprite,
                                          CallbackInfo info) {
        vclient$pushed = false;
        if (!VConfig.enabled(Module.LOW_FIRE)) return;
        matrices.push();
        vclient$pushed = true;
        matrices.translate(0.0, -VConfig.get(Module.LOW_FIRE, "drop") / 100.0 * 0.5, 0.0);
    }

    @Inject(method = FIRE, at = @At("RETURN"), require = 0)
    private static void vclient$fireEnd(MatrixStack matrices, VertexConsumerProvider provider, Sprite sprite,
                                        CallbackInfo info) {
        if (vclient$pushed) matrices.pop();
        vclient$pushed = false;
    }

    @Inject(method = "renderUnderwaterOverlay(Lnet/minecraft/client/MinecraftClient;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void vclient$noWaterOverlay(MinecraftClient client, MatrixStack matrices,
                                               VertexConsumerProvider provider, CallbackInfo info) {
        if (VConfig.enabled(Module.CLEAR_WATER) && VConfig.bool(Module.CLEAR_WATER, "overlay")) info.cancel();
    }
}
