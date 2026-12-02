package com.vclient.mod.mixin;

import com.vclient.mod.Essentials;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Free Look: while the key is held, mouse movement turns the camera instead of the player. */
@Mixin(Entity.class)
public abstract class FreeLookEntityMixin {
    @Inject(method = "changeLookDirection(DD)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void vclient$freeLook(double deltaX, double deltaY, CallbackInfo info) {
        if (Essentials.freeLookActive() && (Object) this == MinecraftClient.getInstance().player) {
            Essentials.rotateLook(deltaX, deltaY);
            info.cancel();
        }
    }
}
