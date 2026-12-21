package com.randomperks.mixin;

import com.randomperks.game.PerkWorldEventService;
import com.randomperks.perk.content.HarvestPerks;
import com.randomperks.recap.RecapService;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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

/** 进食开始时处理「狼吞虎咽」，结算时处理食物加成。 */
@Mixin(Consumable.class)
public class ConsumableBoostMixin {

    // 此处已通过 canConsume（含「大胃袋」）。正时长物品由 finishUsingItem 负责
    // 返还容器和应用冷却，零时长物品则继续由原版 ItemStack.use 结算，避免重复。
    @Inject(method = "startConsuming", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/component/Consumable;consumeTicks()I"), cancellable = true)
    private void randomperks$wolfDown(LivingEntity user, ItemStack stack, InteractionHand hand,
                                      CallbackInfoReturnable<InteractionResult> cir) {
        if (!(user instanceof Player player)) return;
        var perk = HarvestPerks.WolfDown.INSTANCE;
        if (!perk.canSkip(player, stack) || stack.getUseDuration(user) <= 0) return;

        ItemStack result = stack.finishUsingItem(user.level(), user);
        if (player instanceof ServerPlayer serverPlayer) {
            RecapService.INSTANCE.recordTrigger(serverPlayer, perk.getId());
        }
        cir.setReturnValue(InteractionResult.CONSUME.heldItemTransformedTo(result));
    }

    // 在扣掉最后一件物品、丢失 FOOD 组件之前读取食物属性。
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
