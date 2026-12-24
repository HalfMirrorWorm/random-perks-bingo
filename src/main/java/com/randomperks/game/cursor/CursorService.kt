package com.randomperks.game.cursor

import com.randomperks.RandomPerksMod
import com.randomperks.game.PerkSession
import com.randomperks.game.PerkTargets
import com.randomperks.game.SoulOutService
import com.randomperks.hook.BingoCardAccess
import com.randomperks.state.PerkStateManager
import me.jfenn.bingo.api.data.BingoGameStatus
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.crafting.RecipeManager
import java.util.UUID

object CursorService {
    const val ID = "summon_cursor"
    private lateinit var visual: AttachmentType<List<CursorFlight?>>
    private lateinit var panels: AttachmentType<CursorPanel>
    private val crews = mutableMapOf<UUID, CursorCrew>()
    private var source: RecipeManager? = null
    private var recipes: CursorRecipes? = null

    fun view(player: Player): List<CursorFlight?>? = player.getAttached(visual)
    fun panel(player: Player) = player.getAttached(panels)

    fun order(player: ServerPlayer, packet: CursorOrder) {
        if (!has(player) || !PerkTargets.isActive(player) || SoulOutService.isSoul(player)) return
        val crew = crews[player.uuid] ?: return
        val bingo = BingoCardAccess.current ?: return
        if (bingo.state.status != BingoGameStatus.PLAYING) return
        val team = bingo.teams.values.firstOrNull { it.players.any { member -> member.uuid == player.uuid } } ?: return
        val card = bingo.getCard(team) ?: return
        if (team.isFinished() || crew.level !== player.level() || card.id != crew.cardId || packet.card != card.id) return
        val board = cursorBoard(card, team)
        crew.order(player, board, packet)
        sync(player, crew, board)
    }

    private fun sync(player: ServerPlayer, crew: CursorCrew, board: CursorBoard) {
        val panel = crew.panel(board)
        if (panel != player.getAttached(panels)) player.setAttached(panels, panel)
    }

    fun busy(player: ServerPlayer) = view(player)?.count { it != null && !it.returning } ?: 0

    private fun has(player: Player) = PerkSession.isEnabled() &&
        PerkStateManager.get(player.uuid)?.hasPerk(ID) == true

    internal fun blocked(attacker: UUID, victim: UUID, holder: Boolean) = attacker != victim && holder

    fun register() {
        visual = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "cursor_flights_v2")
        ) { it.syncWith(CursorFlight.CODEC, AttachmentSyncPredicate.all()) }

        panels = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "cursor_panel")
        ) { it.syncWith(CursorPanel.CODEC, AttachmentSyncPredicate.targetOnly()) }

        // 先拦近战起手，再兜住箭、三叉戟、爆炸和范围攻击等可归因伤害。反方向不受影响。
        AttackEntityCallback.EVENT.register { player, level, _, target, _ ->
            if (target is Player && blocked(player.uuid, target.uuid,
                    if (level.isClientSide) com.randomperks.game.ClientPerkFlags.has(ID) else has(player))) InteractionResult.FAIL
            else InteractionResult.PASS
        }
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { victim, source, _ ->
            val from = source.entity as? ServerPlayer
            victim !is Player || from == null || !blocked(from.uuid, victim.uuid, has(from))
        }
        ServerPlayerEvents.LEAVE.register { forget(it) }
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ -> if (entity is ServerPlayer) forget(entity) }
        ServerLifecycleEvents.SERVER_STOPPED.register { clear() }
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register { _, _, success -> if (success) clear() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            val occupied = mutableMapOf<net.minecraft.server.level.ServerLevel, MutableSet<Any>>()
            for (crew in crews.values) occupied.getOrPut(crew.level) { hashSetOf() }.addAll(crew.claims())
            for (player in server.playerList.players) {
                if (!has(player) || !PerkTargets.isActive(player) || SoulOutService.isSoul(player)) {
                    if (player.uuid in crews || view(player) != null) forget(player)
                    continue
                }
                val bingo = BingoCardAccess.current
                val team = bingo?.teams?.values?.firstOrNull { it.players.any { member -> member.uuid == player.uuid } }
                val card = team?.let { bingo.getCard(it) }
                if (bingo?.state?.status != BingoGameStatus.PLAYING || team == null || team.isFinished() || card == null) {
                    if (player.uuid in crews || view(player) != null) forget(player)
                    continue
                }
                if (source !== server.recipeManager) {
                    source = server.recipeManager
                    recipes = CursorRecipes(server.recipeManager.recipes.asSequence().map { it.value() })
                }
                val crew = crews[player.uuid]?.takeIf { it.level === player.level() && it.cardId == card.id }
                    ?: CursorCrew(player.level(), card.id, checkNotNull(recipes),
                        CursorSettings(checkNotNull(PerkStateManager.get(player.uuid)), card.id)).also {
                            crews.put(player.uuid, it)?.cancel(player)
                        }
                val claimed = occupied.getOrPut(crew.level) { hashSetOf() }
                val flights = crew.tick(player, { cursorBoard(card, team) }, claimed) ?: continue
                claimed.addAll(crew.claims())
                sync(player, crew, crew.currentBoard)
                if (flights != view(player)) player.setAttached(visual, flights)
            }
        }
    }

    fun forget(player: ServerPlayer) {
        crews.remove(player.uuid)?.cancel(player)
        if (::panels.isInitialized && player.getAttached(panels) != null) player.removeAttached(panels)
        if (::visual.isInitialized && view(player) != null) player.removeAttached(visual)
    }

    fun clear() {
        for (crew in crews.values) crew.level.players().firstOrNull { crews[it.uuid] === crew }?.let { crew.cancel(it) }
        crews.clear()
        CursorSections.clear()
        source = null
        recipes = null
    }
}
