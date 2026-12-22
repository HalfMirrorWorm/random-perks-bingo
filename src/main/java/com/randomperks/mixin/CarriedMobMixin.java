package com.randomperks.mixin;

import com.randomperks.game.CarryService;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Mob.class)
public abstract class CarriedMobMixin {
    // 只在抱起期间暂停自主移动，不改写生物 NBT 中原有的 NoAI 标志。
    @Inject(method = "isEffectiveAi()Z", at = @At("HEAD"), cancellable = true)
    private void randomperks$held(CallbackInfoReturnable<Boolean> cir) {
        Mob self = (Mob) (Object) this;
        if (CarryService.isCarried(self) || com.randomperks.game.CombatSkills.stunned(self)
                || com.randomperks.game.BeastService.controlled(self) || com.randomperks.game.MagnetService.held(self))
            cir.setReturnValue(false);
    }
}
