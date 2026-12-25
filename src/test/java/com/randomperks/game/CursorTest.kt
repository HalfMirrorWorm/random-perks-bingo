package com.randomperks.game

import com.randomperks.game.cursor.*
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SummonPerks
import io.netty.buffer.Unpooled
import me.jfenn.bingo.api.options.BingoGoal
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
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemStackTemplate
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.*
import net.minecraft.world.item.trading.ItemCost
import net.minecraft.world.item.trading.MerchantOffer
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.block.Blocks
import java.util.Optional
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

    @Test fun `five slots including patrol and returning survive sync`() {
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY))
        try {
            val a = CursorFlight(Vec3(1.5, -22.0, 123456.75), 85, 128, 123L, 12, false)
            val slots = listOf(a, null, a.copy(returning = true), a.copy(entity = 0, task = CursorTask.MAKE, product = 1, duration = 20, grid = List(9) { it }), null)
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
        assertEquals(mapOf(Items.IRON_INGOT to 2, Items.STONE to 4), cursorBoard(card, ours).goals)
        card.options.isLockoutMode = true
        assertEquals(mapOf(Items.IRON_INGOT to 2), cursorBoard(card, ours).goals)
        card.options.isHiddenItemsMode = true
        assertTrue(cursorBoard(card, ours).goals.isEmpty())
        objectives.getValue("tile_0").teamsSeen.add(ours.key)
        assertEquals(mapOf(Items.IRON_INGOT to 2), cursorBoard(card, ours).goals)
        objectives.getValue("tile_0").teamsAchieved[ours.key] = Instant.EPOCH
        assertTrue(cursorBoard(card, ours).goals.isEmpty())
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

    private fun CursorRecipes.plan(goal: Item, inventory: List<ItemStack>, heat: Int, reserve: Map<Item, Int>,
                                   nearby: Set<Item>): Work? =
        CursorPlanner(this).assign(inventory, heat, reserve + (goal to 1), nearby.map { Supply(it, it, 10) },
            emptyList(), 5).firstOrNull { it.goal === goal }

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
        val pick = ShapelessRecipe(common, book, ItemStackTemplate(Items.IRON_PICKAXE),
            List(3) { Ingredient.of(Items.IRON_INGOT) } + List(2) { Ingredient.of(Items.STICK) })
        return CursorRecipes(sequenceOf(planks, sticks, coal, block, nuggets, ingot, iron, bucket, pick))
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
        val planner = CursorPlanner(book)
        val supplies = nearby.map { Supply(it, it, 10) }
        val jobs = planner.assign(emptyList(), 0, goals, supplies, emptyList(), CursorFlight.COUNT)
        assertEquals(5, jobs.size)
        assertEquals(5, jobs.map { it.item }.distinct().size)
        assertEquals(1, jobs.count { it.item === Items.OAK_LOG })
        val next = planner.assign(emptyList(), 0, goals, supplies, jobs, 1)
        assertEquals(1, next.size)
        val done = planner.assign(listOf(ItemStack(next.single().item)), 0, goals, supplies, jobs, 1)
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

    @Test fun `three iron sites and one fuel source can serve one bucket simultaneously`() {
        val planner = CursorPlanner(recipes())
        val sites = List(3) { Supply(Items.RAW_IRON, it, 20) } + List(3) { Supply(Items.COAL, 3 + it, 10) }
        val jobs = planner.assign(emptyList(), 0, mapOf(Items.BUCKET to 1), sites, emptyList(), 5)
        assertEquals(3, jobs.count { it.item === Items.RAW_IRON })
        assertEquals(1, jobs.count { it.item === Items.COAL })
        assertEquals(4, jobs.map { it.supply!!.key }.distinct().size)
        assertTrue(planner.assign(emptyList(), 0, mapOf(Items.BUCKET to 1), sites, jobs, 1).isEmpty())
    }

    @Test fun `three smelters share one lump of coal and cannot spend coal that is still in transit`() {
        val planner = CursorPlanner(recipes())
        val raw = listOf(ItemStack(Items.RAW_IRON, 3))
        val goals = mapOf(Items.BUCKET to 1)
        val jobs = planner.assign(raw + ItemStack(Items.COAL), 0, goals, emptyList(), emptyList(), 5)
        assertEquals(3, jobs.size)
        assertTrue(jobs.all { it.make?.cooking == true })
        val deferred = planner.assign(raw, 0, goals, listOf(Supply(Items.COAL, 1, 4)), emptyList(), 5)
        assertEquals(Items.COAL, deferred.single().item)
        assertTrue(planner.assign(raw + ItemStack(Items.COAL), 0, goals + (Items.COAL to 1),
            emptyList(), emptyList(), 5).isEmpty())
    }

    @Test fun `bucket and pickaxe never book the same three ingots`() {
        val planner = CursorPlanner(recipes())
        val inv = listOf(ItemStack(Items.IRON_INGOT, 3), ItemStack(Items.STICK, 2))
        val goals = linkedMapOf(Items.BUCKET to 1, Items.IRON_PICKAXE to 1)
        val jobs = planner.assign(inv, 0, goals, emptyList(), emptyList(), 5)
        assertEquals(Items.BUCKET, jobs.single().item)
        assertTrue(planner.assign(inv, 0, goals, emptyList(), jobs, 4).isEmpty())
        assertTrue(planner.assign(inv, 0, goals + (Items.IRON_INGOT to 3), emptyList(), emptyList(), 5).isEmpty())
        assertEquals(Items.IRON_PICKAXE, planner.assign(inv, 0, goals, emptyList(), emptyList(), 5,
            priority = mapOf(Items.IRON_PICKAXE to 2)).single().item)
    }

    @Test fun `direct pickup wins ties but completing a line has higher priority`() {
        val planner = CursorPlanner(recipes())
        val goals = linkedMapOf(Items.BUCKET to 1, Items.APPLE to 1)
        val supplies = listOf(Supply(Items.APPLE, 1, 1, pickup = true))
        val inv = listOf(ItemStack(Items.IRON_INGOT, 3))
        assertSame(Items.APPLE, planner.assign(inv, 0, goals, supplies, emptyList(), 1).single().goal)
        assertSame(Items.BUCKET, planner.assign(inv, 0, goals, supplies, emptyList(), 1,
            mapOf(Items.BUCKET to 1)).single().goal)
    }

    @Test fun `roles are preferences not restrictions`() {
        assertEquals(0, CursorCrew.preferred(CursorTask.MINE, listOf(0, 4)))
        assertEquals(4, CursorCrew.preferred(CursorTask.PICKUP, listOf(1, 4)))
        assertEquals(3, CursorCrew.preferred(CursorTask.HUNT, listOf(3)))
        assertNull(CursorCrew.preferred(CursorTask.FIGHT, emptyList()))
    }

    @Test fun `one tile can claim five different trees`() {
        val planner = CursorPlanner(recipes())
        val sources = List(6) { Supply(Items.OAK_LOG, it, 10) }
        val jobs = planner.assign(emptyList(), 0, mapOf(Items.OAK_LOG to 5), sources, emptyList(), 5)
        assertEquals(5, jobs.map { it.supply!!.key }.distinct().size)
    }

    @Test fun `five patrol routes stay in range keep moving and cover distinct sectors`() {
        for (tick in 0..420) {
            val offsets = List(5) { CursorPatrol.offset(it, tick.toDouble()) }
            for ((i, pos) in offsets.withIndex()) {
                assertTrue(pos.lengthSqr() in 4.0..CursorSurvey.RANGE_SQR)
                assertTrue(pos.distanceTo(CursorPatrol.offset(i, tick + 1.0)) in 0.05..1.5)
                assertTrue(offsets.take(i).all { it.distanceTo(pos) > 2.0 })
            }
        }
    }

    @Test fun `brush work survives only dust level changes`() {
        val sand = Blocks.SUSPICIOUS_SAND.defaultBlockState()
        val changed = sand.cycle(net.minecraft.world.level.block.state.properties.BlockStateProperties.DUSTED)
        val site = CursorSurvey.Site(net.minecraft.core.BlockPos.ZERO, sand, Items.BRUSH, 105, CursorSurvey.Use.BRUSH)
        assertTrue(site.matches(changed))
        assertFalse(site.matches(Blocks.SAND.defaultBlockState()))
        assertFalse(site.copy(use = CursorSurvey.Use.MINE).matches(changed))
    }

    @Test fun `combat and objectives take patrolling cursors before interrupting reserves`() {
        val gathering = listOf(0, 3)
        assertEquals(4, CursorCrew.preferred(CursorTask.MINE, listOf(4), gathering))
        assertEquals(0, CursorCrew.preferred(CursorTask.MINE, emptyList(), gathering))
        assertEquals(3, CursorCrew.preferred(CursorTask.FIGHT, emptyList(), listOf(3)))
        assertNull(CursorCrew.preferred(CursorTask.PICKUP, emptyList(), gathering, spare = true))
    }

    @Test fun `spare workers prefer loose resources and never spend items or crowd the board`() {
        val inventory = List(12) { ItemStack.EMPTY }
        val sources = listOf(Supply(Items.COAL, 1, 3), Supply(Items.CHARCOAL, 2, 5, pickup = true),
            Supply(Items.RAW_IRON, 3, 10), Supply(Items.IRON_INGOT, 4, 1, spend = mapOf(Items.RAIL to 16)),
            Supply(Items.DIAMOND, 5, 1), Supply(Items.IRON_INGOT, 6, 2))
        val jobs = CursorReserves.plan(inventory, emptyList(), 2, sources) { it.key != 6 }
        assertEquals(listOf(Items.CHARCOAL, Items.DIAMOND), jobs.map { it.item })
        assertTrue(jobs.all { it.spare && it.make == null && it.fees.isEmpty() })
        val next = CursorReserves.plan(inventory, jobs, 3, sources) { true }
        assertEquals(setOf(Items.COAL, Items.RAW_IRON, Items.IRON_INGOT), next.map { it.item }.toSet())
        assertTrue(next.all { it.spare && it.fees.isEmpty() && it.supply!!.spend.isEmpty() })
        assertEquals(5, (jobs + next).map { it.supply!!.key }.distinct().size)
        val boardWork = Work(Items.BUCKET, Items.RAW_IRON, supply = sources[2])
        val extras = CursorReserves.plan(inventory, listOf(boardWork), 4, sources) { true }
        assertEquals(Items.CHARCOAL, extras.first().item)
        assertTrue(extras.none { it.item == Items.IRON_INGOT || it.item == Items.RAW_IRON })
        assertTrue(CursorReserves.plan(inventory, emptyList(), 0, sources) { true }.isEmpty())
    }

    @Test fun `five miners share one deficit without reserving the same ore twice`() {
        val room = List(12) { ItemStack.EMPTY }
        val coal = List(10) { Supply(Items.COAL, it, it + 1) }
        val first = CursorReserves.plan(room + ItemStack(Items.COAL, 3), emptyList(), 5, coal) { true }
        assertEquals(5, first.size)
        assertEquals(5, first.map { it.supply!!.key }.distinct().size)
        assertTrue(CursorReserves.plan(room + ItemStack(Items.COAL, 3), first, 2, coal) { true }.isEmpty())
        val stack = Supply(Items.CHARCOAL, 100, 1, 7, pickup = true)
        val split = CursorReserves.plan(room, emptyList(), 5, coal + stack) { true }
        assertEquals(listOf(7, 1), split.map { it.amount })
        assertEquals(1, CursorReserves.plan(room + ItemStack(Items.COAL, 7), emptyList(), 5, coal) { true }.size)
        assertTrue(CursorReserves.plan(room.take(5), first.take(1), 4, coal) { true }.isEmpty())
    }

    @Test fun `multi drop ores already assigned count toward reserves`() {
        val room = List(12) { ItemStack.EMPTY }
        val redstone = List(5) { Supply(Items.REDSTONE, it, 10) }
        val first = CursorReserves.plan(room, emptyList(), 1, redstone) { true }
        assertEquals(1, CursorReserves.plan(room, first, 4, redstone) { true }.size)
        assertTrue(CursorReserves.plan(room + ItemStack(Items.REDSTONE, 4), first, 4, redstone) { true }.isEmpty())
        val copper = List(5) { Supply(Items.RAW_COPPER, it, 10) }
        assertEquals(3, CursorReserves.plan(room, emptyList(), 5, copper) { true }.size)
        assertEquals(1, CursorReserves.plan(room + ItemStack(Items.COPPER_INGOT, 6), emptyList(), 5, copper) { true }.size)
    }

    @Test fun `keep four empty slots and stop at the combined fuel and iron limits`() {
        val empty = List(5) { ItemStack.EMPTY }
        val inv = empty + ItemStack(Items.COAL, 5) + ItemStack(Items.CHARCOAL, 3) +
            ItemStack(Items.RAW_IRON, 4) + ItemStack(Items.IRON_INGOT, 2)
        assertFalse(CursorReserves.needed(inv, Items.COAL))
        assertFalse(CursorReserves.needed(inv, Items.RAW_IRON))
        assertFalse(CursorReserves.needed(empty.drop(1), Items.RAW_IRON))
        assertTrue(CursorReserves.needed(empty, Items.IRON_INGOT))
        val sources = listOf(Supply(Items.COAL, 1, 2), Supply(Items.RAW_IRON, 2, 3))
        assertEquals(1, CursorReserves.plan(empty, emptyList(), 4, sources) { true }.size)
        assertTrue(CursorReserves.plan(inv, emptyList(), 4, sources) { true }.isEmpty())
    }

    @Test fun `reserve food counts nutrition across stacks and ignores unsafe drops`() {
        val empty = List(6) { ItemStack.EMPTY }
        val inv = empty + ItemStack(Items.BREAD, 2) + ItemStack(Items.COOKED_BEEF) + ItemStack(Items.MELON_SLICE)
        assertFalse(CursorReserves.needed(inv, Items.CARROT))
        assertTrue(CursorReserves.needed(inv.dropLast(1), Items.CARROT))
        assertFalse(CursorReserves.needed(empty, Items.ROTTEN_FLESH))
        assertFalse(CursorReserves.needed(empty, Items.POISONOUS_POTATO))
        val sources = listOf(Supply(Items.BREAD, 1, 1, pickup = true), Supply(Items.APPLE, 2, 2, pickup = true))
        assertEquals(2, CursorReserves.plan(empty, emptyList(), 5, sources) { true }.size)
        assertTrue(CursorReserves.plan(inv, emptyList(), 5, sources) { true }.isEmpty())
    }

    @Test fun `iron pick is prepared for a diamond only if needed and uses three spare ingots`() {
        val planner = CursorPlanner(recipes())
        val inventory = List(6) { ItemStack.EMPTY } + ItemStack(Items.IRON_INGOT, 3) + ItemStack(Items.STICK, 2)
        fun plan(reserve: Map<Item, Int>, drops: List<Supply> = emptyList()) =
            planner.assign(inventory, 0, reserve + (Items.DIAMOND to 1), drops, emptyList(), 5,
                missingTools = mapOf(Items.DIAMOND to Items.IRON_PICKAXE))
        val job = plan(emptyMap()).single()
        assertSame(Items.DIAMOND, job.goal)
        assertSame(Items.IRON_PICKAXE, job.support)
        assertEquals(3, job.fees[Items.IRON_INGOT])
        assertTrue(plan(mapOf(Items.IRON_INGOT to 1)).isEmpty())
        assertSame(Items.DIAMOND, plan(emptyMap(), listOf(Supply(Items.DIAMOND, 1, 1, pickup = true))).single().item)
    }

    @Test fun `hunting sources only include eligible mob types`() {
        assertTrue(Items.LEATHER in CursorActions.prey(net.minecraft.world.entity.EntityTypes.COW))
        assertTrue(Items.GUNPOWDER in CursorActions.prey(net.minecraft.world.entity.EntityTypes.CREEPER))
        assertTrue(CursorActions.prey(net.minecraft.world.entity.EntityTypes.WOLF).isEmpty())
        assertTrue(CursorActions.prey(net.minecraft.world.entity.EntityTypes.PLAYER).isEmpty())
    }

    @Test fun `board distinguishes a winning tile from a line and a normal tile`() {
        val objectives = (0..24).associate {
            val name = if (it == 4) "dirt" else "stone"
            "tile_$it" to BingoObjective.ItemEntry("tile_$it", ObjectiveData.Item("minecraft:$name"), 1)
        }
        val card = BingoCard(entries = List(25) { BingoCardEntry("tile_$it", null, null) },
            objectives = objectives, options = BingoCardOptions())
        val team = BingoTeam("red", TextFactoryImpl().literal("red"), state = TeamState.Playing(card.id))
        repeat(4) { objectives.getValue("tile_$it").teamsAchieved[team.key] = Instant.EPOCH }
        card.options.goal = BingoGoal.Lines(1)
        assertEquals(mapOf(Items.DIRT to 2, Items.STONE to 0), cursorBoard(card, team).priority)
        card.options.goal = BingoGoal.Lines(2)
        assertEquals(1, cursorBoard(card, team).priority[Items.DIRT])
        card.options.goal = BingoGoal.Items(5)
        assertEquals(2, cursorBoard(card, team).priority[Items.STONE])
    }

    @Test fun `one of an item group picks only one attainable result and honors hidden tiles`() {
        val choices = setOf("bucket", "apple")
        val group = BingoObjective.SomeOfEntry("any", ObjectiveData.OneOf(emptySet()), choices, 1, 2)
        val objectives = choices.associateWith { BingoObjective.ItemEntry(it, ObjectiveData.Item("minecraft:$it"), 1) }
        val card = BingoCard(entries = List(25) { BingoCardEntry("any", null, null) },
            objectives = objectives + ("any" to group), options = BingoCardOptions())
        val team = BingoTeam("pink", TextFactoryImpl().literal("pink"), state = TeamState.Playing(card.id))
        card.options.isHiddenItemsMode = true
        assertTrue(cursorBoard(card, team).goals.isEmpty())
        group.teamsSeen.add(team.key)
        val board = cursorBoard(card, team)
        val planner = CursorPlanner(recipes())
        val inv = listOf(ItemStack(Items.IRON_INGOT, 3))
        val src = listOf(Supply(Items.APPLE, 1, 2, pickup = true))
        fun plan(items: List<ItemStack>, active: List<Work> = emptyList()) =
            planner.assign(items, 0, board.goals, src, active, 5, board.priority, board)
        val first = plan(inv)
        assertSame(Items.APPLE, first.single().goal)
        assertTrue(plan(inv, first).isEmpty())
        assertTrue(plan(inv + ItemStack(Items.APPLE)).isEmpty())
        assertSame(Items.BUCKET, planner.assign(inv, 0, board.goals, emptyList(), emptyList(), 5,
            board.priority, board).single().goal)
        group.teamsAchieved[team.key] = Instant.EPOCH
        assertTrue(cursorBoard(card, team).goals.isEmpty())
    }

    @Test fun `filling a bucket first prepares a real container and waits for it`() {
        val planner = CursorPlanner(recipes())
        val source = Supply(Items.MILK_BUCKET, 1, 10, spend = mapOf(Items.BUCKET to 1))
        val ingots = listOf(ItemStack(Items.IRON_INGOT, 3))
        fun plan(inv: List<ItemStack>, active: List<Work> = emptyList()) =
            planner.assign(inv, 0, mapOf(Items.MILK_BUCKET to 1), listOf(source), active, 5)
        val batch = plan(ingots)
        assertSame(Items.BUCKET, batch.single().item)
        assertTrue(plan(ingots, batch).isEmpty())
        assertTrue(plan(emptyList()).isEmpty())
        assertEquals(source, plan(listOf(ItemStack(Items.BUCKET))).single().supply)
    }

    @Test fun `a missing pick is made for reachable goals only and never double booked`() {
        val book = CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, "")
        val recipe = ShapelessRecipe(Recipe.CommonInfo(true), book, ItemStackTemplate(Items.WOODEN_PICKAXE),
            List(3) { Ingredient.of(Items.OAK_PLANKS) } + List(2) { Ingredient.of(Items.STICK) })
        val planner = CursorPlanner(CursorRecipes(sequenceOf(recipe)))
        val inventory = listOf(ItemStack(Items.OAK_PLANKS, 3), ItemStack(Items.STICK, 2)) + List(5) { ItemStack.EMPTY }
        fun plan(goal: Item, active: List<Work> = emptyList(), sources: List<Supply> = emptyList()) =
            planner.assign(inventory, 0, mapOf(goal to 1), sources, active, 5,
                missingTools = mapOf(Items.COAL to Items.WOODEN_PICKAXE))
        assertTrue(plan(Items.APPLE).isEmpty())
        val job = plan(Items.COAL).single()
        assertSame(Items.WOODEN_PICKAXE, job.item)
        assertSame(Items.COAL, job.goal)
        assertTrue(plan(Items.COAL, listOf(job)).isEmpty())
        assertSame(Items.COAL, plan(Items.COAL, sources = listOf(Supply(Items.COAL, 1, 1))).single().item)
    }

    @Test fun `all of keeps each required item even if a teammate had it`() {
        val ids = setOf("tool", "iron")
        val all = BingoObjective.SomeOfEntry("set", ObjectiveData.AllOf(emptySet()), ids, 2, 2)
        val a = BingoObjective.ItemEntry("tool", ObjectiveData.Item("minecraft:bucket"), 1)
        val b = BingoObjective.ItemEntry("iron", ObjectiveData.Item("minecraft:iron_ingot"), 2)
        val card = BingoCard(entries = List(25) { BingoCardEntry("set", null, null) },
            objectives = mapOf("set" to all, "tool" to a, "iron" to b), options = BingoCardOptions())
        val team = BingoTeam("red", TextFactoryImpl().literal("red"), state = TeamState.Playing(card.id))
        a.teamsAchieved[team.key] = Instant.EPOCH
        val board = cursorBoard(card, team)
        assertEquals(mapOf(Items.BUCKET to 1, Items.IRON_INGOT to 2), board.goals)
        assertTrue(board.alternatives.isEmpty())
        val planner = CursorPlanner(recipes())
        assertTrue(planner.assign(listOf(ItemStack(Items.IRON_INGOT, 4)), 0, board.goals, emptyList(), emptyList(), 5).isEmpty())
        assertSame(Items.BUCKET, planner.assign(listOf(ItemStack(Items.IRON_INGOT, 5)), 0, board.goals,
            emptyList(), emptyList(), 5).single().item)
        all.teamsAchieved[team.key] = Instant.EPOCH
        assertTrue(cursorBoard(card, team).goals.isEmpty())
    }

    @Test fun `kill objectives use the actual stat and never the display icon or a death target`() {
        val kill = BingoObjective.StatsEntry("kill", ObjectiveData.Stats("minecraft:killed", "minecraft:drowned"), 1, 20)
        val death = BingoObjective.StatsEntry("die", ObjectiveData.Stats("minecraft:killed_by", "minecraft:creeper"), 1, 20)
        val card = BingoCard(entries = List(25) { BingoCardEntry(if (it == 0) "kill" else "die", null, null) },
            objectives = mapOf("kill" to kill, "die" to death), options = BingoCardOptions())
        val team = BingoTeam("red", TextFactoryImpl().literal("red"), state = TeamState.Playing(card.id))
        assertEquals(setOf(net.minecraft.world.entity.EntityTypes.DROWNED), cursorBoard(card, team).hunts.keys.toSet())
        card.options.isHiddenItemsMode = true
        assertTrue(cursorBoard(card, team).hunts.isEmpty())
        kill.teamsSeen.add(team.key)
        assertEquals(1, cursorBoard(card, team).hunts.size)
        card.options.isLockoutMode = true
        val rival = BingoTeam("blue", TextFactoryImpl().literal("blue"), state = TeamState.Playing(card.id))
        kill.teamsAchieved[rival.key] = Instant.EPOCH
        assertTrue(cursorBoard(card, team).hunts.isEmpty())
    }

    @Test fun `concrete needs the right powder and an accessible mixing site`() {
        val planner = CursorPlanner(recipes())
        val red = Items.CONCRETE.red()
        val powder = Items.CONCRETE_POWDER.red()
        val site = Supply(red, 42, 16, spend = mapOf(powder to 1))
        fun mix(item: Item, sites: List<Supply>) = planner.assign(listOf(ItemStack(item)),
            0, mapOf(red to 1), sites, emptyList(), 5)
        assertTrue(mix(powder, emptyList()).isEmpty())
        assertTrue(mix(Items.CONCRETE_POWDER.blue(), listOf(site)).isEmpty())
        assertEquals(mapOf(powder to 1), mix(powder, listOf(site)).single().fees)
    }

    @Test fun `natural resources and mob loot cover common bingo ingredients`() {
        assertSame(Items.KELP, CursorSurvey.resource(Blocks.KELP_PLANT.defaultBlockState()))
        assertSame(Items.KELP, CursorSurvey.resource(Blocks.KELP.defaultBlockState()))
        assertSame(Items.TUFF, CursorSurvey.resource(Blocks.TUFF.defaultBlockState()))
        assertSame(Items.GLOWSTONE_DUST, CursorSurvey.resource(Blocks.GLOWSTONE.defaultBlockState()))
        assertSame(Items.SNOWBALL, CursorSurvey.resource(Blocks.SNOW_BLOCK.defaultBlockState()))
        assertTrue(Items.COD in CursorActions.prey(net.minecraft.world.entity.EntityTypes.COD))
        assertTrue(Items.SALMON in CursorActions.prey(net.minecraft.world.entity.EntityTypes.SALMON))
        assertTrue(Items.MUTTON in CursorActions.prey(net.minecraft.world.entity.EntityTypes.SHEEP))
    }

    @Test fun `equipment recycling cannot crowd out ordinary nugget recipes`() {
        val recycle = SmeltingRecipe(Recipe.CommonInfo(true),
            AbstractCookingRecipe.CookingBookInfo(CookingBookCategory.MISC, ""),
            Ingredient.of(Items.IRON_PICKAXE), ItemStackTemplate(Items.IRON_NUGGET), 0.1f, 200)
        assertNull(CursorRecipes(sequenceOf(recycle)).byOutput[Items.IRON_NUGGET])
        assertTrue(recipes().byOutput.getValue(Items.IRON_NUGGET).any { !it.cooking && it.outputCount == 9 })
    }

    @Test fun `apple collection only considers decaying leaves`() {
        val leaves = Blocks.OAK_LEAVES.defaultBlockState()
        val persistent = net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT
        val distance = net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE
        assertFalse(CursorSurvey.decaying(leaves.setValue(persistent, true)))
        assertFalse(CursorSurvey.decaying(leaves.setValue(distance, 1)))
        assertTrue(CursorSurvey.decaying(leaves.setValue(persistent, false).setValue(distance, 7)))
        assertFalse(CursorSurvey.decaying(Blocks.OAK_LOG.defaultBlockState()))
    }

    @Test fun `all copper transitions respect the vanilla chain with no overproduction`() {
        val planner = CursorPlanner(CursorRecipes(emptySequence()))
        val steps = net.minecraft.world.level.block.WeatheringCopper.NEXT_BY_BLOCK.get()
        assertEquals(45, steps.size)
        for ((base, result) in steps) {
            val src = base.asItem()
            val dest = result.asItem()
            val goals = mapOf(dest to 1)
            val inventory = listOf(ItemStack(src, 2), ItemStack.EMPTY)
            val job = planner.assign(inventory, 0, goals, emptyList(), emptyList(), 5).single()
            val formula = assertNotNull(job.make)
            assertTrue(formula.oxidation)
            assertEquals(400, formula.duration)
            assertEquals(mapOf(src to 1), job.fees)
            assertTrue(planner.assign(inventory, 0, goals, emptyList(), listOf(job), 4).isEmpty())
            val done = assertNotNull(formula.prepare(inventory, 0, goals, null, job.inputs))
            assertEquals(1, done.stacks[0].count)
            assertEquals(dest, done.stacks[1].item)
            assertEquals(1, done.stacks[1].count)
            assertEquals(2, inventory.first().count)
            assertNull(formula.prepare(listOf(ItemStack.EMPTY), 0, goals, null, job.inputs))
            assertNull(formula.prepare(inventory, 0, goals + (src to 2), null, job.inputs))
        }
    }

    @Test fun `weathering cannot remove wax consume marked stacks or skip stages`() {
        val planner = CursorPlanner(CursorRecipes(emptySequence()))
        val goals = mapOf(Items.COPPER_BLOCK.weathering().oxidized() to 1)
        fun plan(vararg inv: ItemStack) = planner.assign(inv.toList(), 0, goals, emptyList(), emptyList(), 5)
        val named = ItemStack(Items.COPPER_BLOCK.weathering().unaffected())
        named.set(DataComponents.CUSTOM_NAME, Component.literal("收藏"))
        assertTrue(plan(named, ItemStack(Items.COPPER_BLOCK.waxed().unaffected())).isEmpty())
        val start = ItemStack(Items.COPPER_BLOCK.weathering().unaffected())
        val job = plan(start).single()
        assertEquals(Items.COPPER_BLOCK.weathering().exposed(), job.item)
        assertTrue(planner.assign(listOf(start), 0, goals, emptyList(), listOf(job), 4).isEmpty())
        val almost = ItemStack(Items.COPPER_BLOCK.weathering().weathered())
        assertEquals(mapOf(Items.COPPER_BLOCK.weathering().weathered() to 1), plan(start, almost).single().fees)
        assertNull(job.make!!.prepare(listOf(ItemStack(Items.COPPER_BLOCK.weathering().unaffected(), 2)), 0, goals, null, job.inputs))
        assertTrue(planner.assign(listOf(almost), 0, mapOf(Items.COPPER_BLOCK.weathering().unaffected() to 1), emptyList(), emptyList(), 5).isEmpty())
    }

    private fun offer(map: ItemStack, price: Int = 8) =
        MerchantOffer(ItemCost(Items.EMERALD, price), Optional.of(ItemCost(Items.COMPASS)), map, 3, 5, 0.05f)

    @Test fun `cartographer trade uses exact price and preserves real map data and protected items`() {
        val item = Items.DESERT_VILLAGE_MAP
        val map = ItemStack(item).apply { set(DataComponents.MAP_ID, MapId(71)) }
        val trade = offer(map)
        val price = mapOf(Items.EMERALD to 8, Items.COMPASS to 1)
        val inv = listOf(ItemStack(Items.EMERALD, 6), ItemStack(Items.EMERALD, 4), ItemStack(Items.COMPASS))
        val next = assertNotNull(CursorCartography.prepare(inv, mapOf(Items.EMERALD to 2), trade, item, price))
        assertEquals(2, next[0].count)
        assertEquals(MapId(71), next.single { it.item === item }.get(DataComponents.MAP_ID))
        assertTrue(next.none { it.item === Items.COMPASS })
        assertEquals(6, inv[0].count)
        assertEquals(0, trade.uses)
        assertNull(CursorCartography.prepare(inv, mapOf(Items.EMERALD to 3), trade, item, price))
        assertNull(CursorCartography.prepare(inv, mapOf(Items.COMPASS to 1), trade, item, price))
        inv.last().set(DataComponents.CUSTOM_NAME, Component.literal("收藏"))
        assertNull(CursorCartography.prepare(inv, emptyMap(), trade, item, price))
    }

    @Test fun `invalid sold out changed price and full inventory never settle a trade`() {
        val item = Items.SWAMP_HUT_MAP
        val map = ItemStack(item).apply { set(DataComponents.MAP_ID, MapId(7)) }
        val trade = offer(map)
        val quote = assertNotNull(CursorCartography.price(trade, item))
        val inv = listOf(ItemStack(Items.EMERALD, 12), ItemStack(Items.COMPASS, 3))
        assertNull(CursorCartography.prepare(inv, emptyMap(), trade, item, quote))
        assertNull(CursorCartography.price(offer(ItemStack(item)), item))
        assertNull(CursorCartography.price(trade, Items.PLAINS_VILLAGE_MAP))
        assertNull(CursorCartography.price(offer(ItemStack(Items.APPLE)), Items.APPLE))
        trade.addToSpecialPriceDiff(1)
        assertNull(CursorCartography.prepare(inv + ItemStack.EMPTY, emptyMap(), trade, item, quote))
        trade.resetSpecialPriceDiff()
        trade.setToOutOfStock()
        assertNull(CursorCartography.price(trade, item))
        assertEquals(listOf(12, 3), inv.map { it.count })
    }

    @Test fun `an affordable map justifies a compass but missing or reserved emeralds do not`() {
        val compass = ShapelessRecipe(Recipe.CommonInfo(true),
            CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, ""), ItemStackTemplate(Items.COMPASS),
            List(4) { Ingredient.of(Items.IRON_INGOT) } + Ingredient.of(Items.REDSTONE))
        val planner = CursorPlanner(CursorRecipes(sequenceOf(compass)))
        val fee = mapOf(Items.EMERALD to 8, Items.COMPASS to 1)
        val offer = Supply(Items.SWAMP_HUT_MAP, 1, 150, spend = fee)
        val inv = listOf(ItemStack(Items.IRON_INGOT, 4), ItemStack(Items.REDSTONE), ItemStack(Items.EMERALD, 8))
        val goals = mapOf(Items.SWAMP_HUT_MAP to 1)
        assertSame(Items.COMPASS, planner.assign(inv, 0, goals, listOf(offer), emptyList(), 5).single().item)
        assertTrue(planner.assign(inv, 0, goals + (Items.EMERALD to 1), listOf(offer), emptyList(), 5).isEmpty())
        assertTrue(planner.assign(inv.dropLast(1), 0, goals, listOf(offer), emptyList(), 5).isEmpty())
        assertTrue(planner.assign(inv, 0, goals, emptyList(), emptyList(), 5).isEmpty())
        val loose = Supply(Items.SWAMP_HUT_MAP, 2, -60, pickup = true)
        val free = planner.assign(inv + ItemStack(Items.COMPASS), 0, goals, listOf(offer, loose), emptyList(), 5)
        assertEquals(loose, free.single().supply)
        assertTrue(free.single().fees.isEmpty())
    }

    @Test fun `silk routes include only eligible block products`() {
        for (block in listOf(Blocks.DIAMOND_ORE, Blocks.IRON_ORE, Blocks.PODZOL, Blocks.TURTLE_EGG,
            Blocks.BROWN_MUSHROOM_BLOCK, Blocks.MUSHROOM_STEM)) {
            assertTrue(CursorSurvey.silkProduct(block.defaultBlockState()))
        }
        assertNull(CursorSurvey.resource(Blocks.TURTLE_EGG.defaultBlockState()))
        assertFalse(CursorSurvey.silkProduct(Blocks.CHEST.defaultBlockState()))
    }

    @Test fun `gravel retries share a single supply leave reserves and never drop overflowing flint`() {
        val gravel = listOf(ItemStack(Items.GRAVEL, 2), ItemStack.EMPTY)
        assertNull(CursorGravel.exchange(gravel.take(1), emptyMap()))
        assertNull(CursorGravel.exchange(gravel, mapOf(Items.GRAVEL to 2)))
        val next = assertNotNull(CursorGravel.exchange(gravel, mapOf(Items.GRAVEL to 1)))
        assertEquals(1, next[0].count)
        assertSame(Items.FLINT, next[1].item)
        assertEquals(2, gravel[0].count)
        val sift = Supply(Items.FLINT, 1, -12, spend = mapOf(Items.GRAVEL to 1))
        val planner = CursorPlanner(CursorRecipes(emptySequence()))
        val goal = mapOf(Items.FLINT to 2)
        assertEquals(1, planner.assign(gravel, 0, goal, listOf(sift), emptyList(), 5).size)
        val fromDrop = listOf(sift, Supply(Items.GRAVEL, 2, 1, pickup = true))
        assertSame(Items.GRAVEL, planner.assign(emptyList(), 0, goal, fromDrop, emptyList(), 5).single().item)
        gravel[0].set(DataComponents.CUSTOM_NAME, Component.literal("保留"))
        assertNull(CursorGravel.exchange(gravel, emptyMap()))
    }

    @Test fun `statue pose survives scraping and oxidation but custom data and wax are protected`() {
        val line = Items.COPPER_GOLEM_STATUE.weathering()
        val pose = net.minecraft.world.item.component.BlockItemStateProperties(mapOf("copper_golem_pose" to "sitting"))
        val worn = ItemStack(line.oxidized()).apply { set(DataComponents.BLOCK_STATE, pose) }
        val src = listOf(worn, ItemStack.EMPTY)
        assertTrue(CursorStatues.poseOnly(worn))
        assertNull(CursorStatues.prepare(src, mapOf(line.oxidized() to 1), line.oxidized(), line.unaffected()))
        val scraped = assertNotNull(CursorStatues.prepare(src, emptyMap(), line.oxidized(), line.unaffected()))
        assertSame(line.weathered(), scraped.first().item)
        assertEquals(pose, scraped.first().get(DataComponents.BLOCK_STATE))
        assertSame(line.oxidized(), worn.item)
        val planner = CursorPlanner(CursorRecipes(emptySequence()))
        val goals = mapOf(line.oxidized() to 1)
        val step = assertNotNull(planner.assign(scraped, 0, goals, emptyList(), emptyList(), 5).single().make)
        val restored = assertNotNull(step.prepare(scraped, 0, goals, null))
        assertEquals(pose, restored.stacks.first().get(DataComponents.BLOCK_STATE))
        assertSame(line.oxidized(), restored.stacks.first().item)
        assertNull(CursorStatues.next(Items.COPPER_GOLEM_STATUE.waxed().oxidized(), line.unaffected()))
        assertNull(CursorStatues.next(Items.COPPER_BLOCK.weathering().oxidized(), line.unaffected()))
        worn.set(DataComponents.CUSTOM_NAME, Component.literal("纪念"))
        assertNull(CursorStatues.prepare(src, emptyMap(), line.oxidized(), line.unaffected()))
    }

    @Test fun `one statue is processed at a time with no conversion cycles`() {
        val stages = CursorStatues.stages
        for (i in stages.indices) for (j in stages.indices) {
            assertEquals(if (i > j) stages[i - 1] else null, CursorStatues.next(stages[i], stages[j]))
        }
        val stacked = ItemStack(stages.last(), 2)
        assertNull(CursorStatues.prepare(listOf(stacked), emptyMap(), stages.last(), stages.first()))
        assertEquals(2, stacked.count)
    }

    @Test fun `planting is only requested for a visible unfinished seed advancement`() {
        val id = "minecraft:husbandry/plant_seed"
        val seed = BingoObjective.AdvancementEntry("seed", ObjectiveData.Advancement(id), id)
        val card = BingoCard(entries = List(25) { BingoCardEntry("seed", null, null) },
            objectives = mapOf("seed" to seed), options = BingoCardOptions())
        val us = BingoTeam("red", TextFactoryImpl().literal("red"), state = TeamState.Playing(card.id))
        card.options.isHiddenItemsMode = true
        assertFalse(cursorBoard(card, us).plantSeed)
        seed.teamsSeen.add(us.key)
        assertTrue(cursorBoard(card, us).plantSeed)
        seed.teamsAchieved[us.key] = Instant.EPOCH
        assertFalse(cursorBoard(card, us).plantSeed)
    }

    @Test fun `other block state data never grants access to a statue or a container`() {
        val props = net.minecraft.world.item.component.BlockItemStateProperties(mapOf("other" to "value"))
        val statue = ItemStack(Items.COPPER_GOLEM_STATUE.weathering().unaffected())
        statue.set(DataComponents.BLOCK_STATE, props)
        assertFalse(CursorStatues.poseOnly(statue))
        val chest = ItemStack(Items.CHEST)
        chest.set(DataComponents.BLOCK_STATE,
            net.minecraft.world.item.component.BlockItemStateProperties(mapOf("copper_golem_pose" to "sitting")))
        val inv = listOf(statue, chest)
        assertTrue(CursorRecipes.available(inv, emptyMap(), allowPose = true).all { it == 0 })
    }
}
