package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Items
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

object CarryService {
    const val PERK_ID = "artisan_carry"
    // 只同步外观。正数为生物实体 ID，-1/-2 为单/双箱，-3/-4 为单/双陷阱箱。
    private lateinit var visual: AttachmentType<Int>
    private val joining = mutableSetOf<UUID>()
    private val animals = mutableMapOf<UUID, Mob>()
    private val carried = mutableSetOf<Mob>()
    var clientPressed = false

    fun view(player: Player): Int = player.getAttachedOrElse(visual, 0)

    private fun sync(player: ServerPlayer) {
        val boxes = CarryChests.held(player)
        val value = when {
            boxes.isNotEmpty() -> -boxes.size - if (boxes.first().`is`(Items.TRAPPED_CHEST)) 2 else 0
            else -> animals[player.uuid]?.id ?: 0
        }
        if (value == 0) player.removeAttached(visual) else player.setAttached(visual, value)
    }

    internal fun small(width: Float, height: Float) = width <= 1.0f && height <= 1.1f

    internal fun friendly(owner: UUID?, player: UUID, aggressive: Boolean, targeting: Boolean, angry: Boolean) =
        (owner == null || owner == player) && !aggressive && !targeting && !angry

    private fun eligible(mob: Mob, player: Player): Boolean {
        if (!mob.isAlive || mob.isRemoved || mob.isPassenger || mob.isVehicle || mob.isLeashed ||
            mob is Enemy || !mob.type.category.isFriendly || !small(mob.bbWidth, mob.bbHeight)) return false
        val owner = (mob as? OwnableEntity)?.ownerReference?.uuid
        return friendly(owner, player.uuid, mob.isAggressive, mob.target != null, mob is NeutralMob && mob.isAngry)
    }

    internal fun mayChange(player: ServerPlayer, pos: BlockPos): Boolean {
        val level = player.level()
        return player.mayBuild() && level.isInsideBuildHeight(pos) && level.hasChunk(pos.x shr 4, pos.z shr 4) &&
            level.worldBorder.isWithinBounds(pos) &&
            player.mayInteract(level, pos) && player.isWithinBlockInteractionRange(pos, 1.0)
    }

    private fun canUse(player: Player, hand: InteractionHand): Boolean {
        if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown || !player.isAlive ||
            player.isSpectator || player.isPassenger || player.isSleeping) return false
        if (player.level().isClientSide) return ClientPerkFlags.has(PERK_ID)
        return player is ServerPlayer && PerkSession.isEnabled() && !SoulOutService.isSoul(player) &&
            PerkStateManager.get(player.uuid)?.hasPerk(PERK_ID) == true
    }

    private fun clientUse(): InteractionResult {
        if (clientPressed) return InteractionResult.FAIL
        clientPressed = true
        return InteractionResult.SUCCESS
    }

    fun register() {
        CarryChests.register()
        visual = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "carry_visual")
        ) { it.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()) }
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (!canUse(player, hand)) return@register InteractionResult.PASS
            val holding = view(player) != 0
            if (!holding && !CarryChests.isChest(level.getBlockState(hit.blockPos)))
                return@register InteractionResult.PASS
            if (level.isClientSide) return@register clientUse()
            if (player !is ServerPlayer) return@register InteractionResult.PASS
            if (holding) return@register putDown(player, hit)
            if (!CarryChests.lift(player, hit.blockPos)) return@register failed(player, "chest")
            lifted(player)
        }

        UseEntityCallback.EVENT.register { player, level, hand, entity, _ ->
            if (!level.isClientSide && entity is Mob && isCarried(entity) && animals[player.uuid] !== entity)
                return@register InteractionResult.FAIL
            if (!canUse(player, hand)) return@register InteractionResult.PASS
            val holding = view(player) != 0
            if (!holding && (entity !is Mob || !eligible(entity, player))) return@register InteractionResult.PASS
            if (level.isClientSide) return@register clientUse()
            if (player !is ServerPlayer) return@register InteractionResult.PASS
            if (holding) {
                // 抱着的生物可能挡住准星，单独射线检测后面的方块。
                val hit = player.pick(player.blockInteractionRange(), 1f, false)
                if (hit !is BlockHitResult || hit.type != HitResult.Type.BLOCK) return@register failed(player, "space")
                return@register putDown(player, hit)
            }
            val mob = entity as Mob
            if (mob in carried || mob.level() !== level || !player.isWithinEntityInteractionRange(mob, 0.0) ||
                !player.hasLineOfSight(mob) || !player.mayInteract(player.level(), mob.blockPosition()))
                return@register failed(player, "mob")
            animals[player.uuid] = mob
            carried.add(mob)
            mob.navigation.stop()
            follow(player, mob)
            lifted(player)
        }

        ServerTickEvents.END_SERVER_TICK.register { server ->
            // 等词条首刻读档结束，处理离线期间失去词条的玩家。
            if (joining.isNotEmpty()) {
                for (id in joining) {
                    val player = server.playerList.getPlayer(id) ?: continue
                    if (PerkStateManager.get(id)?.hasPerk(PERK_ID) != true) CarryChests.release(player)
                    sync(player)
                }
                joining.clear()
            }
            if (animals.isEmpty()) return@register
            for ((uuid, mob) in animals.toMap()) {
                val player = server.playerList.getPlayer(uuid)
                if (player == null || !player.isAlive || player.isPassenger || player.isSpectator ||
                    player.level() !== mob.level() || !eligible(mob, player) ||
                    PerkStateManager.get(uuid)?.hasPerk(PERK_ID) != true) {
                    releaseAnimal(uuid)
                    if (player != null) sync(player)
                } else follow(player, mob)
            }
        }
        ServerPlayerEvents.LEAVE.register {
            joining.remove(it.uuid)
            releaseAnimal(it.uuid)
        }
        ServerPlayerEvents.AFTER_RESPAWN.register { _, player, _ -> sync(player) }
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ ->
            if (entity is ServerPlayer) {
                releaseAnimal(entity.uuid)
                if (!entity.level().gameRules.get(GameRules.KEEP_INVENTORY)) CarryChests.release(entity)
                sync(entity)
            }
        }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
            val player = handler.player
            if (CarryChests.held(player).isNotEmpty()) joining.add(player.uuid)
        }
        ServerLifecycleEvents.SERVER_STOPPED.register {
            joining.clear()
            animals.clear()
            carried.clear()
        }
    }

    private fun lifted(player: ServerPlayer): InteractionResult {
        sync(player)
        RecapService.recordTrigger(player, PERK_ID)
        player.sendSystemMessage(Component.translatable("random-perks-bingo.carry.lifted"), true)
        return InteractionResult.SUCCESS
    }

    private fun failed(player: ServerPlayer, key: String): InteractionResult {
        player.sendSystemMessage(Component.translatable("random-perks-bingo.carry.$key"), true)
        return InteractionResult.FAIL
    }

    private fun putDown(player: ServerPlayer, hit: BlockHitResult): InteractionResult {
        val at = hit.blockPos.relative(hit.direction)
        if (!mayChange(player, at)) return failed(player, "space")
        val mob = animals[player.uuid]
        if (mob == null) {
            if (!CarryChests.place(player, at)) return failed(player, "space")
        } else {
            val level = player.level()
            val pos = Vec3.atBottomCenterOf(at)
            val box = mob.getDimensions(mob.pose).makeBoundingBox(pos)
            if (mob.level() !== level || !mob.isAlive || !level.noCollision(mob, box) ||
                player.boundingBox.intersects(box) || !level.getBlockState(at.below()).isFaceSturdy(level, at.below(), net.minecraft.core.Direction.UP))
                return failed(player, "space")
            releaseAnimal(player.uuid)
            mob.snapTo(pos)
        }
        sync(player)
        return InteractionResult.SUCCESS
    }

    fun follow(player: Player, mob: Mob) {
        val forward = Vec3.directionFromRotation(0f, player.yRot)
        val bottom = (player.eyeHeight - mob.bbHeight - 0.32).coerceIn(0.06, 0.75)
        val pos = player.position().add(forward.scale(0.9)).add(0.0, bottom, 0.0)
        val box = mob.getDimensions(mob.pose).makeBoundingBox(pos)
        val room = player.level().worldBorder.isWithinBounds(box) && player.level().getBlockCollisions(mob, box).none()
        mob.setPos(if (room) pos else player.position())
        mob.deltaMovement = Vec3.ZERO
        mob.fallDistance = 0.0
    }

    private fun releaseAnimal(uuid: UUID) {
        val mob = animals.remove(uuid) ?: return
        carried.remove(mob)
    }

    fun remove(player: ServerPlayer) {
        releaseAnimal(player.uuid)
        CarryChests.release(player)
        sync(player)
    }

    @JvmStatic
    fun isCarried(mob: Mob): Boolean = !mob.level().isClientSide && mob in carried
}
