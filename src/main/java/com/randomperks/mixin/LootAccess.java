package com.randomperks.mixin;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.entries.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 只读战利品表，用掉落候选识别驯服物，不实际掷骰或触发生物死亡。 */
public final class LootAccess {
    @Mixin(LootTable.class)
    public interface Pools { @Accessor("pools") List<LootPool> randomperks$pools(); }
    @Mixin(LootItem.class)
    public interface Drop { @Accessor("item") Holder<Item> randomperks$item(); }
    @Mixin(CompositeEntryBase.class)
    public interface Children { @Accessor("children") List<LootPoolEntryContainer> randomperks$children(); }
    @Mixin(NestedLootTable.class)
    public interface Tables { @Accessor("value") HolderSet<LootTable> randomperks$tables(); }
}
