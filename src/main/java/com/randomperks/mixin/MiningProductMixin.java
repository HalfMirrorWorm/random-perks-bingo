package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.randomperks.game.MiningProducts;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

@Mixin(Block.class)
public abstract class MiningProductMixin {
    private static final String DROPS = "getDrops(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemInstance;)Ljava/util/List;";

    @ModifyVariable(method = DROPS, at = @At("HEAD"), argsOnly = true)
    private static ItemInstance randomperks$fineTouch(ItemInstance tool, @Local(argsOnly = true) Entity owner) {
        return owner instanceof ServerPlayer player && tool instanceof ItemStack stack
                ? MiningProducts.tool(player, stack) : tool;
    }

    @ModifyVariable(method = "dropResources(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/item/ItemStack;)V",
            at = @At("HEAD"), argsOnly = true)
    private static ItemStack randomperks$experienceTool(ItemStack tool, @Local(argsOnly = true) Entity owner) {
        return owner instanceof ServerPlayer player ? MiningProducts.tool(player, tool) : tool;
    }

    @ModifyReturnValue(method = DROPS, at = @At("RETURN"))
    private static List<ItemStack> randomperks$autoSmelt(List<ItemStack> drops, @Local(argsOnly = true) Entity owner,
                                                         @Local(argsOnly = true) ItemInstance tool) {
        return owner instanceof ServerPlayer player && tool instanceof ItemStack stack
                ? MiningProducts.smelt(player, stack, drops) : drops;
    }
}
