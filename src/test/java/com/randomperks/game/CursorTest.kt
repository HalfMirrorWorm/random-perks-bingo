package com.randomperks.game

import com.randomperks.game.cursor.*
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SummonPerks
import io.netty.buffer.Unpooled
import me.jfenn.bingo.common.card.BingoCard
import me.jfenn.bingo.common.card.BingoCardEntry
import me.jfenn.bingo.common.card.data.ObjectiveData
import me.jfenn.bingo.common.card.objective.BingoObjective
import me.jfenn.bingo.common.options.BingoCardOptions
import me.jfenn.bingo.common.team.BingoTeam
import me.jfenn.bingo.common.team.TeamState
import me.jfenn.bingo.impl.TextFactoryImpl
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemStackTemplate
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.*
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CropBlock
import net.minecraft.world.phys.Vec3
import java.time.Instant
import java.util.UUID
import kotlin.test.*

class CursorTest {
    @BeforeTest fun setup() = TestItemRegistry.load()

    @Test fun `red summon perk blocks outgoing player attacks only`() {
        val perk = SummonPerks.Cursor
        assertEquals(PerkRarity.RED, perk.rarity)
        assertEquals(PerkArchetype.SUMMON, perk.archetype)
        assertFalse(perk.isOneTime)
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        assertTrue(CursorService.blocked(a, b, true))
        assertFalse(CursorService.blocked(b, a, false))
        assertFalse(CursorService.blocked(a, a, true))
    }

    @Test fun `five slots including idle and returning survive sync`() {
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY))
        try {
            val a = CursorFlight(Vec3(1.5, -22.0, 123456.75), 85, 128, 123L, 12, false)
            val slots = listOf(a, null, a.copy(returning = true), a.copy(entity = 0), null)
            CursorFlight.CODEC.encode(buf, slots)
            assertEquals(slots, CursorFlight.CODEC.decode(buf))
            assertEquals(0, buf.readableBytes())
            assertFailsWith<IllegalArgumentException> { CursorFlight.CODEC.encode(buf, slots.drop(1)) }
        } finally {
            buf.release()
        }
    }

    @Test fun `use current tiles and team progress including lockout and stack count`() {
        val objectives = (0..3).associate { n ->
            val id = "tile_$n"
            val item = listOf("iron_ingot", "iron_ingot", "stone", "diamond")[n]
            id to BingoObjective.ItemEntry(id, ObjectiveData.Item("minecraft:$item"), n + 2)
        }
        val card = BingoCard(
            entries = List(25) { BingoCardEntry("tile_" + it % 3, null, null) },
            objectives = objectives, options = BingoCardOptions(),
        )
        fun team(id: String) = BingoTeam(id, TextFactoryImpl().literal(id), state = TeamState.Playing(card.id))
        val ours = team("red")
        val other = team("blue")
        objectives.getValue("tile_1").teamsAchieved[ours.key] = Instant.EPOCH
        objectives.getValue("tile_2").teamsAchieved[other.key] = Instant.EPOCH
        assertEquals(mapOf(Items.IRON_INGOT to 2, Items.STONE to 4), cursorGoals(card, ours))
        card.options.isLockoutMode = true
        assertEquals(mapOf(Items.IRON_INGOT to 2), cursorGoals(card, ours))
        card.options.isHiddenItemsMode = true
        assertTrue(cursorGoals(card, ours).isEmpty())
        objectives.getValue("tile_0").teamsSeen.add(ours.key)
        assertEquals(mapOf(Items.IRON_INGOT to 2), cursorGoals(card, ours))
        objectives.getValue("tile_0").teamsAchieved[ours.key] = Instant.EPOCH
        assertTrue(cursorGoals(card, ours).isEmpty())
    }

    @Test fun `ignore containers and immature crops and preview natural drops`() {
        val crop = Blocks.WHEAT as CropBlock
        assertNull(CursorSurvey.resource(Blocks.CHEST.defaultBlockState()))
        assertNull(CursorSurvey.resource(crop.defaultBlockState()))
        assertSame(Items.WHEAT, CursorSurvey.resource(crop.getStateForAge(crop.maxAge)))
        assertSame(Items.COBBLESTONE, CursorSurvey.resource(Blocks.STONE.defaultBlockState()))
        assertSame(Items.RAW_IRON, CursorSurvey.resource(Blocks.DEEPSLATE_IRON_ORE.defaultBlockState()))
        assertNull(CursorSurvey.tool(emptyList(), Blocks.IRON_ORE.defaultBlockState(), Items.RAW_IRON))
    }

    private fun recipes(): CursorRecipes {
        val common = Recipe.CommonInfo(true)
        val book = CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, "")
        val planks = ShapelessRecipe(common, book, ItemStackTemplate(Items.OAK_PLANKS, 4),
            listOf(Ingredient.of(Items.OAK_LOG)))
        val sticks = ShapedRecipe(common, book, ShapedRecipePattern.of(
            mapOf('p' to Ingredient.of(Items.OAK_PLANKS)), "p", "p"
        ), ItemStackTemplate(Items.STICK, 4))
        val coal = ShapelessRecipe(common, book, ItemStackTemplate(Items.COAL, 9),
            listOf(Ingredient.of(Items.COAL_BLOCK)))
        val block = ShapelessRecipe(common, book, ItemStackTemplate(Items.COAL_BLOCK),
            List(9) { Ingredient.of(Items.COAL) })
        val iron = SmeltingRecipe(common, AbstractCookingRecipe.CookingBookInfo(CookingBookCategory.MISC, ""),
            Ingredient.of(Items.RAW_IRON), ItemStackTemplate(Items.IRON_INGOT), 0.7f, 200)
        val nuggets = ShapelessRecipe(common, book, ItemStackTemplate(Items.IRON_NUGGET, 9),
            listOf(Ingredient.of(Items.IRON_INGOT)))
        val ingot = ShapelessRecipe(common, book, ItemStackTemplate(Items.IRON_INGOT),
            List(9) { Ingredient.of(Items.IRON_NUGGET) })
        val bucket = ShapedRecipe(common, book, ShapedRecipePattern.of(
            mapOf('i' to Ingredient.of(Items.IRON_INGOT)), "i i", " i "
        ), ItemStackTemplate(Items.BUCKET))
        return CursorRecipes(sequenceOf(planks, sticks, coal, block, nuggets, ingot, iron, bucket))
    }

    @Test fun `missing bucket materials must not turn the existing ingots into nuggets and back`() {
        val book = recipes()
        val goals = mapOf(Items.BUCKET to 1)
        for (count in 1..2) {
            val inventory = listOf(ItemStack(Items.IRON_INGOT, count), ItemStack.EMPTY)
            assertNull(book.plan(Items.BUCKET, inventory, 0, goals, emptySet()))
            val mine = book.plan(Items.BUCKET, inventory, 0, goals, setOf(Items.RAW_IRON, Items.COAL))
            assertSame(Items.RAW_IRON, mine?.item)
            val smelt = book.plan(Items.BUCKET, inventory + ItemStack(Items.RAW_IRON), 200, goals, emptySet())
            assertTrue(smelt?.make?.cooking == true)
            assertEquals(count, inventory[0].count)
        }
    }

    @Test fun `real spare nuggets can still supply a bucket and direct nugget goals work`() {
        val book = recipes()
        val goals = mapOf(Items.BUCKET to 1)
        val inventory = listOf(ItemStack(Items.IRON_INGOT, 2), ItemStack(Items.IRON_NUGGET, 9))
        val step = assertNotNull(book.plan(Items.BUCKET, inventory, 0, goals, emptySet())?.make)
        assertSame(Items.IRON_INGOT, step.output)
        val next = assertNotNull(step.prepare(inventory, 0, goals, null)).stacks
        val bucket = assertNotNull(book.plan(Items.BUCKET, next, 0, goals, emptySet())?.make)
        assertSame(Items.BUCKET, bucket.output)
        val result = assertNotNull(bucket.prepare(next, 0, goals, null)).stacks
        assertSame(Items.BUCKET, result.single { !it.isEmpty }.item)
        val nugget = book.plan(Items.IRON_NUGGET, listOf(ItemStack(Items.IRON_INGOT)), 0,
            mapOf(Items.IRON_NUGGET to 1), emptySet())
        assertSame(Items.IRON_NUGGET, nugget?.make?.output)
    }

    @Test fun `five workers claim distinct jobs and replan after an item arrives`() {
        val book = recipes()
        val nearby = setOf(Items.OAK_LOG, Items.DIRT, Items.SAND, Items.CLAY_BALL, Items.DIAMOND, Items.COAL)
        val goals = (listOf(Items.STICK, Items.OAK_PLANKS) + nearby).associateWith { 1 }
        val jobs = book.dispatch(emptyList(), 0, goals, nearby, emptyMap(), CursorFlight.COUNT)
        assertEquals(5, jobs.size)
        assertEquals(5, jobs.values.map { it.item }.distinct().size)
        assertSame(Items.OAK_LOG, jobs.getValue(Items.STICK).item)
        assertFalse(Items.OAK_PLANKS in jobs)
        val busy = jobs.mapValues { it.value.item }
        val next = book.dispatch(emptyList(), 0, goals, nearby, busy, 1)
        assertEquals(setOf(Items.COAL), next.keys)
        val done = book.dispatch(listOf(ItemStack(Items.COAL)), 0, goals, nearby, busy, 1)
        assertTrue(done.isEmpty())
    }

    @Test fun `tree to planks to sticks consumes exact materials and keeps spare planks`() {
        val book = recipes()
        val target = Items.STICK
        val nearby = setOf(Items.OAK_LOG)
        assertSame(Items.OAK_LOG, book.plan(target, emptyList(), 0, emptyMap(), nearby)?.item)
        val before = listOf(ItemStack(Items.OAK_LOG), ItemStack.EMPTY)
        val planks = assertNotNull(book.plan(target, before, 0, emptyMap(), nearby)?.make)
        val next = assertNotNull(planks.prepare(before, 0, emptyMap(), null)).stacks
        assertSame(Items.OAK_LOG, before.first().item)
        assertEquals(4, next.first().count)
        val sticks = assertNotNull(book.plan(target, next, 0, emptyMap(), nearby)?.make)
        val result = assertNotNull(sticks.prepare(next, 0, emptyMap(), null)).stacks
        assertEquals(listOf(Items.OAK_PLANKS to 2, Items.STICK to 4), result.map { it.item to it.count })
    }

    @Test fun `recheck inputs protect named materials and never discard overflow`() {
        val book = recipes()
        val before = listOf(ItemStack(Items.OAK_LOG, 2))
        val formula = assertNotNull(book.plan(Items.OAK_PLANKS, before, 0, emptyMap(), emptySet())?.make)
        assertNull(formula.prepare(before, 0, emptyMap(), null))
        assertEquals(2, before.first().count)
        assertNull(formula.prepare(listOf(ItemStack.EMPTY), 0, emptyMap(), null))
        val single = listOf(ItemStack(Items.OAK_LOG))
        assertNull(formula.prepare(single, 0, mapOf(Items.OAK_LOG to 1), null))
        single.first().set(DataComponents.CUSTOM_NAME, Component.literal("gift"))
        assertNull(formula.prepare(single, 0, emptyMap(), null))
    }

    @Test fun `smelting needs both inputs charges coal once and carries remaining heat`() {
        val book = recipes()
        val target = Items.IRON_INGOT
        val ore = listOf(ItemStack(Items.RAW_IRON, 3))
        assertNull(book.plan(target, ore, 0, emptyMap(), emptySet()))
        assertNull(book.plan(target, emptyList(), 0, emptyMap(), setOf(Items.COAL)))
        assertSame(Items.COAL, book.plan(target, ore, 0, emptyMap(), setOf(Items.COAL))?.item)
        val before = ore + ItemStack(Items.COAL)
        val formula = assertNotNull(book.plan(target, before, 0, emptyMap(), emptySet())?.make)
        assertEquals(200, formula.duration)
        val first = assertNotNull(formula.prepare(before, 0, emptyMap(), null))
        assertEquals(1400, first.heat)
        val second = assertNotNull(formula.prepare(first.stacks, first.heat, emptyMap(), null))
        assertEquals(1200, second.heat)
        assertEquals(listOf(Items.RAW_IRON to 1, target to 2), second.stacks.map { it.item to it.count })
        assertNull(book.plan(Items.COAL, emptyList(), 0, emptyMap(), emptySet()))
    }
}
