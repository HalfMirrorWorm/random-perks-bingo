package com.randomperks.game

import net.minecraft.SharedConstants
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.data.registries.VanillaRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.Bootstrap
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.BeforeAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteTransferTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun loadItemComponents() {
            SharedConstants.tryDetectVersion()
            val out = System.out
            val err = System.err
            try {
                Bootstrap.bootStrap()
            } finally {
                System.setOut(out)
                System.setErr(err)
            }
            val lookup = VanillaRegistries.createWorldLookup()
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach { it.apply() }
        }
    }

    private fun fullInventory(bigBackpack: Boolean = false): Inventory {
        val inventory = TransferInventory(bigBackpack)
        repeat(Inventory.INVENTORY_SIZE) { inventory.setItem(it, ItemStack(Items.STONE, 64)) }
        return inventory
    }

    @Test
    fun `empty offhand does not absorb the overflow after a partial merge`() {
        val inventory = fullInventory()
        inventory.setItem(0, ItemStack(Items.DIAMOND, 60))
        val stack = ItemStack(Items.DIAMOND, 64)
        assertTrue(RemoteTransferDelivery.insert(inventory, stack))
        assertEquals(64, inventory.getItem(0).count)
        assertTrue(inventory.getItem(Inventory.SLOT_OFFHAND).isEmpty)
        assertEquals(60, stack.count)
        // 落地后再次尝试拾取，满包不能消耗任何物品。
        assertFalse(RemoteTransferDelivery.insert(inventory, stack))
        assertEquals(60, stack.count)
        inventory.setItem(1, ItemStack.EMPTY)
        assertTrue(RemoteTransferDelivery.insert(inventory, stack))
        assertEquals(60, inventory.getItem(1).count)
        assertTrue(stack.isEmpty)
    }

    @Test
    fun `matching offhand and main slots accept only their remaining capacity`() {
        val inventory = fullInventory()
        inventory.setItem(Inventory.SLOT_OFFHAND, ItemStack(Items.DIAMOND, 61))
        inventory.setItem(12, ItemStack(Items.DIAMOND, 58))
        val stack = ItemStack(Items.DIAMOND, 10)
        assertTrue(RemoteTransferDelivery.insert(inventory, stack))
        assertEquals(64, inventory.getItem(Inventory.SLOT_OFFHAND).count)
        assertEquals(64, inventory.getItem(12).count)
        assertEquals(1, stack.count)
    }

    @Test
    fun `different components do not merge and the last empty slot is used only once`() {
        val inventory = fullInventory()
        inventory.setItem(Inventory.SLOT_OFFHAND, ItemStack(Items.DIAMOND, 1))
        inventory.setItem(35, ItemStack.EMPTY)
        val named = ItemStack(Items.DIAMOND, 12)
        named.set(DataComponents.CUSTOM_NAME, Component.literal("gift"))
        assertTrue(RemoteTransferDelivery.insert(inventory, named))
        assertTrue(named.isEmpty)
        assertEquals(1, inventory.getItem(Inventory.SLOT_OFFHAND).count)
        assertEquals("gift", inventory.getItem(35).hoverName.string)
        assertEquals(12, inventory.getItem(35).count)
        val tool = ItemStack(Items.IRON_PICKAXE)
        tool.damageValue = 7
        assertFalse(RemoteTransferDelivery.insert(inventory, tool))
        assertEquals(1, tool.count)
        assertEquals(7, tool.damageValue)
    }

    @Test
    fun `oversized stack splits at the recipient limit across empty slots`() {
        val inventory = fullInventory()
        inventory.setItem(3, ItemStack.EMPTY)
        inventory.setItem(4, ItemStack.EMPTY)
        val stack = ItemStack(Items.DIAMOND, 150)
        assertTrue(RemoteTransferDelivery.insert(inventory, stack))
        assertEquals(64, inventory.getItem(3).count)
        assertEquals(64, inventory.getItem(4).count)
        assertEquals(22, stack.count)
    }

    @Test
    fun `big backpack uses the expanded limit for existing stacks`() {
        val inventory = fullInventory(bigBackpack = true)
        inventory.setItem(0, ItemStack(Items.DIAMOND, 200))
        val stack = ItemStack(Items.DIAMOND, 64)
        assertTrue(RemoteTransferDelivery.insert(inventory, stack))
        assertEquals(256, inventory.getItem(0).count)
        assertEquals(8, stack.count)
    }

    @Test
    fun `four transfers account for every item across sender receiver and overflow`() {
        val sender = TransferInventory(false)
        val target = fullInventory()
        target.setItem(0, ItemStack(Items.DIAMOND, 60))
        target.setItem(1, ItemStack.EMPTY)
        val counts = listOf(2, 32, 64, 17)
        counts.forEachIndexed { slot, count -> sender.setItem(slot, ItemStack(Items.DIAMOND, count)) }

        val dropped = counts.indices.sumOf { slot ->
            val stack = sender.removeItemNoUpdate(slot)
            RemoteTransferDelivery.insert(target, stack)
            stack.count
        }
        assertTrue(sender.isEmpty)
        assertEquals(47, dropped)
        assertEquals(60 + counts.sum(), target.getItem(0).count + target.getItem(1).count + dropped)
    }
}
