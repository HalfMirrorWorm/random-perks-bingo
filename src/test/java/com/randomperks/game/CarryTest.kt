package com.randomperks.game

import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.ArtisanPerks
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.NbtOps
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.entity.TrappedChestBlockEntity
import net.minecraft.world.level.block.state.properties.ChestType
import java.util.UUID
import kotlin.test.*

class CarryTest {
    @BeforeTest fun setup() = TestItemRegistry.load()

    @Test fun `carry is a passive purple artisan perk`() {
        val perk = ArtisanPerks.Carry
        assertEquals(CarryService.PERK_ID, perk.id)
        assertEquals(PerkArchetype.ARTISAN, perk.archetype)
        assertEquals(PerkRarity.PURPLE, perk.rarity)
        assertFalse(perk.isOneTime)
        assertTrue(perk.icon().`is`(Items.CHEST))
    }

    @Test fun `only regular and trapped chests are considered`() {
        for (block in listOf(Blocks.CHEST, Blocks.TRAPPED_CHEST)) assertTrue(CarryChests.isChest(block.defaultBlockState()))
        for (block in listOf(Blocks.ENDER_CHEST, Blocks.SHULKER_BOX, Blocks.BARREL))
            assertFalse(CarryChests.isChest(block.defaultBlockState()))
    }

    @Test fun `both sides of every double chest resolve to the same ordered pair`() {
        val pos = BlockPos(-12, 85, 111)
        for (dir in Direction.Plane.HORIZONTAL) {
            val halves = CarryChests.placement(dir, 2, false)
            val other = pos.relative(dir.clockWise)
            assertEquals(listOf(pos, other), CarryChests.halves(pos, halves[0]))
            assertEquals(listOf(pos, other), CarryChests.halves(other, halves[1]))
            val single = CarryChests.placement(dir, 1, true).single()
            assertEquals(ChestType.SINGLE, single.getValue(ChestBlock.TYPE))
            assertEquals(listOf(pos), CarryChests.halves(pos, single))
        }
    }

    private fun saveAndRead(contents: List<ItemStack>): List<ItemStack> {
        val context = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).createSerializationContext(NbtOps.INSTANCE)
        val codec = ItemStack.CODEC.listOf()
        return codec.parse(context, codec.encodeStart(context, contents).orThrow).orThrow
    }

    @Test fun `all 54 slots and names survive packing a double chest and reloading NBT`() {
        for (trapped in listOf(false, true)) {
            val initial = CarryChests.placement(Direction.NORTH, 2, trapped)
            val packed = initial.mapIndexed { half, state ->
                val chest = if (trapped) TrappedChestBlockEntity(BlockPos.ZERO, state) else ChestBlockEntity(BlockPos.ZERO, state)
                val named = ItemStack(if (trapped) Items.TRAPPED_CHEST else Items.CHEST)
                named.set(DataComponents.CUSTOM_NAME, Component.literal("box-$half"))
                chest.applyComponentsFromItemStack(named)
                for (slot in 0 until 27) chest.setItem(slot, ItemStack(Items.DIAMOND, 1 + slot + half * 27))
                CarryChests.pack(chest).also { chest.clearContent() }
            }
            val restored = saveAndRead(packed)
            CarryChests.placement(Direction.WEST, 2, trapped).forEachIndexed { half, state ->
                val chest = if (trapped) TrappedChestBlockEntity(BlockPos.ZERO, state) else ChestBlockEntity(BlockPos.ZERO, state)
                CarryChests.unpack(chest, restored[half])
                assertEquals("box-$half", chest.customName?.string)
                for (slot in 0 until 27) {
                    assertTrue(chest.getItem(slot).`is`(Items.DIAMOND))
                    assertEquals(1 + slot + half * 27, chest.getItem(slot).count)
                }
            }
        }
    }

    @Test fun `unopened loot table and seed stay intact`() {
        val state = Blocks.CHEST.defaultBlockState()
        val chest = ChestBlockEntity(BlockPos.ZERO, state)
        val loot = ResourceKey.create(Registries.LOOT_TABLE, Identifier.fromNamespaceAndPath("minecraft", "chests/simple_dungeon"))
        chest.lootTable = loot
        chest.lootTableSeed = 789L
        val saved = saveAndRead(listOf(CarryChests.pack(chest))).single()
        val placed = ChestBlockEntity(BlockPos.ZERO, state)
        CarryChests.unpack(placed, saved)
        assertEquals(loot, placed.lootTable)
        assertEquals(789L, placed.lootTableSeed)
    }

    @Test fun `size and friendly category gate typical adult mobs`() {
        for (type in listOf(EntityTypes.PIG, EntityTypes.WOLF, EntityTypes.CHICKEN, EntityTypes.BEE, EntityTypes.RABBIT)) {
            assertTrue(type.category.isFriendly && CarryService.small(type.width, type.height), type.toString())
        }
        assertFalse(EntityTypes.ZOMBIE.category.isFriendly)
        for (type in listOf(EntityTypes.COW, EntityTypes.PANDA, EntityTypes.VILLAGER)) {
            assertFalse(CarryService.small(type.width, type.height))
        }
    }

    @Test fun `failed second half restores both cells without committing`() {
        val cells = mutableListOf("left", "right")
        val old = cells.toList()
        var commits = 0
        val moved = CarryChests.moveParts(2, { i ->
            cells[i] = "air"
            i != 1
        }, { cells[it] = old[it] }, { commits++ })
        assertFalse(moved)
        assertEquals(old, cells)
        assertEquals(0, commits)
        assertTrue(CarryChests.moveParts(2, { cells[it] = "air"; true }, { fail("unexpected rollback") }, { commits++ }))
        assertEquals(1, commits)
        assertEquals(listOf("air", "air"), cells)
    }

    @Test fun `both cells roll back when applying the container fails`() {
        val rolledBack = mutableListOf<Int>()
        assertFailsWith<IllegalStateException> {
            CarryChests.moveParts(2, { if (it == 1) error("missing block entity") else true },
                { rolledBack.add(it) }, { fail("must not commit") })
        }
        assertEquals(listOf(1, 0), rolledBack)
    }

    @Test fun `pets belonging to others and angry mobs are not carried`() {
        val user = UUID.randomUUID()
        assertTrue(CarryService.friendly(null, user, false, false, false))
        assertTrue(CarryService.friendly(user, user, false, false, false))
        assertFalse(CarryService.friendly(UUID.randomUUID(), user, false, false, false))
        assertFalse(CarryService.friendly(null, user, true, false, false))
        assertFalse(CarryService.friendly(null, user, false, true, false))
        assertFalse(CarryService.friendly(null, user, false, false, true))
    }
}
