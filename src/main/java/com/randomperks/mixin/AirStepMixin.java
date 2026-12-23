package com.randomperks.mixin;

import com.randomperks.game.TemporaryTerrain;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
public abstract class AirStepMixin {
    // 标记物不能绕过定时回收，作为永久屏障放下。
    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void randomperks$temporary(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> cir) {
        if (TemporaryTerrain.marked(context.getItemInHand())) cir.setReturnValue(InteractionResult.FAIL);
    }
}
