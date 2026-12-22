package com.randomperks.game

import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SeekerPerks
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.CompoundContainer
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.entity.TrappedChestBlockEntity
import net.minecraft.world.level.storage.loot.BuiltInLootTables
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.*

class OreCacheTest {
    @BeforeTest fun setup() = TestItemRegistry.load()

    @Test fun `ore cache is an automatic purple seeker perk`() {
        val perk = SeekerPerks.OreCache
        assertEquals(PerkRarity.PURPLE, perk.rarity)
        assertEquals(PerkArchetype.SEEKER, perk.archetype)
        assertFalse(perk.isOneTime)
        assertTrue(perk.icon().`is`(Items.CHEST))
    }

    @Test fun `roll eight times independently and merge duplicates`() {
        val ores = listOf(Items.IRON_ORE, Items.DIAMOND_ORE, Items.NETHER_QUARTZ_ORE)
        var draws = 0
        val result = OreCacheService.roll(ores) { size -> draws++ % size }
        assertEquals(8, draws)
        assertEquals(ores, result.map { it.item })
        assertEquals(listOf(3, 3, 2), result.map { it.count })
        assertEquals(8, OreCacheService.roll(ores) { 1 }.single().count)
        assertTrue(OreCacheService.roll(emptyList()) { fail("empty pool") }.isEmpty())
    }

    @Test fun `first opening needs a pending loot table and a matching menu`() {
        val state = Blocks.CHEST.defaultBlockState()
        val chest = ChestBlockEntity(BlockPos.ZERO, state)
        fun pending() = OreCacheService.unopened(chest.blockPos, state) { chest }
        assertNull(pending())
        chest.lootTable = BuiltInLootTables.SIMPLE_DUNGEON
        val token = assertNotNull(pending())
        assertFalse(OreCacheService.opened(token, chest))
        chest.lootTable = null
        assertFalse(OreCacheService.opened(token, ChestBlockEntity(BlockPos.ZERO, state)))
        assertTrue(OreCacheService.opened(token, chest))
        assertNull(pending())
        val moved = ChestBlockEntity(BlockPos.ZERO.above(), state)
        CarryChests.unpack(moved, CarryChests.pack(chest))
        assertNull(OreCacheService.unopened(moved.blockPos, state) { moved })
    }

    @Test fun `either side of a trapped double chest finds one pending reward`() {
        val states = CarryChests.placement(Direction.NORTH, 2, true)
        val left = TrappedChestBlockEntity(BlockPos.ZERO, states[0])
        val right = TrappedChestBlockEntity(BlockPos.ZERO.east(), states[1])
        val boxes = listOf(left, right).associateBy { it.blockPos }
        val menu = CompoundContainer(left, right)
        fun token(box: ChestBlockEntity) = OreCacheService.unopened(box.blockPos, box.blockState, boxes::get)
        right.lootTable = BuiltInLootTables.SIMPLE_DUNGEON
        assertSame(right, token(left))
        assertSame(right, token(right))
        left.lootTable = BuiltInLootTables.SIMPLE_DUNGEON
        assertSame(token(left), token(right))
        val first = assertNotNull(token(right))
        left.lootTable = null
        right.lootTable = null
        assertTrue(OreCacheService.opened(first, menu))
        assertNull(token(right))
        assertNull(token(left))
    }

    @Test fun `chest interaction has one matching vanilla menu call`() {
        val bytes = checkNotNull(ChestBlock::class.java.getResourceAsStream("ChestBlock.class")).use { it.readBytes() }
        val open = ClassFile.of().parse(bytes).methods().single { it.methodName().equalsString("useWithoutItem") }
            .code().orElseThrow().filterIsInstance<InvokeInstruction>().single { it.name().equalsString("openMenu") }
        assertEquals("net/minecraft/world/entity/player/Player", open.owner().asInternalName())
        assertEquals("(Lnet/minecraft/world/MenuProvider;)Ljava/util/OptionalInt;", open.type().stringValue())
    }
}
