package com.randomperks.mixin;

import com.randomperks.game.RiskPerks;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class RiskPlayerMixin {
    @Inject(method = "getXpNeededForNextLevel", at = @At("HEAD"), cancellable = true)
    private void randomperks$flatXp(CallbackInfoReturnable<Integer> cir) {
        if (RiskPerks.levelism((Player)(Object)this)) cir.setReturnValue(RiskPerks.XP_COST);
    }

    @ModifyVariable(method = "causeFoodExhaustion", at = @At("HEAD"), argsOnly = true)
    private float randomperks$doubleCost(float amount) {
        return RiskPerks.exhaustion((Player)(Object)this, amount);
    }
}
