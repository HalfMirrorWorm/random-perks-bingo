package com.randomperks.game

import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.EntityAttachment
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB
import java.util.UUID

/** 飞天猫使用原版火箭及乘客同步，只有本词条发射的载人火箭带有标记。 */
object FlyingCatService {
    const val PERK_ID = "summon_flying_cat"
    const val ROCKET_TAG = "random-perks-bingo:flying_cat"
    private const val LANDING = "flying_cat_landing"
    private const val LIFT = 0.04

    internal fun teammates(from: UUID, team: String?, to: UUID, other: String?) =
        from != to && team != null && team == other

    internal fun consumeLanding(memory: MutableMap<String, String>, current: String): Boolean =
        memory.remove(LANDING) == current

    internal fun protectLanding(memory: MutableMap<String, String>, current: String) {
        memory[LANDING] = current
    }

    internal fun passengerPath(box: AABB, rise: Double): AABB =
        box.expandTowards(0.0, rise, 0.0).deflate(1.0e-5)

    private fun sameTeam(from: Player, to: Player) =
        teammates(from.uuid, from.team?.name, to.uuid, to.team?.name)

    fun register() {
        UseEntityCallback.EVENT.register { player, level, hand, entity, _ ->
            if (entity !is Player || !sameTeam(player, entity)) return@register InteractionResult.PASS
            val stack = player.getItemInHand(hand)
            if (!stack.`is`(Items.FIREWORK_ROCKET) || player.isSpectator) return@register InteractionResult.PASS
            if (level.isClientSide) {
                return@register if (ClientPerkFlags.has(PERK_ID)) InteractionResult.SUCCESS else InteractionResult.PASS
            }
            if (player !is ServerPlayer || entity !is ServerPlayer || !PerkSession.isEnabled() ||
                PerkStateManager.get(player.uuid)?.hasPerk(PERK_ID) != true) return@register InteractionResult.PASS
            launch(player, entity, stack)
        }

        // 发射时记录一次落地保护，提前下车也有效。触地、入水或改乘其它载具后失效。
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { entity, source, _ ->
            if (entity !is ServerPlayer || !source.`is`(DamageTypes.FALL)) return@register true
            val state = PerkStateManager.get(entity.uuid) ?: return@register true
            !consumeLanding(state.memory, dimension(entity))
        }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            for (player in server.playerList.players) {
                val state = PerkStateManager.get(player.uuid) ?: continue
                val origin = state.memory[LANDING] ?: continue
                if (riding(player)) continue
                if (origin != dimension(player) || !player.isAlive || player.isSpectator || player.onGround() ||
                    player.isInWater || player.isInLava || player.isPassenger || player.abilities.flying ||
                    player.isFallFlying || player.onClimbable()) state.memory.remove(LANDING)
            }
        }
        ServerPlayerEvents.AFTER_RESPAWN.register { _, player, _ ->
            PerkStateManager.get(player.uuid)?.memory?.remove(LANDING)
        }
        ServerPlayerEvents.LEAVE.register { detach(it) }
        ServerLifecycleEvents.SERVER_STOPPING.register { server -> server.playerList.players.forEach(::detach) }
    }

    private fun dimension(player: ServerPlayer) = player.level().dimension().identifier().toString()

    private fun launch(from: ServerPlayer, target: ServerPlayer, stack: ItemStack): InteractionResult {
        val level = target.level()
        if (!PerkTargets.isActive(from) || !PerkTargets.isActive(target) || from.level() !== level ||
            !from.isWithinEntityInteractionRange(target, 0.0) || !from.hasLineOfSight(target) ||
            from.cooldowns.isOnCooldown(stack) || SoulOutService.isSoul(from)) return InteractionResult.FAIL
        if (target.isPassenger || target.isVehicle || target.isSleeping || target.isFallFlying ||
            target.abilities.flying || target.isShiftKeyDown || SoulOutService.isSoul(target)) {
            return failed(from, "busy")
        }

        val standing = target.getDimensions(Pose.STANDING)
        if (!clear(target, standing.makeBoundingBox(target.position()), 1.0)) return failed(from, "blocked")

        // 把乘客作为投射物的所有者，原版射线检测会排除同载具的玩家。
        val rocket = FireworkRocketEntity(level, target, target.x, target.y, target.z, stack.copyWithCount(1))
        val offset = standing.attachments().get(EntityAttachment.VEHICLE, 0, target.yRot).y
        val seat = rocket.getPassengerRidingPosition(target).y - rocket.y
        rocket.setPos(target.x, target.y + offset - seat + 0.05, target.z)
        rocket.setDeltaMovement(0.0, 0.05, 0.0)
        rocket.addTag(ROCKET_TAG)
        if (!level.addFreshEntity(rocket)) return failed(from, "failed")
        if (!target.startRiding(rocket, true, true)) {
            rocket.discard()
            return failed(from, "failed")
        }

        // 骑乘移动不刷新玩家原先的着地标志。升空时清掉它，防止在脱离当刻误判已落地。
        target.setOnGround(false)
        target.resetFallDistance()
        protectLanding(PerkStateManager.getOrCreate(target.uuid).memory, dimension(target))
        stack.consume(1, from)
        PerkApplicationHistory.record(target, PERK_ID, from)
        RecapService.recordTrigger(from, PERK_ID)
        target.sendSystemMessage(Component.translatable("random-perks-bingo.flying_cat.launch",
            from.name, Component.keybind("key.sneak")), true)
        return InteractionResult.SUCCESS
    }

    private fun failed(from: ServerPlayer, reason: String): InteractionResult {
        from.sendSystemMessage(Component.translatable("random-perks-bingo.flying_cat.$reason"), true)
        return InteractionResult.FAIL
    }

    private fun clear(player: ServerPlayer, box: AABB, rise: Double): Boolean {
        val path = passengerPath(box, rise)
        val level = player.level()
        return path.maxY <= level.maxY + 1.0 && level.worldBorder.isWithinBounds(path) &&
            level.getBlockCollisions(player, path).none()
    }

    fun riding(player: ServerPlayer): Boolean {
        val rocket = player.vehicle as? FireworkRocketEntity ?: return false
        return ROCKET_TAG in rocket.entityTags()
    }

    fun detach(player: ServerPlayer) {
        if (!riding(player)) return
        val rocket = player.vehicle ?: return
        player.stopRiding()
        rocket.discard()
        player.resetFallDistance()
    }

    /** 原版只检测火箭本身的碰撞。每次上升前额外检查乘客的头部及下车空间。 */
    @JvmStatic
    fun canContinue(rocket: FireworkRocketEntity): Boolean {
        val player = rocket.firstPassenger as? ServerPlayer ?: return false
        if (!PerkTargets.isActive(player) || player.isShiftKeyDown || player.level() !== rocket.level()) return false
        val dismountSpace = player.getVehicleAttachmentPoint(rocket).y.coerceAtLeast(0.0)
        return clear(player, player.boundingBox, rocket.deltaMovement.y + LIFT + dismountSpace)
    }
}
