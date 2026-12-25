package com.randomperks.game

import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.perk.content.DelverPerks
import com.randomperks.roll.PerkRollService
import com.randomperks.state.PlayerPerkState
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.UUID
import kotlin.test.*

class BalanceTest {
    @BeforeTest fun setup() = TestItemRegistry.load()

    @Test fun `automatic smelting never consumes opening materials`() {
        for (item in listOf(Items.RAW_IRON, Items.RAW_COPPER, Items.RAW_GOLD))
            assertTrue(MiningProducts.raw(item))
        for (item in listOf(Items.OAK_LOG, Items.STRIPPED_BIRCH_LOG, Items.COBBLESTONE, Items.SAND,
            Items.IRON_ORE, Items.IRON_PICKAXE, Items.CLAY_BALL, Items.POTATO, Items.KELP))
            assertFalse(MiningProducts.raw(item))
    }

    @Test fun `seed order stack size and empty cells do not reroll a pair`() {
        val a = ItemStack(Items.WHEAT_SEEDS)
        val b = ItemStack(Items.MELON_SEEDS)
        val c = ItemStack(Items.PUMPKIN_SEEDS)
        assertEquals(GardenService.seedKey(listOf(a, b)), GardenService.seedKey(listOf(b, ItemStack.EMPTY, a.copyWithCount(8))))
        assertNotEquals(GardenService.seedKey(listOf(a, b)), GardenService.seedKey(listOf(a, c)))
    }

    @Test fun `multitasking only penalizes concurrent actions`() {
        assertFalse(MultitaskService.parallel(true, false, false))
        assertFalse(MultitaskService.parallel(false, true, false))
        assertFalse(MultitaskService.parallel(false, false, true))
        assertTrue(MultitaskService.parallel(true, true, false))
        assertTrue(MultitaskService.parallel(true, false, true))
    }

    @Test fun `normal offers do not pair salvage with unbreakable tools`() {
        for ((a, b) in listOf(ArtisanPerks.Endurance to DelverPerks.Salvage,
            DelverPerks.Salvage to ArtisanPerks.Endurance)) {
            val state = PlayerPerkState(UUID.randomUUID())
            assertFalse(b.id in PerkRollService.excludedIds(state, emptySet()))
            state.ownedPerks.add(a)
            assertTrue(b.id in PerkRollService.excludedIds(state, emptySet()))
        }
    }
}
