package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.network.PortalShot
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.recap.RecapService
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.StreamCodec
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.portal.TeleportTransition
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.atan2

object PortalService {
    private const val KEY = "rp_portal_gun"
    private val perk get() = ArtisanPerks.PortalGun.id
    private class Pairing(val level: ServerLevel) {
        val faces = arrayOfNulls<PortalFace>(2)
        var lastShot = -10
    }
    private val gates = mutableMapOf<UUID, Pairing>()
    private val cooldown = mutableMapOf<UUID, Int>()
    private val incoming = mutableMapOf<UUID, Vec3>()
    private lateinit var views: AttachmentType<List<PortalFace>>
    internal val codec = StreamCodec.of<RegistryFriendlyByteBuf, List<PortalFace>>({ buf, list ->
        buf.writeVarInt(list.size)
        for (face in list) {
            buf.writeBlockPos(face.base)
            buf.writeByte(face.normal.ordinal)
            buf.writeByte(face.up.ordinal)
            buf.writeBoolean(face.orange)
        }
    }, { buf -> List(buf.readVarInt().also { require(it in 0..256) }) {
        PortalFace(buf.readBlockPos(), Direction.entries[buf.readByte().toInt()],
            Direction.entries[buf.readByte().toInt()], buf.readBoolean())
    } })

    fun view(player: Player): List<PortalFace> = player.getAttached(views).orEmpty()
    fun size(id: UUID) = gates[id]?.faces?.count { it != null } ?: 0

    fun gun() = ItemStack(Items.CROSSBOW).apply {
        set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "pearl_crossbow"))
        set(DataComponents.CUSTOM_NAME, Component.translatable("random-perks-bingo.gates.pearl"))
        set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply { putBoolean(KEY, true) }))
    }

    @JvmStatic fun marked(stack: ItemStack) = stack.`is`(Items.CROSSBOW) &&
        stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getBooleanOr(KEY, false) == true

    private fun usable(level: ServerLevel, face: PortalFace, owner: ServerPlayer? = null): Boolean {
        for (pos in listOf(face.base, face.top)) {
            val front = pos.relative(face.normal)
            if (!level.hasChunk(pos.x shr 4, pos.z shr 4) || !level.hasChunk(front.x shr 4, front.z shr 4) ||
                !level.isInsideBuildHeight(front) || !level.worldBorder.isWithinBounds(front) ||
                !level.worldBorder.isWithinBounds(pos) || owner?.mayInteract(level, pos) == false) return false
            val wall = level.getBlockState(pos)
            val space = level.getBlockState(front)
            if (!wall.isCollisionShapeFullBlock(level, pos) || !space.getCollisionShape(level, front).isEmpty ||
                !space.fluidState.isEmpty) return false
        }
        return true
    }

    fun shoot(p: ServerPlayer, action: Int) {
        if (!PerkTargets.isActive(p) || CombatSkills.stunned(p) || SoulOutService.isSoul(p) ||
            !marked(p.mainHandItem) || !RiskPerks.has(p, perk)) return
        if (action == PortalShot.CLEAR && p.isShiftKeyDown) {
            clear(p.uuid)
            p.sendSystemMessage(Component.translatable("random-perks-bingo.gates.cleared"), true)
            return
        }
        if (action !in 0..1) return
        val level = p.level()
        val pair = gates.getOrPut(p.uuid) { Pairing(level) }
        val now = level.getServer().tickCount
        if (pair.level !== level || now - pair.lastShot < 3) return
        pair.lastShot = now
        val hit = p.pick(64.0, 1f, false) as? BlockHitResult ?: return
        val up = if (hit.direction.axis == Direction.Axis.Y) p.direction else Direction.UP
        val face = if (hit.type == HitResult.Type.BLOCK)
            listOf(hit.blockPos, hit.blockPos.relative(up.opposite))
                .map { PortalFace(it, hit.direction, up, action == PortalShot.ORANGE) }
                .firstOrNull { candidate ->
                    usable(level, candidate, p) && gates.values.none { other ->
                        other.level === level && other.faces.withIndex().any { (i, f) ->
                            f != null && (other !== pair || i != action) && candidate.overlaps(f)
                        }
                    }
                } else null
        if (face == null) {
            p.sendSystemMessage(Component.translatable("random-perks-bingo.gates.blocked"), true)
            return
        }
        pair.faces[action] = face
        level.playSound(null, p.blockPosition(), SoundEvents.CROSSBOW_SHOOT, SoundSource.PLAYERS, 0.7f, if (face.orange) 0.8f else 1.3f)
        RecapService.recordTrigger(p, perk)
    }

    private fun allowed(e: Entity) = e.isAlive && !e.isSpectator && !e.isPassenger && !e.isVehicle &&
        !MagnetService.held(e) && (e is Player || e is Mob || e is ItemEntity || e is Projectile)

    private fun canExit(level: ServerLevel, e: Entity, at: Vec3): Boolean {
        val box = e.boundingBox.move(at.subtract(e.position()))
        return level.worldBorder.isWithinBounds(box) && level.isInsideBuildHeight(BlockPos.containing(at)) &&
            level.isInsideBuildHeight(BlockPos.containing(at.add(0.0, e.bbHeight.toDouble(), 0.0))) &&
            level.noCollision(e, box)
    }

    private fun cross(e: Entity, entry: PortalFace, exit: PortalFace, speed: Vec3): Boolean {
        val level = e.level() as? ServerLevel ?: return false
        val at = entry.landing(e.boundingBox.center, exit, e.bbWidth.toDouble(), e.bbHeight.toDouble())
        if (!canExit(level, e, at)) return false
        val velocity = entry.turn(speed, exit)
        val view = entry.turn(e.lookAngle, exit)
        val yaw = Math.toDegrees(atan2(-view.x, view.z)).toFloat()
        val pitch = Math.toDegrees(atan2(-view.y, view.horizontalDistance())).toFloat()
        val moved = e.teleport(TeleportTransition(level, at, velocity, yaw, pitch, TeleportTransition.DO_NOTHING))
            ?: return false
        moved.deltaMovement = velocity
        moved.syncVelocity = true
        moved.resetFallDistance()
        cooldown[moved.uuid] = level.getServer().tickCount + 5
        incoming.remove(moved.uuid)
        return true
    }

    @JvmStatic fun projectile(shot: Projectile, hit: BlockHitResult): Boolean {
        val level = shot.level() as? ServerLevel ?: return false
        if (gates.isEmpty() || shot.uuid in cooldown || hit.type != HitResult.Type.BLOCK) return false
        for (pair in gates.values) {
            if (pair.level !== level) continue
            for (i in 0..1) {
                val entry = pair.faces[i] ?: continue
                val exit = pair.faces[1-i] ?: continue
                if (hit.direction != entry.normal || (hit.blockPos != entry.base && hit.blockPos != entry.top)) continue
                if (usable(level, entry) && usable(level, exit) && shot.deltaMovement.dot(entry.out) < 0)
                    return cross(shot, entry, exit, shot.deltaMovement)
            }
        }
        return false
    }

    private fun transfer(level: ServerLevel, entry: PortalFace, exit: PortalFace, next: MutableMap<UUID, Vec3>) {
        for (e in level.getEntitiesOfClass(Entity::class.java, entry.bounds.inflate(3.0)) {
            it !is Projectile && it.uuid !in cooldown && allowed(it)
        }) {
            val motion = if (e is ServerPlayer) e.knownMovement else e.deltaMovement
            next[e.uuid] = motion
            if (!entry.touching(e.boundingBox.center, e.bbWidth.toDouble(), e.bbHeight.toDouble())) continue
            // 撞墙或落地后原版可能将法向速度清零，用碰撞前一刻的入射速度。
            val prior = incoming[e.uuid]
            val speed = if (prior != null && prior.dot(entry.out) < motion.dot(entry.out)) prior else motion
            if (speed.dot(entry.out) >= -0.001 && !(entry.normal == Direction.UP && e.onGround())) continue
            if (cross(e, entry, exit, speed)) next.remove(e.uuid)
        }
    }

    private fun landingOnGate(e: LivingEntity): Boolean {
        val level = e.level() as? ServerLevel ?: return false
        if (!allowed(e) || e.uuid in cooldown) return false
        for (pair in gates.values) {
            if (pair.level !== level) continue
            for (i in 0..1) {
                val entry = pair.faces[i] ?: continue
                val exit = pair.faces[1-i] ?: continue
                if (entry.normal != Direction.UP || !entry.touching(e.boundingBox.center,
                        e.bbWidth.toDouble(), e.bbHeight.toDouble())) continue
                if (usable(level, entry) && usable(level, exit) && canExit(level, e,
                        entry.landing(e.boundingBox.center, exit, e.bbWidth.toDouble(), e.bbHeight.toDouble()))) return true
            }
        }
        return false
    }

    fun register() {
        views = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "portal_faces")) {
            it.syncWith(codec, AttachmentSyncPredicate.targetOnly())
        }
        ServerPlayerEvents.LEAVE.register { clear(it.uuid) }
        ServerLifecycleEvents.SERVER_STOPPED.register { clearAll() }
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { victim, source, _ ->
            gates.isEmpty() || !source.`is`(DamageTypes.FALL) || !landingOnGate(victim)
        }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            cooldown.entries.removeIf { it.value <= server.tickCount }
            if (gates.isEmpty()) {
                incoming.clear()
                for (p in server.playerList.players) if (p.getAttached(views) != null) p.removeAttached(views)
                return@register
            }
            val next = mutableMapOf<UUID, Vec3>()
            for ((id, pair) in gates.toMap()) {
                val p = server.playerList.getPlayer(id)
                if (p == null || p.level() !== pair.level || !RiskPerks.has(p, perk)) {
                    clear(id)
                    continue
                }
                for (i in 0..1) {
                    val f = pair.faces[i] ?: continue
                    if (!usable(pair.level, f)) pair.faces[i] = null
                }
                if (pair.faces.all { it == null }) {
                    clear(id)
                    continue
                }
                val a = pair.faces[0] ?: continue
                val b = pair.faces[1] ?: continue
                transfer(pair.level, a, b, next)
                transfer(pair.level, b, a, next)
            }
            incoming.clear()
            incoming.putAll(next)
            for (p in server.playerList.players) {
                val visible = gates.values.asSequence().filter { it.level === p.level() }
                    .flatMap { it.faces.filterNotNull().asSequence() }
                    .filter { p.distanceToSqr(it.center) < 128.0 * 128 }.take(256).toList()
                if (visible.isEmpty()) {
                    if (p.getAttached(views) != null) p.removeAttached(views)
                } else if (view(p) != visible) p.setAttached(views, visible)
            }
        }
    }

    fun clear(owner: UUID) { gates.remove(owner) }
    fun clearAll() { gates.clear(); cooldown.clear(); incoming.clear() }
}
