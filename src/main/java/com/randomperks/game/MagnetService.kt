package com.randomperks.game

import com.randomperks.network.MagnetAction
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.MoverType
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.entity.vehicle.boat.AbstractBoat
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

object MagnetService {
    const val RANGE = 16.0
    private const val KEY = "random_perks_magnet"
    private const val FLOATING = "random-perks-bingo:lifted"
    private data class Grip(val entity: Entity, var distance: Double)
    private val grips = mutableMapOf<UUID, Grip>()
    private val carried = mutableSetOf<Entity>()

    fun rod() = ItemStack(Items.DEBUG_STICK).apply {
        set(DataComponents.CUSTOM_NAME, Component.translatable("random-perks-bingo.perk.artisan_magnet.name"))
        set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply { putBoolean(KEY, true) }))
        set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
    }

    @JvmStatic fun marked(stack: ItemStack) = stack.`is`(Items.DEBUG_STICK) &&
        stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getBooleanOr(KEY, false) == true

    @JvmStatic fun held(entity: Entity) = !entity.level().isClientSide && entity in carried
    internal fun distance(p: ServerPlayer) = grips[p.uuid]?.takeIf {
        it.entity.isAlive && it.entity.level() === p.level()
    }?.distance
    internal fun range(value: Double) = value.coerceIn(2.0, RANGE)
    internal fun movable(state: BlockState, hardness: Float) = !state.isAir && hardness >= 0 &&
        !state.hasBlockEntity() && state.fluidState.isEmpty && state.isSolidRender

    private fun enabled(p: ServerPlayer) = PerkControls.allowed(p) && marked(p.mainHandItem) &&
        PerkStateManager.get(p.uuid)?.hasPerk(ArtisanPerks.Magnet.id) == true

    private fun available(e: Entity, p: ServerPlayer): Boolean {
        if (!e.isAlive || e === p || e.isPassenger || e.passengers.any { it is net.minecraft.world.entity.player.Player } ||
            e in carried || e === p.vehicle || NecromancerService.isFollower(e)) return false
        return when (e) {
            is Mob -> !PerkBoss.isBoss(e.javaClass) && !e.isLeashed && !CarryService.isCarried(e)
            is PrimedTnt, is AbstractBoat, is AbstractMinecart, is ItemEntity -> true
            else -> false
        }
    }

    private fun lift(player: ServerPlayer, pos: BlockPos): Entity? {
        val level = player.level()
        if (!player.mayBuild() || !level.hasChunk(pos.x shr 4, pos.z shr 4) ||
            !level.worldBorder.isWithinBounds(pos) || !player.mayInteract(level, pos)) return null
        val state = level.getBlockState(pos)
        if (!movable(state, state.getDestroySpeed(level, pos)) || ResourceLimits.placedFruit(level, pos)) return null
        if (!PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, null)) {
            PlayerBlockBreakEvents.CANCELED.invoker().onBlockBreakCanceled(level, player, pos, state, null)
            return null
        }
        if (level.getBlockState(pos) !== state) return null
        val falling = FallingBlockEntity.fall(level, pos, state)
        if (level.getBlockState(pos) === state) {
            falling.discard()
            return null
        }
        if (!falling.isAlive || level.getEntity(falling.id) !== falling) {
            if (level.getBlockState(pos).isAir) level.setBlockAndUpdate(pos, state)
            return null
        }
        falling.addTag(FLOATING)
        falling.isNoGravity = true
        return falling
    }

    private fun grab(p: ServerPlayer) {
        val level = p.level()
        val start = p.eyePosition
        val block = p.pick(RANGE, 1f, false) as? BlockHitResult ?: return
        val end = block.location
        val hit = ProjectileUtil.getEntityHitResult(level, p, start, end,
            p.boundingBox.expandTowards(end.subtract(start)).inflate(1.0),
            { it !== p && it.isAlive && !it.isSpectator && (it.isPickable || available(it, p)) }, 0.18f)
        if (hit != null && !available(hit.entity, p)) return
        val e = hit?.entity ?: if (block.type == HitResult.Type.BLOCK) lift(p, block.blockPos) else null
        if (e == null || e in carried) return
        grips[p.uuid] = Grip(e, range(e.boundingBox.center.distanceTo(start)))
        carried.add(e)
        p.sendSystemMessage(Component.translatable("random-perks-bingo.field.held"), true)
        RecapService.recordTrigger(p, ArtisanPerks.Magnet.id)
    }

    fun handle(player: ServerPlayer, action: Int) {
        if (!enabled(player) || action == MagnetAction.DROP) return release(player, false)
        val grip = grips[player.uuid]
        when (action) {
            MagnetAction.GRAB -> if (grip == null) grab(player)
            MagnetAction.THROW -> release(player, true)
            MagnetAction.CLOSER, MagnetAction.FARTHER -> if (grip != null)
                grip.distance = range(grip.distance + if (action == MagnetAction.FARTHER) 1 else -1)
        }
    }

    private fun drop(id: UUID, velocity: Vec3) {
        val grip = grips.remove(id) ?: return
        val e = grip.entity
        carried.remove(e)
        if (e is FallingBlockEntity) {
            e.isNoGravity = false
            e.removeTag(FLOATING)
        }
        if (e.isAlive) {
            e.deltaMovement = velocity
            e.syncVelocity = true
            e.resetFallDistance()
        }
    }

    fun release(p: ServerPlayer, launch: Boolean) = drop(p.uuid, if (launch) p.lookAngle.scale(1.8) else Vec3.ZERO)
    fun clear() = grips.keys.toList().forEach { drop(it, Vec3.ZERO) }

    /** 估算质心的抛物线，仅给操作者看，遇到未加载区块就停止。 */
    private fun guide(p: ServerPlayer, e: Entity) {
        val level = p.level()
        var at = e.boundingBox.center
        var v = p.lookAngle.scale(1.8)
        val gravity = if (e is Mob) 0.08 else 0.04
        for (step in 1..20) {
            val end = at.add(v)
            val cell = BlockPos.containing(end)
            if (!level.hasChunk(cell.x shr 4, cell.z shr 4) || !level.isInsideBuildHeight(cell)) break
            val hit = level.clip(net.minecraft.world.level.ClipContext(at, end,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, e))
            val point = hit.location
            val stop = hit.type == net.minecraft.world.phys.HitResult.Type.BLOCK
            if (stop || step % 4 == 0) level.sendParticles(p, ParticleTypes.END_ROD, false, false,
                point.x, point.y, point.z, if (stop) 5 else 1, 0.04, 0.04, 0.04, 0.0)
            if (stop) break
            at = end
            v = v.add(0.0, -gravity, 0.0).scale(if (e is Mob) 0.91 else 0.98)
        }
    }

    fun register() {
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ ->
            if (entity is FallingBlockEntity && entity.removeTag(FLOATING)) entity.isNoGravity = false
        }
        ServerPlayerEvents.LEAVE.register { release(it, false) }
        ServerLifecycleEvents.SERVER_STOPPING.register { clear() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (grips.isEmpty()) return@register
            for ((id, grip) in grips.toMap()) {
                val player = server.playerList.getPlayer(id)
                val e = grip.entity
                if (player == null || !enabled(player) || !e.isAlive || player.level() !== e.level() ||
                    e.isPassenger || e.passengers.any { it is net.minecraft.world.entity.player.Player } ||
                    e.distanceToSqr(player) > 24 * 24) {
                    drop(id, Vec3.ZERO)
                    continue
                }
                val point = player.eyePosition.add(player.lookAngle.scale(grip.distance))
                val pos = BlockPos.containing(point)
                val level = player.level()
                if (!level.hasChunk(pos.x shr 4, pos.z shr 4) || !level.worldBorder.isWithinBounds(pos) ||
                    !player.mayInteract(level, pos)) {
                    release(player, false)
                    continue
                }
                val offset = point.subtract(e.boundingBox.center)
                val motion = offset.normalize().scale(minOf(1.25, offset.length() * 0.55))
                if (e is FallingBlockEntity) {
                    e.move(MoverType.SELF, motion)
                    e.deltaMovement = Vec3.ZERO
                } else {
                    e.deltaMovement = motion
                    e.syncVelocity = true
                }
                e.resetFallDistance()
                if (server.tickCount % 6 == 0) guide(player, e)
                if (server.tickCount % 3 == 0) level.sendParticles(ParticleTypes.ELECTRIC_SPARK,
                    e.x, e.eyeY, e.z, 2, 0.15, 0.15, 0.15, 0.02)
            }
        }
    }
}
