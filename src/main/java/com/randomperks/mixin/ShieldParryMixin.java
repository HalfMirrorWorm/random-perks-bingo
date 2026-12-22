package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.randomperks.game.CombatSkills;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public abstract class ShieldParryMixin {
    @ModifyExpressionValue(method = "getItemBlockingWith", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/component/BlocksAttacks;blockDelayTicks()I"))
    private int randomperks$instant(int delay) {
        return CombatSkills.parrying((LivingEntity)(Object)this) ? 0 : delay;
    }

    @Inject(method = "applyItemBlocking", at = @At("HEAD"))
    private void randomperks$before(ServerLevel level, DamageSource source, float damage, CallbackInfoReturnable<Float> cir,
                                    @Share("raised") LocalBooleanRef raised) {
        raised.set(CombatSkills.parrying((LivingEntity)(Object)this));
    }

    @Inject(method = "applyItemBlocking", at = @At("RETURN"))
    private void randomperks$after(ServerLevel level, DamageSource source, float damage, CallbackInfoReturnable<Float> cir,
                                   @Share("raised") LocalBooleanRef raised) {
        if (raised.get() && cir.getReturnValueF() > 0 && (Object)this instanceof ServerPlayer player)
            CombatSkills.parry(player, source);
    }

    @ModifyVariable(method = "travel", at = @At("HEAD"), argsOnly = true)
    private Vec3 randomperks$movement(Vec3 input) {
        return CombatSkills.stunned((LivingEntity)(Object)this) ? Vec3.ZERO : input;
    }

    @Inject(method = "jumpFromGround", at = @At("HEAD"), cancellable = true)
    private void randomperks$noJump(CallbackInfo ci) {
        if (CombatSkills.stunned((LivingEntity)(Object)this)) ci.cancel();
    }
}
