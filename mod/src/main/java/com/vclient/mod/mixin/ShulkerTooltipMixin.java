package com.vclient.mod.mixin;

import com.vclient.mod.Essentials;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Shulker Tooltip: adds a list of what is inside to the item tooltip. */
@Mixin(ItemStack.class)
public abstract class ShulkerTooltipMixin {
    @Inject(method = "getTooltip(Lnet/minecraft/item/Item$TooltipContext;Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/item/tooltip/TooltipType;)Ljava/util/List;",
            at = @At("RETURN"), require = 0)
    private void vclient$contents(net.minecraft.item.Item.TooltipContext context,
                                  net.minecraft.entity.player.PlayerEntity player,
                                  net.minecraft.item.tooltip.TooltipType type, CallbackInfoReturnable<List<Text>> info) {
        com.vclient.mod.Safe.run("Shulker Tooltip",
                () -> Essentials.addShulkerLines((ItemStack) (Object) this, info.getReturnValue()));
    }
}
