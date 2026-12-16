package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.randomperks.game.PerkBoostQuery;
import com.randomperks.game.PerkWorldEventService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.block.CakeBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** 普通蛋糕和蜡烛蛋糕成功吃下一片时，沿用原版传入的营养值和饱和度系数。 */
@Mixin(CakeBlock.class)
public class CakeBoostMixin {
    @WrapOperation(method = "eat", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/food/FoodData;eat(IF)V"))
    private static void randomperks$eatSlice(FoodData data, int nutrition, float modifier,
                                             Operation<Void> original, @Local(argsOnly = true) Player player) {
        original.call(data, nutrition, modifier);
        if (player instanceof ServerPlayer serverPlayer) {
            var slice = PerkBoostQuery.INSTANCE.cakeSlice(nutrition, modifier);
            PerkWorldEventService.INSTANCE.dispatchFoodEaten(serverPlayer, slice);
        }
    }
}
