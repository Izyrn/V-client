package com.vclient.mod.mixin;

import com.vclient.mod.Essentials;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Mouse Tweaks: scrolling over a slot shift-clicks its stack to the other inventory. */
@Mixin(HandledScreen.class)
public abstract class MouseTweaksMixin {
    @Shadow
    protected Slot focusedSlot;
    @Shadow
    protected ScreenHandler handler;

    @Inject(method = "mouseScrolled(DDDD)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void vclient$scrollMove(double x, double y, double horizontal, double vertical,
                                    CallbackInfoReturnable<Boolean> info) {
        if ((Object) this instanceof CreativeInventoryScreen || vertical == 0) return;
        MinecraftClient client = MinecraftClient.getInstance();
        boolean[] used = {false};
        com.vclient.mod.Safe.run("Mouse Tweaks", () -> used[0] = Essentials.scrollMove(focusedSlot,
                slot -> Essentials.quickMove(client, slot, handler.syncId)));
        if (used[0]) info.setReturnValue(true);
    }
}
