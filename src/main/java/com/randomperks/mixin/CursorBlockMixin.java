package com.randomperks.mixin;

import com.randomperks.game.cursor.CursorSections;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
public abstract class CursorBlockMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void randomperks$invalidate(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
        if (cir.getReturnValue() != null) {
            var level = ((LevelChunk)(Object)this).getLevel();
            com.randomperks.game.ResourceLimits.changed(level, pos, cir.getReturnValue().getBlock(), state.getBlock());
            CursorSections.changed(level, pos);
        }
    }
}
