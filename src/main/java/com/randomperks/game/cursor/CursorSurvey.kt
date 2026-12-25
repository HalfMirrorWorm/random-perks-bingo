package com.randomperks.game.cursor

import com.randomperks.game.EquivalentTools
import com.randomperks.game.MiningProducts
import com.randomperks.game.GardenService
import com.randomperks.perk.content.DelverPerks
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.state.PerkStateManager
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.tags.ItemTags
import net.minecraft.world.level.block.CropBlock
import com.randomperks.game.PerkBoostQuery
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.BlockTags
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import kotlin.math.ceil

/** 每次扫描最多读一个已加载的非空区段；每种资源只缓存少量位置，不持有区块引用。 */
internal class CursorSurvey {
    private var origin = BlockPos.ZERO
    private var sections = emptyList<BlockPos>().iterator()
    private val found = mutableMapOf<BlockState, MutableList<BlockPos>>()
    private val woodPick = ItemStack(Items.WOODEN_PICKAXE)
    private val stonePick = ItemStack(Items.STONE_PICKAXE)
    private val ironPick = ItemStack(Items.IRON_PICKAXE)
    private val stripped = mutableMapOf<BlockPos, Pair<BlockState, Long>>()
    fun rememberStripped(pos: BlockPos, state: BlockState, now: Long) {
        stripped[pos] = state to (now + 200)
        // 去皮改变方块状态，直接更新此点，不必等下一轮区段扫描。
        val sites = found.getOrPut(state) { mutableListOf() }
        if (pos !in sites) sites.add(pos)
    }
    private val products = mutableMapOf<Item, Item>()
    private val recent = arrayOfNulls<Pair<BlockPos, Long>>(CursorFlight.COUNT)

    fun scan(player: ServerPlayer) {
        val level = player.level()
        if (!sections.hasNext() || player.blockPosition().distSqr(origin) > 144.0) {
            origin = player.blockPosition()
            found.entries.removeIf { (_, sites) ->
                sites.removeIf { it.distToCenterSqr(player.position()) > RANGE_SQR }
                sites.isEmpty()
            }
            sections = buildList {
                for (x in (origin.x - RANGE shr 4)..(origin.x + RANGE shr 4))
                    for (z in (origin.z - RANGE shr 4)..(origin.z + RANGE shr 4))
                        for (y in (origin.y - RANGE shr 4)..(origin.y + RANGE shr 4)) {
                            val base = BlockPos(x shl 4, y shl 4, z shl 4)
                            if (level.isInsideBuildHeight(base)) add(base)
                        }
            }.sortedBy { it.offset(8, 8, 8).distSqr(origin) }.iterator()
        }
        repeat(5) {
            if (!sections.hasNext()) return
            val base = sections.next()
            if (scanSection(player, base)) return
        }
    }

    /** 轮流实查巡查指针经过的区段，和全范围扫描共享缓存，不加载新区块。 */
    fun patrol(player: ServerPlayer, index: Int) {
        val pos = BlockPos.containing(player.position().add(CursorPatrol.offset(index, player.level().gameTime.toDouble())))
        if (!player.level().isInsideBuildHeight(pos)) return
        val base = BlockPos(pos.x and -16, pos.y and -16, pos.z and -16)
        // 相邻指针在同一区段相遇时，五个游戏刻内只额外检查一次。
        val now = player.level().gameTime
        if (recent.any { it != null && it.first == base && now - it.second < CursorFlight.COUNT }) return
        recent[index] = base to now
        scanSection(player, base)
    }

    private fun scanSection(player: ServerPlayer, base: BlockPos): Boolean {
        val level = player.level()
        val chunk = level.chunkSource.getChunkNow(base.x shr 4, base.z shr 4) ?: return false
        val section = chunk.getSection(level.getSectionIndex(base.y))
        if (section.hasOnlyAir()) return false
        for ((state, offsets) in CursorSections.read(level, base, section)) {
            val logs = state.`is`(BlockTags.LOGS)
            val sites = found.getOrPut(state) { mutableListOf() }
            sites.sortBy { it.distToCenterSqr(player.position()) }
            for (i in offsets) {
                val x = base.x + (i and 15)
                val y = base.y + (i shr 8)
                val z = base.z + (i shr 4 and 15)
                val distance = player.distanceToSqr(x + 0.5, y + 0.5, z + 0.5)
                if (distance > RANGE_SQR || sites.size >= 10 && distance >= sites.last().distToCenterSqr(player.position())) continue
                val pos = BlockPos(x, y, z)
                if (pos in sites) continue
                // 先过滤建筑木料，再选最近的十个位置，避免木屋把真正的树全部挤出候选。
                if (logs && pos !in stripped && !CursorTrees.natural(level, pos, state)) continue
                sites.add(pos)
                sites.sortBy { it.distToCenterSqr(player.position()) }
                if (sites.size > 10) sites.removeAt(10)
            }
        }
        return true
    }

    enum class Use { MINE, SILK, SMELT, SLICE, CUT, WATER, LAVA, BOTTLE, STRIP, GROW, TILL, PLANT, BRUSH, BERRIES, CARVE, POWDER, HARDEN }
    data class Site(val pos: BlockPos, val state: BlockState, val tool: Item, val ticks: Int, val use: Use) {
        // 原版每刷几次都会更新 DUSTED 属性，仍然是同一个可疑方块。
        fun matches(current: BlockState) = current === state || use == Use.BRUSH && current.block === state.block
    }

    /** 种植进度只借用空耕地，不改造地形，也不覆盖已有作物。 */
    fun farmland(p: ServerPlayer, ignored: Set<Any> = emptySet()): BlockPos? {
        val level = p.level()
        return found.asSequence().filter { it.key.block === Blocks.FARMLAND }.flatMap { it.value.asSequence() }
            .filter { pos -> pos !in ignored && accessible(p, pos) && level.getBlockState(pos).block === Blocks.FARMLAND &&
                level.getBlockState(pos.above()).isAir && p.mayInteract(level, pos.above()) }
            .minByOrNull { it.distToCenterSqr(p.position()) }
    }

    fun candidates(player: ServerPlayer, ignored: Set<Any>, tools: List<ItemStack>, missingTools: MutableMap<Item, Item>, emit: (Item, Site) -> Unit) {
        if (!player.mayBuild()) return
        val perks = PerkStateManager.get(player.uuid) ?: return
        val equivalent = EquivalentTools.enabled(player)
        val level = player.level()
        stripped.entries.removeIf { (pos, seen) ->
            seen.second < level.gameTime || !level.hasChunk(pos.x shr 4, pos.z shr 4) ||
                level.getBlockState(pos) !== seen.first
        }
        val fine = perks.hasPerk(DelverPerks.FineTouch.id)
        val smelt = perks.hasPerk(DelverPerks.AutoSmelt.id)
        val shears = tools.any { it.`is`(Items.SHEARS) }
        val axe = tools.firstOrNull { it.`is`(ItemTags.AXES) }
        val sword = tools.firstOrNull { it.`is`(ItemTags.SWORDS) }
        val hoe = tools.firstOrNull { it.`is`(ItemTags.HOES) }
        val powder = tools.any { it.`is`(Items.BONE_MEAL) }
        val brush = tools.any { it.`is`(Items.BRUSH) }
        for ((state, positions) in found) {
            val block = state.block
            val drop = resource(state)
            val normal = drop?.let { tool(tools, state, it, equivalent) }
            val precise = silkProduct(state, drop)
            val silk = if (precise && (fine || tools.any { MiningProducts.silk(it) })) {
                tool(tools.filter { MiningProducts.silk(it) || fine && it.has(net.minecraft.core.component.DataComponents.TOOL) },
                    state, block.asItem(), equivalent)
            } else null
            positions.removeIf { pos -> !level.hasChunk(pos.x shr 4, pos.z shr 4) ||
                level.getBlockState(pos) !== state || pos.distToCenterSqr(player.position()) > RANGE_SQR ||
                state.`is`(BlockTags.LOGS) && pos !in stripped && !CursorTrees.natural(level, pos, state) }
            val needNormal = drop != null && normal == null && state.requiresCorrectToolForDrops()
            val needSilk = fine && precise && silk == null
            if ((needNormal || needSilk) && positions.any { it !in ignored && accessible(player, it) }) {
                val required = when {
                    block === Blocks.SNOW || block === Blocks.SNOW_BLOCK -> Items.WOODEN_SHOVEL
                    !state.requiresCorrectToolForDrops() -> when (block) {
                        Blocks.PODZOL, Blocks.GRASS_BLOCK, Blocks.CLAY, Blocks.MYCELIUM -> Items.WOODEN_SHOVEL
                        else -> Items.WOODEN_AXE
                    }
                    woodPick.isCorrectToolForDrops(state) -> Items.WOODEN_PICKAXE
                    stonePick.isCorrectToolForDrops(state) -> Items.STONE_PICKAXE
                    ironPick.isCorrectToolForDrops(state) -> Items.IRON_PICKAXE
                    else -> null
                }
                if (needSilk && required != null) missingTools[block.asItem()] = required
                if (needNormal && required != null) {
                    missingTools[drop] = required
                    if (smelt) {
                        val product = products.getOrPut(drop) { MiningProducts.product(level, drop) ?: Items.AIR }
                        if (product !== Items.AIR) missingTools[product] = required
                    }
                }
            }
            for (pos in positions) {
                if (pos in ignored || !accessible(player, pos)) continue
                fun offer(item: Item?, use: Use, using: Item, ticks: Int = 8) {
                    if (item != null && item !== Items.AIR) emit(item, Site(pos, state, using, ticks, use))
                }
                val hardness = state.getDestroySpeed(level, pos)
                if (hardness < 0) continue
                fun time(stack: ItemStack) = ceil(30.0 * hardness /
                    EquivalentTools.speed(stack, state, equivalent).coerceAtLeast(0.1f)).toInt().coerceAtLeast(4)
                if (normal != null) {
                    offer(drop, Use.MINE, normal.item, time(normal))
                    if (smelt && !MiningProducts.silk(normal))
                        offer(products.getOrPut(drop) { MiningProducts.product(level, drop) ?: Items.AIR },
                            Use.SMELT, normal.item, time(normal))
                }
                if (silk != null && !silk.isEmpty) offer(block.asItem(), Use.SILK, silk.item, time(silk))
                val clipped = when (block) {
                    Blocks.TALL_GRASS -> Items.SHORT_GRASS
                    Blocks.LARGE_FERN -> Items.FERN
                    Blocks.TALL_SEAGRASS -> Items.SEAGRASS
                    Blocks.SHORT_GRASS, Blocks.FERN, Blocks.SEAGRASS, Blocks.GLOW_LICHEN,
                    Blocks.VINE, Blocks.NETHER_SPROUTS -> block.asItem()
                    else -> if (state.`is`(BlockTags.LEAVES)) block.asItem() else null
                }
                if (clipped != null) {
                    if (shears) offer(clipped, Use.MINE, Items.SHEARS)
                    else if (silk == null) missingTools[clipped] = Items.SHEARS
                }
                if (block === Blocks.PUMPKIN) {
                    if (shears) offer(Items.CARVED_PUMPKIN, Use.CARVE, Items.SHEARS)
                    else missingTools[Items.CARVED_PUMPKIN] = Items.SHEARS
                }
                if (block === Blocks.GRAVEL && normal != null && !MiningProducts.silk(normal))
                    offer(Items.FLINT, Use.MINE, normal.item, time(normal))
                if (block === Blocks.SHORT_GRASS || block === Blocks.TALL_GRASS)
                    offer(Items.WHEAT_SEEDS, Use.MINE, Items.AIR)
                if (block === Blocks.WHEAT && (block as CropBlock).isMaxAge(state))
                    offer(Items.WHEAT_SEEDS, Use.MINE, Items.AIR)
                if (block === Blocks.BEETROOTS && (block as CropBlock).isMaxAge(state))
                    offer(Items.BEETROOT_SEEDS, Use.MINE, Items.AIR)
                if (block === Blocks.COBWEB && sword != null) offer(Items.STRING, Use.MINE, sword.item)
                if (shears && perks.hasPerk(HarvestPerks.Cuttings.id))
                    offer(GardenService.sapling(block), Use.CUT, Items.SHEARS)
                if (sword != null && GardenService.fruit(block) != null && perks.hasPerk(HarvestPerks.FruitNinja.id) &&
                    !com.randomperks.game.ResourceLimits.placedFruit(level, pos))
                    offer(GardenService.fruit(block), Use.SLICE, sword.item, time(sword))
                if (state.`is`(BlockTags.LOGS) && pos !in stripped) {
                    val id = BuiltInRegistries.BLOCK.getKey(block)
                    val bark = BuiltInRegistries.ITEM.getOptional(Identifier.fromNamespaceAndPath(id.namespace,
                        "stripped_" + id.path)).orElse(null)
                    if (bark != null) {
                        if (axe == null) missingTools[bark] = Items.WOODEN_AXE
                        else offer(bark, Use.STRIP, axe.item)
                    }
                }
                if (decaying(state)) {
                    // 仅尝试原本即将自然消失的叶子，产物取决于真实掉落。
                    if (block === Blocks.OAK_LEAVES || block === Blocks.DARK_OAK_LEAVES)
                        offer(Items.APPLE, Use.MINE, Items.AIR, 12)
                    if (!shears || !perks.hasPerk(HarvestPerks.Cuttings.id))
                        offer(GardenService.sapling(block), Use.MINE, Items.AIR, 12)
                }
                when {
                    block === Blocks.POWDER_SNOW -> offer(Items.POWDER_SNOW_BUCKET, Use.POWDER, Items.BUCKET)
                    block === Blocks.SWEET_BERRY_BUSH && state.getValue(BlockStateProperties.AGE_3) >= 2 ->
                        offer(Items.SWEET_BERRIES, Use.BERRIES, Items.AIR)
                    (block === Blocks.CAVE_VINES || block === Blocks.CAVE_VINES_PLANT) &&
                        state.getValue(BlockStateProperties.BERRIES) -> offer(Items.GLOW_BERRIES, Use.BERRIES, Items.AIR)
                    block === Blocks.WATER && state.fluidState.isSource -> {
                        offer(Items.WATER_BUCKET, Use.WATER, Items.BUCKET)
                        offer(Items.POTION, Use.BOTTLE, Items.GLASS_BOTTLE)
                    }
                    block === Blocks.LAVA && state.fluidState.isSource -> offer(Items.LAVA_BUCKET, Use.LAVA, Items.BUCKET)
                    block is CropBlock && !block.isMaxAge(state) && powder ->
                        offer(crop(block), Use.GROW, Items.BONE_MEAL)
                    (block === Blocks.DIRT || block === Blocks.GRASS_BLOCK || block === Blocks.FARMLAND) &&
                        level.getBlockState(pos.above()).isAir && powder -> {
                        for ((seed, output) in crops) if (tools.any { it.item === seed }) {
                            if (block === Blocks.FARMLAND) offer(output, Use.PLANT, seed, 24)
                            else if (hoe != null) offer(output, Use.TILL, hoe.item, 36)
                        }
                    }
                    brush && (block === Blocks.SUSPICIOUS_SAND || block === Blocks.SUSPICIOUS_GRAVEL) ->
                        offer(Items.BRUSH, Use.BRUSH, Items.BRUSH, 105)
                }
            }
        }
    }

    fun mine(player: ServerPlayer, site: Site, item: Item, tool: ItemStack): Boolean {
        val level = player.level()
        val pos = site.pos
        if (!accessible(player, pos) || level.getBlockState(pos) !== site.state) return false
        val state = site.state
        if (tool.item !== site.tool || !tool.canDestroyBlock(state, level, pos, player) ||
            state.requiresCorrectToolForDrops() && !EquivalentTools.correct(tool, state, EquivalentTools.enabled(player))) return false
        if (site.use == Use.SILK && !MiningProducts.silk(tool) &&
            PerkStateManager.get(player.uuid)?.hasPerk(DelverPerks.FineTouch.id) != true) return false
        if (site.use != Use.SILK && state.block.asItem() !== item && MiningProducts.silk(tool)) return false
        if (!PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, null)) {
            PlayerBlockBreakEvents.CANCELED.invoker().onBlockBreakCanceled(level, player, pos, state, null)
            return false
        }
        if (level.getBlockState(pos) !== state) return false
        val before = if (site.use == Use.SILK) MiningProducts.precise(player, tool) else tool.copy()
        val removed = state.block.playerWillDestroy(level, pos, state, player)
        if (!level.removeBlock(pos, false)) return false
        state.block.destroy(level, pos, removed)
        tool.mineBlock(level, state, pos, player)
        // 仅在任务要求成品时启用冶炼，不受玩家当前潜行状态影响。
        breakingFor = player
        smelting = site.use == Use.SMELT
        try {
            state.block.playerDestroy(level, player, pos, state, null, before)
            PlayerBlockBreakEvents.AFTER.invoker().afterBlockBreak(level, player, pos, state, null)
        } finally {
            smelting = false
            breakingFor = null
        }
        found[state]?.remove(pos)
        return true
    }

    companion object {
        var breakingFor: ServerPlayer? = null
            private set
        const val RANGE = 32
        const val RANGE_SQR = 1024.0

        var smelting = false
            private set
        val crops by lazy { mapOf(Items.WHEAT_SEEDS to Items.WHEAT, Items.BEETROOT_SEEDS to Items.BEETROOT,
            Items.CARROT to Items.CARROT, Items.POTATO to Items.POTATO) }
        fun crop(block: net.minecraft.world.level.block.Block) = when (block) {
            Blocks.WHEAT -> Items.WHEAT
            Blocks.BEETROOTS -> Items.BEETROOT
            Blocks.CARROTS -> Items.CARROT
            Blocks.POTATOES -> Items.POTATO
            else -> null
        }
        internal fun decaying(state: BlockState) = state.block is net.minecraft.world.level.block.LeavesBlock &&
            !state.getValue(BlockStateProperties.PERSISTENT) && state.getValue(BlockStateProperties.DISTANCE) == 7

        internal fun silkProduct(state: BlockState, drop: Item? = resource(state)): Boolean {
            val block = state.block
            return block.asItem() !== drop && drop != null && state.requiresCorrectToolForDrops() ||
                state.`is`(BlockTags.LEAVES) || block === Blocks.CLAY || block === Blocks.GRASS_BLOCK ||
                block === Blocks.MELON || block === Blocks.VINE || block === Blocks.GLOWSTONE ||
                block === Blocks.PODZOL || block === Blocks.MYCELIUM || block === Blocks.TURTLE_EGG ||
                block === Blocks.BROWN_MUSHROOM_BLOCK || block === Blocks.RED_MUSHROOM_BLOCK ||
                block === Blocks.MUSHROOM_STEM
        }

        private val interactive by lazy { setOf(Blocks.TURTLE_EGG, Blocks.SHORT_GRASS, Blocks.TALL_GRASS, Blocks.FERN, Blocks.LARGE_FERN,
            Blocks.SEAGRASS, Blocks.TALL_SEAGRASS, Blocks.GLOW_LICHEN, Blocks.NETHER_SPROUTS, Blocks.SWEET_BERRY_BUSH,
            Blocks.CAVE_VINES, Blocks.CAVE_VINES_PLANT, Blocks.POWDER_SNOW, Blocks.MUSHROOM_STEM) }
        fun relevant(state: BlockState) = state.block in interactive || resource(state) != null || state.`is`(BlockTags.LEAVES) ||
            state.block is CropBlock || state.block === Blocks.COBWEB || state.block === Blocks.VINE ||
            state.block === Blocks.SUSPICIOUS_SAND || state.block === Blocks.SUSPICIOUS_GRAVEL ||
            state.block === Blocks.FARMLAND || state.block === Blocks.WATER || state.block === Blocks.LAVA

        fun accessible(player: ServerPlayer, pos: BlockPos): Boolean {
            val level = player.level()
            return player.mayBuild() && pos.distToCenterSqr(player.position()) <= RANGE_SQR &&
                level.hasChunk(pos.x shr 4, pos.z shr 4) && level.worldBorder.isWithinBounds(pos) &&
                level.players().none { it.blockPosition().below() == pos } && player.mayInteract(level, pos)
        }

        internal fun tool(stacks: List<ItemStack>, state: BlockState, item: Item, equivalent: Boolean = false): ItemStack? {
            var best: ItemStack? = if (state.requiresCorrectToolForDrops() || state.block.asItem() === item && resource(state) !== item) null else ItemStack.EMPTY
            for (stack in stacks) {
                if (stack.isEmpty || !stack.has(net.minecraft.core.component.DataComponents.TOOL)) continue
                if (state.requiresCorrectToolForDrops() && !EquivalentTools.correct(stack, state, equivalent)) continue
                if (state.block.asItem() !== item && stack.enchantments.keySet().any { it.`is`(Enchantments.SILK_TOUCH) }) continue
                if (best == null || EquivalentTools.speed(stack, state, equivalent) >
                    EquivalentTools.speed(best, state, equivalent)) best = stack
            }
            return best
        }

        /** 仅预测常见自然资源，绝不把箱子、机器等方块实体当作材料。 */
        internal fun resource(state: BlockState): Item? {
            if (state.hasBlockEntity()) return null
            return when (val block = state.block) {
                Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE -> Items.COAL
                Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE -> Items.RAW_IRON
                Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE -> Items.RAW_COPPER
                Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE -> Items.RAW_GOLD
                Blocks.NETHER_GOLD_ORE -> Items.GOLD_NUGGET
                Blocks.NETHER_QUARTZ_ORE -> Items.QUARTZ
                Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE -> Items.DIAMOND
                Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE -> Items.EMERALD
                Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE -> Items.REDSTONE
                Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE -> Items.LAPIS_LAZULI
                Blocks.STONE -> Items.COBBLESTONE
                Blocks.DEEPSLATE -> Items.COBBLED_DEEPSLATE
                Blocks.GRASS_BLOCK, Blocks.MYCELIUM, Blocks.PODZOL -> Items.DIRT
                Blocks.KELP, Blocks.KELP_PLANT -> Items.KELP
                Blocks.GLOWSTONE -> Items.GLOWSTONE_DUST
                Blocks.RED_MUSHROOM_BLOCK -> Items.RED_MUSHROOM
                Blocks.BROWN_MUSHROOM_BLOCK -> Items.BROWN_MUSHROOM
                Blocks.SNOW, Blocks.SNOW_BLOCK -> Items.SNOWBALL
                Blocks.BAMBOO_SAPLING -> Items.BAMBOO
                Blocks.CLAY -> Items.CLAY_BALL
                Blocks.MELON -> Items.MELON_SLICE
                Blocks.WHEAT -> Items.WHEAT.takeIf { PerkBoostQuery.isMatureCrop(state) }
                Blocks.BEETROOTS -> Items.BEETROOT.takeIf { PerkBoostQuery.isMatureCrop(state) }
                Blocks.CARROTS, Blocks.POTATOES, Blocks.NETHER_WART ->
                    block.asItem().takeIf { PerkBoostQuery.isMatureCrop(state) }
                Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL, Blocks.DIRT, Blocks.PUMPKIN, Blocks.CACTUS,
                Blocks.BAMBOO, Blocks.SUGAR_CANE, Blocks.OBSIDIAN, Blocks.ANCIENT_DEBRIS, Blocks.NETHERRACK,
                Blocks.SOUL_SAND, Blocks.ANDESITE, Blocks.GRANITE, Blocks.DIORITE, Blocks.COBBLESTONE,
                Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM, Blocks.TUFF, Blocks.CALCITE, Blocks.DRIPSTONE_BLOCK,
                Blocks.POINTED_DRIPSTONE, Blocks.MOSS_BLOCK, Blocks.MOSS_CARPET, Blocks.MUD, Blocks.ROOTED_DIRT,
                Blocks.BASALT, Blocks.BLACKSTONE, Blocks.SOUL_SOIL, Blocks.MAGMA_BLOCK, Blocks.END_STONE,
                Blocks.CRIMSON_ROOTS, Blocks.WARPED_ROOTS, Blocks.WARPED_FUNGUS, Blocks.CRIMSON_FUNGUS,
                Blocks.LILY_PAD, Blocks.SPORE_BLOSSOM, Blocks.LEAF_LITTER, Blocks.BUSH, Blocks.FIREFLY_BUSH,
                Blocks.PEONY, Blocks.ROSE_BUSH, Blocks.LILAC, Blocks.SUNFLOWER, Blocks.CACTUS_FLOWER,
                Blocks.WILDFLOWERS, Blocks.PINK_PETALS, Blocks.CARVED_PUMPKIN -> block.asItem()
                else -> if (state.`is`(BlockTags.LOGS) || state.`is`(BlockTags.SAPLINGS) || state.`is`(BlockTags.SMALL_FLOWERS) ||
                    state.`is`(BlockTags.WOOL)) block.asItem() else null
            }
        }
    }
}
