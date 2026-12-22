package com.randomperks.game

import com.randomperks.game.cursor.CursorSurvey
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.DelverPerks
import net.minecraft.core.Registry
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.repository.ServerPacksSource
import net.minecraft.server.packs.resources.MultiPackResourceManager
import net.minecraft.tags.TagLoader
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import kotlin.test.*

class EquivalentToolsTest {
    companion object {
        private val restore = mutableListOf<() -> Unit>()

        private fun <T : Any> remember(registry: Registry<T>) {
            val old = registry.tags.toList().associate { it.key() to it.toList() }
            restore.add { registry.prepareTagReload(TagLoader.LoadResult(registry.key(), old)).apply() }
        }

        @BeforeAll @JvmStatic fun load() {
            TestItemRegistry.load()
            val access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
            val pack = ServerPacksSource.createVanillaPackSource().fullResources()
            MultiPackResourceManager(PackType.SERVER_DATA, listOf(pack)).use { resources ->
                remember(BuiltInRegistries.BLOCK)
                remember(BuiltInRegistries.ITEM)
                TagLoader.loadTagsForExistingRegistries(resources, access)
                    .filter { it.key() == BuiltInRegistries.BLOCK.key() || it.key() == BuiltInRegistries.ITEM.key() }
                    .forEach { it.apply() }
            }
        }

        @AfterAll @JvmStatic fun unload() {
            restore.forEach { it() }
            restore.clear()
        }
    }

    @Test fun `passive purple delver perk uses vanilla speed and drop hooks`() {
        val perk = DelverPerks.Equivalent
        assertEquals(PerkRarity.PURPLE, perk.rarity)
        assertEquals(PerkArchetype.DELVER, perk.archetype)
        assertFalse(perk.isOneTime)
        val bytes = checkNotNull(Player::class.java.getResourceAsStream("Player.class")).use { it.readBytes() }
        val methods = ClassFile.of().parse(bytes).methods()
        for ((method, call) in mapOf("getDestroySpeed" to "getDestroySpeed", "hasCorrectToolForDrops" to "isCorrectToolForDrops")) {
            val code = methods.single { it.methodName().equalsString(method) }.code().orElseThrow()
            assertEquals(1, code.filterIsInstance<InvokeInstruction>().count {
                it.owner().asInternalName() == "net/minecraft/world/item/ItemStack" && it.name().equalsString(call)
            })
        }
    }

    @Test fun `all seven materials share speed and harvesting without changing the held stack`() {
        val materials = listOf(
            listOf(Items.WOODEN_PICKAXE, Items.WOODEN_AXE, Items.WOODEN_SHOVEL),
            listOf(Items.GOLDEN_PICKAXE, Items.GOLDEN_AXE, Items.GOLDEN_SHOVEL),
            listOf(Items.STONE_PICKAXE, Items.STONE_AXE, Items.STONE_SHOVEL),
            listOf(Items.COPPER_PICKAXE, Items.COPPER_AXE, Items.COPPER_SHOVEL),
            listOf(Items.IRON_PICKAXE, Items.IRON_AXE, Items.IRON_SHOVEL),
            listOf(Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE, Items.DIAMOND_SHOVEL),
            listOf(Items.NETHERITE_PICKAXE, Items.NETHERITE_AXE, Items.NETHERITE_SHOVEL),
        )
        for (tools in materials) {
            val targets = listOf(Blocks.STONE, Blocks.IRON_ORE, Blocks.DIAMOND_ORE, Blocks.OBSIDIAN,
                Blocks.OAK_LOG, Blocks.DIRT, Blocks.SAND)
            for (block in targets) {
                val state = block.defaultBlockState()
                val expected = ItemStack(when (block) {
                    Blocks.OAK_LOG -> tools[1]
                    Blocks.DIRT, Blocks.SAND -> tools[2]
                    else -> tools[0]
                })
                assertTrue(expected.getDestroySpeed(state) > 1f)
                for (item in tools) {
                    val stack = ItemStack(item).apply { damageValue = 1 }
                    val before = stack.copy()
                    assertEquals(expected.getDestroySpeed(state), EquivalentTools.speed(stack, state, true), "$item / $block")
                    assertEquals(expected.isCorrectToolForDrops(state), EquivalentTools.correct(stack, state, true), "$item / $block")
                    assertTrue(ItemStack.matches(stack, before))
                }
            }
        }
    }

    @Test fun `only ore blocks qualify including deep variants but never raw ores gems ingots or storage blocks`() {
        assertSame(Blocks.IRON_ORE, OreSurvey.sample(ItemStack(Items.IRON_ORE)))
        assertSame(Blocks.NETHER_QUARTZ_ORE, OreSurvey.sample(ItemStack(Items.NETHER_QUARTZ_ORE)))
        assertEquals(OreSurvey.family(Blocks.IRON_ORE), OreSurvey.family(Blocks.DEEPSLATE_IRON_ORE))
        assertNotEquals(OreSurvey.family(Blocks.GOLD_ORE), OreSurvey.family(Blocks.NETHER_GOLD_ORE))
        for (item in listOf(Items.RAW_IRON, Items.IRON_INGOT, Items.IRON_BLOCK, Items.RAW_IRON_BLOCK,
            Items.DIAMOND, Items.REDSTONE, Items.COAL, Items.ANCIENT_DEBRIS, Items.STONE, Items.DIAMOND_BLOCK))
            assertNull(OreSurvey.sample(ItemStack(item)), item.toString())
    }

    @Test fun `a trench only extends into shovel terrain and avoids containers`() {
        for (block in listOf(Blocks.DIRT, Blocks.SAND, Blocks.GRAVEL, Blocks.CLAY))
            assertTrue(TrenchRules.diggable(block.defaultBlockState()))
        for (block in listOf(Blocks.AIR, Blocks.STONE, Blocks.CHEST, Blocks.SUSPICIOUS_SAND, Blocks.BEDROCK))
            assertFalse(TrenchRules.diggable(block.defaultBlockState()))
    }

    @Test fun `gold speed never grants diamond tier and cursor selection checks harvestability`() {
        val gold = ItemStack(Items.GOLDEN_AXE)
        val iron = ItemStack(Items.IRON_SHOVEL)
        val ore = Blocks.DIAMOND_ORE.defaultBlockState()
        assertTrue(EquivalentTools.speed(gold, ore, true) > EquivalentTools.speed(iron, ore, true))
        assertFalse(EquivalentTools.correct(gold, ore, true))
        assertTrue(EquivalentTools.correct(iron, ore, true))
        assertFalse(EquivalentTools.correct(iron, Blocks.OBSIDIAN.defaultBlockState(), true))
        assertNull(CursorSurvey.tool(listOf(gold, iron), ore, Items.DIAMOND))
        assertSame(iron, CursorSurvey.tool(listOf(gold, iron), ore, Items.DIAMOND, true))
    }

    @Test fun `unowned perk unrelated tools and hoe blocks retain vanilla rules`() {
        val ore = Blocks.OBSIDIAN.defaultBlockState()
        val axe = ItemStack(Items.DIAMOND_AXE)
        assertFalse(EquivalentTools.correct(axe, ore, false))
        assertEquals(1f, EquivalentTools.speed(axe, ore, false))
        for (item in listOf(Items.DIAMOND_HOE, Items.DIAMOND_SWORD, Items.SHEARS, Items.STICK)) {
            val stack = ItemStack(item)
            assertFalse(EquivalentTools.correct(stack, ore, true))
            assertEquals(stack.getDestroySpeed(ore), EquivalentTools.speed(stack, ore, true))
        }
        for (block in listOf(Blocks.HAY_BLOCK, Blocks.BEDROCK, Blocks.COBWEB)) {
            val state = block.defaultBlockState()
            assertEquals(axe.getDestroySpeed(state), EquivalentTools.speed(axe, state, true))
            assertEquals(axe.isCorrectToolForDrops(state), EquivalentTools.correct(axe, state, true))
        }
    }
}
