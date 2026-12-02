package com.vclient.mod.mixin;

import com.vclient.mod.Essentials;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.client.render.entity.state.EntityRenderState;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** HP Indicator: appends health to name tags. */
@Mixin(EntityRenderer.class)
public abstract class NameTagHealthMixin {
    @Inject(method = "updateRenderState(Lnet/minecraft/entity/Entity;Lnet/minecraft/client/render/entity/state/EntityRenderState;F)V",
            at = @At("RETURN"), require = 0)
    private void vclient$health(Entity entity, EntityRenderState state, float tickProgress, CallbackInfo info) {
        if (state.displayName == null) return;
        com.vclient.mod.Safe.run("HP Indicator", () -> state.displayName = Essentials.withHealth(state.displayName, entity));
    }
}
