package com.randomperks.mixin;

import com.randomperks.game.PerkWorldEventService;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 原版进食效果已结算，在扣掉最后一件物品、丢失 FOOD 组件之前读取食物属性。 */
@Mixin(Consumable.class)
public class ConsumableBoostMixin {

    @Inject(method = "onConsume", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;consume(ILnet/minecraft/world/entity/LivingEntity;)V"))
    private void randomperks$afterEating(
            Level world,
            LivingEntity user,
            ItemStack stack,
            CallbackInfoReturnable<ItemStack> cir
    ) {
        if (!(user instanceof ServerPlayer player)) return;

        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food != null) {
            PerkWorldEventService.INSTANCE.dispatchFoodEaten(player, food);
        }
    }
}
