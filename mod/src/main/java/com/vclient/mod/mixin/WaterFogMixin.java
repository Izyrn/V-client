package com.vclient.mod.mixin;

import com.vclient.mod.Module;
import com.vclient.mod.VConfig;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.fog.FogData;
import net.minecraft.client.render.fog.WaterFogModifier;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Clear Water: pushes the underwater fog far away. */
@Mixin(WaterFogModifier.class)
public abstract class WaterFogMixin {
    @Inject(method = "applyStartEndModifier(Lnet/minecraft/client/render/fog/FogData;Lnet/minecraft/client/render/Camera;Lnet/minecraft/client/world/ClientWorld;FLnet/minecraft/client/render/RenderTickCounter;)V",
            at = @At("TAIL"), require = 0)
    private void vclient$clear(FogData data, Camera camera, ClientWorld world, float viewDistance,
                               RenderTickCounter counter, CallbackInfo info) {
        if (!VConfig.enabled(Module.CLEAR_WATER)) return;
        data.environmentalStart = -8.0f;
        data.environmentalEnd = Math.max(data.environmentalEnd, (float) VConfig.get(Module.CLEAR_WATER, "distance"));
    }
}
