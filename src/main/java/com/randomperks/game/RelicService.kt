package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.effect.PerkEffects
import com.randomperks.perk.content.SeekerPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BrushableBlockEntity
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.storage.loot.BuiltInLootTables
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.level.storage.loot.LootTable
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets
import net.minecraft.world.level.storage.loot.parameters.LootContextParams
import net.minecraft.world.phys.Vec3

object RelicService {
    private lateinit var positions: AttachmentType<List<BlockPos>>
    private val codec = StreamCodec.of<RegistryFriendlyByteBuf, List<BlockPos>>({ buf, list ->
        buf.writeVarInt(list.size)
        list.forEach { buf.writeBlockPos(it) }
    }, { buf -> List(buf.readVarInt().also { require(it in 0..2048) }) { buf.readBlockPos() } })

    fun view(player: Player) = player.getAttached(positions).orEmpty()

    fun register() {
        positions = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "relics")) {
            it.syncWith(codec, AttachmentSyncPredicate.targetOnly())
        }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            for (p in server.playerList.players) {
                val perks = PerkStateManager.get(p.uuid)
                val relics = perks?.hasPerk(SeekerPerks.RelicSight.id) == true
                val ruins = perks?.hasPerk(SeekerPerks.RuinSight.id) == true
                if ((!relics && !ruins) || !PerkTargets.isActive(p)) {
                    if (p.getAttached(positions) != null) p.removeAttached(positions)
                    continue
                }
                if ((server.tickCount + p.id) % 15 != 0) continue
                val result = nearby(p, relics, ruins)
                if (view(p) != result) p.setAttached(positions, result)
            }
        }
    }

    /** 只给本人发送坐标，绝不读取容器内容或展开战利品。 */
    fun ruin(block: Block) = when (block) {
        Blocks.SPAWNER, Blocks.TRIAL_SPAWNER,
        Blocks.VAULT -> true
        else -> false
    }

    private fun nearby(p: ServerPlayer, relics: Boolean, ruins: Boolean): List<BlockPos> = buildList {
        val radius = if (ruins) 64 else 32
        val center = p.blockPosition()
        for (x in (center.x - radius shr 4)..(center.x + radius shr 4))
            for (z in (center.z - radius shr 4)..(center.z + radius shr 4)) {
                val chunk = p.level().chunkSource.getChunkNow(x, z) ?: continue
                for ((pos, entity) in chunk.blockEntities) {
                    val dist = pos.distToCenterSqr(p.position())
                    if (ruins && dist <= 4096 && ruin(entity.blockState.block)) add(pos)
                    else if (relics && dist <= 1024 && (entity is BrushableBlockEntity || entity is ChestBlockEntity &&
                        entity.lootTable == BuiltInLootTables.BURIED_TREASURE)) add(pos)
                    if (size == 2048) return@buildList
                }
            }
    }

    private val candidates = listOf(
        BuiltInLootTables.SIMPLE_DUNGEON, BuiltInLootTables.ABANDONED_MINESHAFT,
        BuiltInLootTables.STRONGHOLD_LIBRARY, BuiltInLootTables.DESERT_PYRAMID,
        BuiltInLootTables.JUNGLE_TEMPLE, BuiltInLootTables.WOODLAND_MANSION,
        BuiltInLootTables.BURIED_TREASURE, BuiltInLootTables.SHIPWRECK_TREASURE,
        BuiltInLootTables.ANCIENT_CITY, BuiltInLootTables.END_CITY_TREASURE,
    )

    internal fun otherStructures(source: ResourceKey<LootTable>): List<ResourceKey<LootTable>> {
        fun family(key: ResourceKey<LootTable>) = key.identifier().path.substringAfterLast('/').substringBefore('_')
        return candidates.filter { family(it) != family(source) }
    }

    private val origins = listOf("dungeon", "mineshaft", "stronghold", "desert_pyramid", "jungle_pyramid",
        "mansion", "buried_treasure", "shipwreck", "ancient_city", "end_city")

    fun reward(player: ServerPlayer, source: ResourceKey<LootTable>, pos: BlockPos): net.minecraft.network.chat.Component? {
        val level = player.level()
        val params = LootParams.Builder(level).withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
            .withParameter(LootContextParams.THIS_ENTITY, player).withLuck(player.luck).create(LootContextParamSets.CHEST)
        val lookup = level.getServer().reloadableRegistries()
        val pool = otherStructures(source).toMutableList()
        while (pool.isNotEmpty()) {
            val key = pool.removeAt(player.random.nextInt(pool.size))
            val table = lookup.getLootTable(key)
            val rolls = table.getRandomItems(params, player.random.nextLong()).filterNot { it.isEmpty }
            if (rolls.isEmpty()) continue
            val reward = rolls[player.random.nextInt(rolls.size)].copyWithCount(1)
            val name = reward.hoverName.copy()
            val origin = origins[candidates.indexOf(key)]
            PerkEffects.giveStack(player, reward)
            RecapService.recordTrigger(player, SeekerPerks.PrivateLoot.id)
            return net.minecraft.network.chat.Component.translatable("random-perks-bingo.balance.private",
                net.minecraft.network.chat.Component.translatable("random-perks-bingo.structure.$origin"), name)
        }
        return null
    }
}
