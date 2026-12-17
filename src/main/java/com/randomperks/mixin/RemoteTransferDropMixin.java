package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.randomperks.game.RemoteTransferDelivery;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 防止传输余量落地后，被背包已满的创造模式玩家自动拾取并清零。 */
@Mixin(ItemEntity.class)
public abstract class RemoteTransferDropMixin {
    @WrapOperation(method = "playerTouch", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean randomperks$pickUpTransfer(Inventory inventory, ItemStack stack, Operation<Boolean> original) {
        ItemEntity self = (ItemEntity) (Object) this;
        if (inventory.player.hasInfiniteMaterials() && self.entityTags().contains(RemoteTransferDelivery.DROP_TAG)) {
            return RemoteTransferDelivery.INSTANCE.insert(inventory, stack);
        }
        return original.call(inventory, stack);
    }

    // 标记在掉落实体上。与普通掉落物分开合并，避免标记丢失或影响普通物品。
    @Inject(method = "tryToMerge", at = @At("HEAD"), cancellable = true)
    private void randomperks$keepTransferSeparate(ItemEntity other, CallbackInfo ci) {
        ItemEntity self = (ItemEntity) (Object) this;
        if (self.entityTags().contains(RemoteTransferDelivery.DROP_TAG)
                != other.entityTags().contains(RemoteTransferDelivery.DROP_TAG)) {
            ci.cancel();
        }
    }
}
