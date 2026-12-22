package com.randomperks.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.randomperks.game.TrenchRules;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayerGameMode.class)
public abstract class TrenchMixin {
    @Shadow public ServerPlayer player;
    @Unique private BlockPos randomperks$start;
    @Unique private Direction randomperks$direction;

    @Inject(method = "handleBlockBreakAction", at = @At("HEAD"))
    private void randomperks$face(BlockPos pos, ServerboundPlayerActionPacket.Action action, Direction face,
                                  int height, int sequence, CallbackInfo ci) {
        if (action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
            randomperks$start = pos.immutable();
            randomperks$direction = face.getOpposite();
        } else if (action == ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK) {
            randomperks$start = null;
        }
    }

    @Inject(method = "destroyBlock", at = @At("HEAD"))
    private void randomperks$prepare(BlockPos pos, CallbackInfoReturnable<Boolean> cir,
                                     @Share("trench") LocalRef<Direction> direction) {
        if (!pos.equals(randomperks$start)) return;
        // 在额外两格再次进入原版破坏逻辑前消费起点，防止递归连挖。
        randomperks$start = null;
        if (TrenchRules.canStart(player, pos)) direction.set(randomperks$direction);
    }

    @Inject(method = "destroyBlock", at = @At("RETURN"))
    private void randomperks$extend(BlockPos pos, CallbackInfoReturnable<Boolean> cir,
                                    @Share("trench") LocalRef<Direction> direction) {
        if (cir.getReturnValue() && direction.get() != null) TrenchRules.extend(player, pos, direction.get());
    }
}
