package com.vclient.mod.mixin;

import com.vclient.mod.Essentials;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Free Look: the camera uses its own angles while the player keeps facing where they were. */
@Mixin(Camera.class)
public abstract class FreeLookCameraMixin {
    private static final String UPDATE = "update(Lnet/minecraft/world/World;Lnet/minecraft/entity/Entity;ZZF)V";

    @Redirect(method = UPDATE, at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;getYaw(F)F"), require = 0)
    private float vclient$yaw(Entity entity, float tickProgress) {
        if (Essentials.freeLookActive() && entity == MinecraftClient.getInstance().player) return Essentials.lookYaw();
        return entity.getYaw(tickProgress);
    }

    @Redirect(method = UPDATE, at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;getPitch(F)F"), require = 0)
    private float vclient$pitch(Entity entity, float tickProgress) {
        if (Essentials.freeLookActive() && entity == MinecraftClient.getInstance().player) return Essentials.lookPitch();
        return entity.getPitch(tickProgress);
    }
}
