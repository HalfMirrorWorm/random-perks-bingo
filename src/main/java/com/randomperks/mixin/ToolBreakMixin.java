package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.randomperks.game.MaterialRecovery;
import com.randomperks.game.RiskPerks;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.Consumer;

@Mixin(ItemStack.class)
public abstract class ToolBreakMixin {
    @Inject(method = "processDurabilityChange", at = @At("HEAD"), cancellable = true)
    private void randomperks$durability(int damage, ServerLevel level, ServerPlayer player,
            CallbackInfoReturnable<Integer> cir) {
        if (damage > 0 && player != null && RiskPerks.infinite(player)) cir.setReturnValue(0);
    }

    @WrapOperation(method = "applyDamage", at = @At(value = "INVOKE",
            target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V"))
    private void randomperks$break(Consumer<?> callback, Object broken, Operation<Void> original,
                                   @Local(argsOnly = true) ServerPlayer player) {
        original.call(callback, broken);
        if (player != null && broken instanceof ItemStack stack) MaterialRecovery.broken(player, stack);
    }
}
