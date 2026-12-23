package com.randomperks.mixin;

import com.randomperks.game.PortalService;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
public abstract class PortalItemMixin {
    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void randomperks$pearlCrossbow(Level level, Player player, InteractionHand hand,
                                           CallbackInfoReturnable<InteractionResult> cir) {
        if (PortalService.marked((ItemStack)(Object)this)) cir.setReturnValue(InteractionResult.FAIL);
    }
}
