package com.randomperks.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.randomperks.game.RiskPerks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(FoodData.class)
public abstract class RecoveryCostMixin {
    // 自然回血直接写 FoodData，绕过 Player.causeFoodExhaustion。
    @ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/food/FoodData;addExhaustion(F)V"), index = 0)
    private float randomperks$regen(float amount, @Local(argsOnly = true) ServerPlayer player) {
        return RiskPerks.exhaustion(player, amount);
    }
}
