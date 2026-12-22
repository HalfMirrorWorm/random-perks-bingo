package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.randomperks.game.EquivalentTools;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** 两端在同一处读取工具规则，保留原版后续计算及其他词条加成。 */
@Mixin(Player.class)
public abstract class EquivalentToolsMixin {
    @ModifyExpressionValue(method = "getDestroySpeed", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;getDestroySpeed(Lnet/minecraft/world/level/block/state/BlockState;)F"))
    private float randomperks$toolSpeed(float base, @Local(argsOnly = true) BlockState state) {
        Player self = (Player) (Object) this;
        if (!EquivalentTools.enabled(self)) return base;
        return EquivalentTools.speed(self.getInventory().getSelectedItem(), state, true, base);
    }

    @ModifyExpressionValue(method = "hasCorrectToolForDrops", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;isCorrectToolForDrops(Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private boolean randomperks$toolTier(boolean base, @Local(argsOnly = true) BlockState state) {
        Player self = (Player) (Object) this;
        if (base || !EquivalentTools.enabled(self)) return base;
        return EquivalentTools.correct(self.getInventory().getSelectedItem(), state, true, false);
    }
}
