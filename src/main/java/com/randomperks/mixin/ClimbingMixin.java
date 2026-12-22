package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.randomperks.game.TerrainMovement;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
public abstract class ClimbingMixin {
    @Shadow protected boolean jumping;

    @ModifyReturnValue(method = "onClimbable", at = @At("RETURN"))
    private boolean randomperks$climb(boolean vanilla) {
        return vanilla || ((Object) this instanceof Player player && TerrainMovement.climb(player, jumping));
    }

    @ModifyReturnValue(method = "maxUpStep", at = @At("RETURN"))
    private float randomperks$vault(float vanilla) {
        return (Object) this instanceof Player player ? TerrainMovement.vault(player, vanilla) : vanilla;
    }
}
