package com.vclient.mod.mixin;

import com.vclient.mod.Essentials;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Safe Drop: important items need the drop key pressed twice. */
@Mixin(ClientPlayerEntity.class)
public abstract class SafeDropMixin {
    @Inject(method = "dropSelectedItem(Z)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void vclient$confirmDrop(boolean entireStack, CallbackInfoReturnable<Boolean> info) {
        boolean[] allow = {true};
        com.vclient.mod.Safe.run("Safe Drop", () -> allow[0] = Essentials.allowDrop(MinecraftClient.getInstance()));
        if (!allow[0]) info.setReturnValue(false);
    }
}
