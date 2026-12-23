package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.randomperks.game.MultitaskService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class MultitaskMixin {
    @Inject(method = "startUsingItem", at = @At("RETURN"))
    private void randomperks$startBoth(InteractionHand hand, CallbackInfo ci) {
        if (hand == InteractionHand.MAIN_HAND && (Object)this instanceof ServerPlayer p)
            MultitaskService.start(p);
    }

    @Inject(method = "updateUsingItem", at = @At("HEAD"), cancellable = true)
    private void randomperks$useBoth(ItemStack stack, CallbackInfo ci) {
        if (MultitaskService.pause((LivingEntity)(Object)this)) ci.cancel();
    }

    @Inject(method = "releaseUsingItem", at = @At("HEAD"))
    private void randomperks$releaseBoth(CallbackInfo ci) {
        if ((Object)this instanceof ServerPlayer p) MultitaskService.release(p);
    }

    @Inject(method = "stopUsingItem", at = @At("HEAD"))
    private void randomperks$stopBoth(CallbackInfo ci) {
        if ((Object)this instanceof ServerPlayer p) MultitaskService.stop(p);
    }

    @ModifyReturnValue(method = "getUsedItemHand", at = @At("RETURN"))
    private InteractionHand randomperks$hand(InteractionHand hand) {
        return MultitaskService.usingOffhand((LivingEntity)(Object)this) ? InteractionHand.OFF_HAND : hand;
    }

    @ModifyReturnValue(method = "getItemBlockingWith", at = @At("RETURN"))
    private ItemStack randomperks$shield(ItemStack vanilla) {
        return vanilla == null ? MultitaskService.shield((LivingEntity)(Object)this) : vanilla;
    }

    @ModifyExpressionValue(method = "applyItemBlocking", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;getUsedItemHand()Lnet/minecraft/world/InteractionHand;"))
    private InteractionHand randomperks$shieldWear(InteractionHand hand) {
        LivingEntity self = (LivingEntity)(Object)this;
        return self.getItemBlockingWith() == self.getOffhandItem() ? InteractionHand.OFF_HAND : hand;
    }
}
