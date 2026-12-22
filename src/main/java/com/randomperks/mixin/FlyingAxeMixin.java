package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.randomperks.game.FlyingAxeService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemStack.class)
public abstract class FlyingAxeMixin {
    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void randomperks$charge(Level level, Player player, InteractionHand hand,
                                    CallbackInfoReturnable<InteractionResult> cir) {
        if (hand != InteractionHand.MAIN_HAND || player.isShiftKeyDown()
                || !FlyingAxeService.canUse(player, (ItemStack) (Object) this)) return;
        player.startUsingItem(hand);
        cir.setReturnValue(InteractionResult.CONSUME);
    }

    @ModifyReturnValue(method = "getUseDuration", at = @At("RETURN"))
    private int randomperks$duration(int original, LivingEntity user) {
        return user instanceof Player player && FlyingAxeService.canUse(player, (ItemStack) (Object) this)
                ? FlyingAxeService.DURATION : original;
    }

    @ModifyReturnValue(method = "getUseAnimation", at = @At("RETURN"))
    private ItemUseAnimation randomperks$throwPose(ItemUseAnimation original) {
        return original == ItemUseAnimation.NONE && ((ItemStack) (Object) this).is(ItemTags.AXES)
                ? ItemUseAnimation.TRIDENT : original;
    }

    @Inject(method = "releaseUsing", at = @At("HEAD"))
    private void randomperks$release(Level level, LivingEntity user, int remaining, CallbackInfo ci) {
        if (user instanceof ServerPlayer player && player.getUsedItemHand() == InteractionHand.MAIN_HAND) {
            FlyingAxeService.release(player, (ItemStack) (Object) this, remaining);
        }
    }
}
