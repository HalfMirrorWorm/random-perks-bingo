package com.randomperks.game;

import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** 只使用原版选槽和存取逻辑，无需加载玩家或世界。单元测试中没有 Fabric 注入，单独模拟大背包上限。 */
final class TransferInventory extends Inventory {
    private final boolean bigBackpack;

    TransferInventory(boolean bigBackpack) {
        super(null, new EntityEquipment());
        this.bigBackpack = bigBackpack;
    }

    @Override
    public int getMaxStackSize(ItemStack stack) {
        int limit = super.getMaxStackSize(stack);
        return bigBackpack && limit > 1 ? Math.min(limit * 4, 256) : limit;
    }
}
