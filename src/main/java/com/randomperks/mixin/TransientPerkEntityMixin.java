package com.randomperks.mixin;

import com.randomperks.game.FlyingAxeService;
import com.randomperks.game.NecromancerService;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class TransientPerkEntityMixin {
    @Inject(method = "shouldBeSaved", at = @At("HEAD"), cancellable = true)
    private void randomperks$transientModel(CallbackInfoReturnable<Boolean> cir) {
        Entity entity = (Entity) (Object) this;
        if (entity.entityTags().contains(FlyingAxeService.TAG) || NecromancerService.isFollower(entity)
                || entity.entityTags().contains(com.randomperks.game.CombatSkills.TAG))
            cir.setReturnValue(false);
    }
}
