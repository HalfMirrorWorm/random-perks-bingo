package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.randomperks.game.OreCacheService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.OptionalInt;

/** 原版创建菜单时才展开战利品表。仅在这一次开箱调用前后核对，不拦截破坏、漏斗或搬箱。 */
@Mixin(ChestBlock.class)
public class OreCacheMixin {
    @WrapOperation(method = "useWithoutItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Player;openMenu(Lnet/minecraft/world/MenuProvider;)Ljava/util/OptionalInt;"))
    private OptionalInt randomperks$openLootChest(Player player, MenuProvider provider, Operation<OptionalInt> original,
                                                  @Local(argsOnly = true) BlockState state,
                                                  @Local(argsOnly = true) BlockPos pos) {
        if (!(player instanceof ServerPlayer serverPlayer)) return original.call(player, provider);
        var chest = OreCacheService.INSTANCE.pending(serverPlayer, state, pos);
        var opened = original.call(player, provider);
        if (chest != null && opened.isPresent()) {
            OreCacheService.INSTANCE.reward(serverPlayer, chest, opened.getAsInt());
        }
        return opened;
    }
}
