package com.randomperks.mixin;

import com.randomperks.game.LineBuilding;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockItem.class)
public abstract class BuildAnchorMixin {
    @Inject(method = "place", at = @At("RETURN"))
    private void randomperks$anchor(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> cir) {
        if (cir.getReturnValue().consumesAction() && context.getPlayer() instanceof ServerPlayer player) {
            com.randomperks.game.ResourceLimits.placed(player.level(), context.getClickedPos(), ((BlockItem)(Object)this).getBlock());
            LineBuilding.placed(player, context.getClickedPos(), ((BlockItem)(Object)this).getBlock());
        }
    }
}
