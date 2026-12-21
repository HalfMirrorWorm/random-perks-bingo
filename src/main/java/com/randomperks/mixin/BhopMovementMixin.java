package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.randomperks.game.BhopRules;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(LivingEntity.class)
public abstract class BhopMovementMixin {
    // 由 Bhop 统一处理水平加速，防止每次疾跑起跳再额外叠加原版 0.2 的前冲。
    @ModifyExpressionValue(method = "jumpFromGround", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;isSprinting()Z"))
    private boolean randomperks$vanillaJumpBoost(boolean sprinting) {
        return sprinting && !BhopRules.active((LivingEntity) (Object) this);
    }

    // 跳上较高的台阶提前落地时，按住跳跃也能立即接下一跳。
    @ModifyConstant(method = "aiStep", constant = @Constant(intValue = 10), expect = 1, allow = 1)
    private int randomperks$jumpDelay(int ticks) {
        return BhopRules.active((LivingEntity) (Object) this) ? 0 : ticks;
    }

    @WrapOperation(method = "travelInAir", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;handleRelativeFrictionAndCalculateMovement(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 randomperks$accelerate(LivingEntity self, Vec3 input, float friction, Operation<Vec3> original,
                                        @Share("bhopCarry") LocalRef<Vec3> carry) {
        if (!BhopRules.active(self)) return original.call(self, input, friction);
        self.setDeltaMovement(BhopRules.move(self.getDeltaMovement(), input, self.getYRot(), self.getSpeed(),
                self.onGround(), friction));
        // 原版继续执行碰撞、台阶和方块交互。只保留碰撞结算后的速度，避免撞墙后弹回。
        Vec3 moved = original.call(self, Vec3.ZERO, friction);
        carry.set(moved);
        return moved;
    }

    @WrapOperation(method = "travelInAir", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(DDD)V"))
    private void randomperks$preserveMomentum(LivingEntity self, double x, double y, double z,
                                              Operation<Void> original, @Share("bhopCarry") LocalRef<Vec3> carry) {
        Vec3 moved = carry.get();
        if (moved == null) original.call(self, x, y, z);
        else original.call(self, moved.x, y, moved.z);
    }
}
