package com.randomperks.mixin;

import com.randomperks.game.MagnetService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DebugStickItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(DebugStickItem.class)
public abstract class DebugRodMixin {
    // 同时隔离原版左键选属性与右键改属性。普通调试棒，包括铁砧改名的，完全走原版。
    @Inject(method = "handleInteraction", at = @At("HEAD"), cancellable = true)
    private void randomperks$magnet(ServerPlayer player, BlockState state, LevelAccessor level, BlockPos pos,
                                    boolean update, ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (MagnetService.marked(stack)) cir.setReturnValue(false);
    }
}
