package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.effect.PerkEffects
import com.randomperks.perk.PerkContext
import com.randomperks.perk.content.SeekerPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.MapItem
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import net.minecraft.world.level.storage.loot.BuiltInLootTables as Loot
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets
import net.minecraft.world.level.storage.loot.parameters.LootContextParams
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 万能地图与藏宝图共用导航仪的分批结构搜索。只在手持地图时搜索，不强制加载宝箱所在区块。 */
object Exploration {
    private const val KEY = "rp_atlas"
    private const val TREASURE = "buried_treasure"
    private val groups = listOf("village", "abandoned_camp", "ruined_portal", "mineshaft", "shipwreck", "ocean_ruin")
    internal fun group(id: Identifier): String = if (id.namespace == "minecraft")
        groups.firstOrNull { id.path.startsWith(it + "_") } ?: id.path else id.toString()

    private val rewards by lazy { mapOf(
        "village" to Loot.VILLAGE_PLAINS_HOUSE, "abandoned_camp" to Loot.ABANDONED_CAMP_COMMON_CHEST,
        "ruined_portal" to Loot.RUINED_PORTAL, "mineshaft" to Loot.ABANDONED_MINESHAFT,
        "shipwreck" to Loot.SHIPWRECK_TREASURE, "ocean_ruin" to Loot.UNDERWATER_RUIN_BIG,
        "ancient_city" to Loot.ANCIENT_CITY, "bastion_remnant" to Loot.BASTION_TREASURE,
        TREASURE to Loot.BURIED_TREASURE, "desert_pyramid" to Loot.DESERT_PYRAMID,
        "end_city" to Loot.END_CITY_TREASURE, "fortress" to Loot.NETHER_BRIDGE,
        "igloo" to Loot.IGLOO_CHEST, "jungle_pyramid" to Loot.JUNGLE_TEMPLE,
        "mansion" to Loot.WOODLAND_MANSION, "pillager_outpost" to Loot.PILLAGER_OUTPOST,
        "stronghold" to Loot.STRONGHOLD_LIBRARY, "trial_chambers" to Loot.TRIAL_CHAMBERS_ENTRANCE
    ) }

    internal fun fallback(kind: String) = when (kind) {
        "monument" -> listOf(Items.PRISMARINE_SHARD, Items.PRISMARINE_CRYSTALS, Items.WET_SPONGE)
        "nether_fossil" -> listOf(Items.BONE, Items.BONE_BLOCK, Items.BONE_MEAL)
        "swamp_hut" -> listOf(Items.REDSTONE, Items.GLASS_BOTTLE, Items.GLOWSTONE_DUST, Items.SUGAR)
        "trail_ruins" -> listOf(Items.BRICK, Items.EMERALD, Items.CLAY_BALL, Items.GOLD_NUGGET)
        else -> emptyList()
    }

    fun visit(ctx: PerkContext) {
        val p = ctx.player
        if (!PerkTargets.isActive(p)) return
        val level = p.level()
        val manager = level.structureManager()
        val registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
        for (structure in manager.getAllStructuresAt(p.blockPosition()).keys) {
            val id = registry.getKey(structure) ?: continue
            val kind = group(id)
            val key = "adventure:$kind"
            if (key in ctx.state.memory || !manager.getStructureAt(p.blockPosition(), structure).isValid) continue
            val table = when (id.path) {
                "village_desert" -> Loot.VILLAGE_DESERT_HOUSE
                "village_taiga" -> Loot.VILLAGE_TAIGA_HOUSE
                "village_savanna" -> Loot.VILLAGE_SAVANNA_HOUSE
                "village_snowy" -> Loot.VILLAGE_SNOWY_HOUSE
                else -> rewards[kind]
            }
            val reward = if (table == null) {
                val items = fallback(kind)
                if (items.isEmpty()) continue
                ItemStack(items[p.random.nextInt(items.size)])
            } else {
                val params = LootParams.Builder(level).withParameter(LootContextParams.ORIGIN, p.position())
                    .withParameter(LootContextParams.THIS_ENTITY, p).withLuck(p.luck).create(LootContextParamSets.CHEST)
                val rolled = level.getServer().reloadableRegistries().getLootTable(table)
                    .getRandomItems(params, p.random.nextLong()).filterNot { it.isEmpty }
                if (rolled.isEmpty()) continue
                rolled[p.random.nextInt(rolled.size)]
            }
            ctx.state.memory[key] = "1"
            PerkEffects.giveStack(p, reward)
            p.sendSystemMessage(Component.translatable("random-perks-bingo.explore.visit",
                NavigatorService.Target(id, p.blockPosition()).name()), true)
            RecapService.recordTrigger(p, SeekerPerks.Adventurer.id)
        }
    }

    private lateinit var beacon: AttachmentType<BlockPos>
    private val exhausted = mutableMapOf<ServerLevel, MutableSet<ChunkPos>>()
    private val active = mutableMapOf<UUID, Job>()
    private val cooldown = mutableMapOf<UUID, Int>()
    private val choices = mutableMapOf<ServerLevel, List<String>>()
    private val maps = mutableMapOf<ServerLevel, MutableMap<Pair<String, BlockPos>, MapId>>()
    private var turn = 0
    private class Job(val stack: ItemStack, val kind: String, val atlas: Boolean, val route: NavigatorService.Route) {
        var target: NavigatorService.Target? = null
        var retry = 0
    }

    private fun available(level: ServerLevel) = choices.getOrPut(level) {
        val gen = level.chunkSource.generatorState
        val registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
        registry.registryKeySet().filter { it.identifier().namespace == "minecraft" &&
            gen.getPlacementsForStructure(registry.getOrThrow(it)).isNotEmpty() }
            .map { group(it.identifier()) }.distinct().sorted()
    }

    internal fun selected(stack: ItemStack): String? =
        if (!stack.`is`(Items.FILLED_MAP)) null else stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getString(KEY)?.orElse(null)

    internal fun select(stack: ItemStack, kind: String) {
        val data = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: CompoundTag()
        data.putString(KEY, kind)
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data))
        stack.set(DataComponents.CUSTOM_NAME, Component.translatable("random-perks-bingo.perk.seeker_atlas.name")
            .append(" · ").append(Component.translatable("random-perks-bingo.structure.$kind")))
    }

    fun giveAtlas(p: ServerPlayer) {
        val stack = MapItem.create(p.level(), p.blockX, p.blockZ, 1, true, true)
        select(stack, available(p.level()).firstOrNull { it == "village" } ?: available(p.level()).firstOrNull() ?: "village")
        PerkEffects.giveStack(p, stack)
    }

    private fun atlas(p: Player): ItemStack? {
        if (!RiskPerks.has(p, SeekerPerks.Atlas.id)) return null
        return listOf(p.mainHandItem, p.offhandItem).firstOrNull { selected(it) != null }
    }
    fun usingAtlas(p: Player) = atlas(p) != null
    internal fun atlasSelection(p: ServerPlayer) = atlas(p)?.let(::selected)
    internal fun holdingTreasure(p: ServerPlayer) = treasure(p) != null
    internal fun focus(p: ServerPlayer) = active[p.uuid]?.takeIf { it.atlas }?.target

    internal fun cycle(options: List<String>, current: String, forward: Boolean) =
        options[(options.indexOf(current).coerceAtLeast(0) + if (forward) 1 else -1).mod(options.size)]

    fun scroll(p: ServerPlayer, forward: Boolean) {
        if (!p.isShiftKeyDown || !PerkControls.allowed(p)) return
        val stack = atlas(p) ?: return
        val list = available(p.level())
        val now = p.level().getServer().tickCount
        if (list.size < 2 || now < (cooldown[p.uuid] ?: 0)) return
        val kind = cycle(list, selected(stack) ?: return, forward)
        select(stack, kind)
        stack.remove(DataComponents.MAP_DECORATIONS)
        cooldown[p.uuid] = now + 2
        active.remove(p.uuid)
        NavigatorService.focus(p, null)
        p.sendSystemMessage(Component.translatable("random-perks-bingo.explore.track",
            Component.translatable("random-perks-bingo.structure.$kind")), true)
    }

    internal fun marker(stack: ItemStack): BlockPos? {
        val x = stack.get(DataComponents.MAP_DECORATIONS)?.decorations()?.values
            ?.firstOrNull { it.type() == MapDecorationTypes.RED_X } ?: return null
        return BlockPos(floor(x.x()).toInt(), 60, floor(x.z()).toInt())
    }

    private fun treasure(p: Player): ItemStack? {
        if (!RiskPerks.has(p, SeekerPerks.TreasureHunter.id)) return null
        return listOf(p.mainHandItem, p.offhandItem).firstOrNull {
            marker(it) != null && MapItem.getSavedData(it, p.level())?.dimension == p.level().dimension()
        }
    }

    fun visibleBeacon(p: Player): BlockPos? {
        if (!::beacon.isInitialized || !RiskPerks.has(p, SeekerPerks.TreasureHunter.id)) return null
        val at = p.getAttached(beacon) ?: return null
        return at.takeIf { listOf(p.mainHandItem, p.offhandItem).any { stack ->
            marker(stack)?.let { m -> ChunkPos.containing(m) == ChunkPos.containing(at) } == true
        } }
    }

    private fun light(p: ServerPlayer, pos: BlockPos?) {
        if (p.getAttached(beacon) == pos) return
        if (pos == null) p.removeAttached(beacon) else p.setAttached(beacon, pos)
    }

    internal fun opened(level: ServerLevel, pos: BlockPos) {
        exhausted.getOrPut(level) { mutableSetOf() }.add(ChunkPos.containing(pos))
    }

    /** 未加载时用地图红叉估位，已加载时验证真实战利品表并纠正高度，不打开箱子。 */
    private fun check(level: ServerLevel, pos: BlockPos): BlockPos? {
        val key = ChunkPos.containing(pos)
        val spent = exhausted.getOrPut(level) { mutableSetOf() }
        if (key in spent) return null
        val chunk = level.chunkSource.getChunkNow(key.x(), key.z()) ?: return pos
        val chest = chunk.blockEntities.values.filterIsInstance<ChestBlockEntity>()
            .firstOrNull { it.lootTable == Loot.BURIED_TREASURE }
        if (chest != null) return chest.blockPos
        spent.add(key)
        return null
    }

    private fun locate(p: ServerPlayer, stack: ItemStack, kind: String, atlas: Boolean) {
        val level = p.level()
        val old = active[p.uuid]
        val now = level.getServer().tickCount
        if (old != null && old.route.level === level && old.stack === stack && old.kind == kind &&
            old.atlas == atlas && (old.retry == 0 || now < old.retry)) {
            if (old.target?.let { kind == TREASURE && check(level, it.pos) == null } != true) return
        }
        val route = NavigatorService.Route(level, p.blockPosition(), kind) { candidate ->
            group(candidate.id) == kind && (kind != TREASURE || check(level, candidate.pos) != null)
        }
        active[p.uuid] = Job(stack, kind, atlas, route)
        if (atlas) NavigatorService.focus(p, null)
    }

    private val hints = java.util.WeakHashMap<ServerPlayer, BlockPos>()

    /** 只给短距离线索。精确光柱仍然需要手持藏宝图。 */
    private fun hint(p: ServerPlayer) {
        if (!RiskPerks.has(p, SeekerPerks.TreasureHunter.id) || p.tickCount % 40 !in 0..4) return
        val level = p.level()
        val here = p.blockPosition()
        if (hints[p]?.let { it.distSqr(here) < 48 * 48 } == true) return
        for (x in (here.x - 32 shr 4)..(here.x + 32 shr 4)) for (z in (here.z - 32 shr 4)..(here.z + 32 shr 4)) {
            val chunk = level.chunkSource.getChunkNow(x, z) ?: continue
            val chest = chunk.blockEntities.values.filterIsInstance<ChestBlockEntity>().firstOrNull {
                it.lootTable == Loot.BURIED_TREASURE && it.blockPos.distSqr(here) <= 32 * 32
            } ?: continue
            hints[p] = chest.blockPos
            p.sendSystemMessage(Component.translatable("random-perks-bingo.balance.near_treasure"), true)
            return
        }
    }

    private fun update(p: ServerPlayer) {
        val map = atlas(p)
        if (map != null) {
            if (p.level().getServer().tickCount < (cooldown[p.uuid] ?: -10) + 4) return
            val options = available(p.level())
            val kind = selected(map)?.takeIf { it in options } ?: options.firstOrNull()?.also { select(map, it) }
            if (kind != null) locate(p, map, kind, true)
            val target = active[p.uuid]?.target
            light(p, if (kind == TREASURE && target != null && RiskPerks.has(p, SeekerPerks.TreasureHunter.id))
                check(p.level(), target.pos) else null)
            return
        }
        if (active[p.uuid]?.atlas == true) active.remove(p.uuid)
        val treasure = treasure(p)
        if (treasure == null) hint(p)
        val pos = treasure?.let(::marker)?.let { check(p.level(), it) }
        light(p, pos)
        if (treasure != null && pos == null) locate(p, treasure, TREASURE, false)
        else active.remove(p.uuid)
    }

    private fun complete(p: ServerPlayer, job: Job, target: NavigatorService.Target) {
        val level = p.level()
        val goal = if (job.kind == TREASURE) check(level, target.pos) ?: run { active.remove(p.uuid); return } else target.pos
        val id = maps.getOrPut(level) { mutableMapOf() }.getOrPut(job.kind to goal) {
            MapItem.create(level, goal.x, goal.z, 1, true, true).get(DataComponents.MAP_ID)!!
        }
        job.stack.set(DataComponents.MAP_ID, id)
        job.stack.remove(DataComponents.MAP_DECORATIONS)
        MapItemSavedData.addTargetDecoration(job.stack, goal, "random-perks-bingo:goal",
            if (job.kind == TREASURE) MapDecorationTypes.RED_X else MapDecorationTypes.TARGET_POINT)
        job.target = target
        if (job.atlas) NavigatorService.focus(p, target)
        val dist = sqrt(goal.distSqr(p.blockPosition())).roundToInt()
        p.sendSystemMessage(Component.translatable("random-perks-bingo.navigation.target", target.name(), dist, ""), true)
        RecapService.recordTrigger(p, if (job.atlas) SeekerPerks.Atlas.id else SeekerPerks.TreasureHunter.id)
    }

    fun register() {
        beacon = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "treasure_beacon")) {
            it.syncWith(BlockPos.STREAM_CODEC, AttachmentSyncPredicate.targetOnly())
        }
        ServerPlayerEvents.LEAVE.register { active.remove(it.uuid); cooldown.remove(it.uuid) }
        ServerLifecycleEvents.SERVER_STOPPED.register { clear() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (server.tickCount % 5 == 0) for (p in server.playerList.players) {
                if (PerkTargets.isActive(p)) update(p) else { active.remove(p.uuid); light(p, null) }
            }
            val jobs = active.entries.filter { !it.value.route.finished && it.value.route.waiting?.isDone != false }
            if (jobs.isEmpty()) return@register
            val (uuid, job) = jobs[Math.floorMod(turn++, jobs.size)]
            val p = server.playerList.getPlayer(uuid) ?: return@register
            if (job.route.level !== p.level() || !PerkTargets.isActive(p) ||
                (if (job.atlas) atlas(p) else treasure(p)) !== job.stack) {
                active.remove(uuid)
                return@register
            }
            try {
                NavigatorService.advance(job.route)
                if (!job.route.finished) return@register
                val target = job.route.search.best
                if (target != null) complete(p, job, target) else {
                    job.retry = server.tickCount + 600
                    p.sendSystemMessage(Component.translatable(if (job.atlas) "random-perks-bingo.navigation.none"
                        else "random-perks-bingo.explore.none"), true)
                }
            } catch (e: Exception) {
                job.route.finished = true
                job.retry = server.tickCount + 600
                RandomPerksMod.logger.warn("[RandomPerks] map search failed", e)
            }
        }
    }

    fun clear() {
        active.clear()
        choices.clear()
        maps.clear()
        exhausted.clear()
        hints.clear()
        cooldown.clear()
        turn = 0
    }
}
