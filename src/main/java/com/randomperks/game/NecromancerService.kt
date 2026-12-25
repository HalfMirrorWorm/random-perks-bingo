package com.randomperks.game

import com.randomperks.perk.content.SummonPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.minecraft.world.InteractionResult
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.NeutralMob
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** 复活为同类的灵体，只继承种类。禁用原生敌对 AI，不复制装备、乘客和战利品数据。 */
object NecromancerService {
    const val TAG = "random-perks-bingo:revenant"
    const val LIMIT = 5
    private val followers = mutableMapOf<UUID, MutableList<Mob>>()

    @JvmStatic
    fun isFollower(entity: Entity) = TAG in entity.entityTags()

    fun count(owner: UUID) = followers[owner]?.count { it.isAlive } ?: 0
    fun clear(owner: UUID) { followers.remove(owner)?.forEach { it.discard() } }
    fun clearAll() { followers.keys.toList().forEach(::clear) }

    internal fun allowed(hostile: Boolean, boss: Boolean, summoned: Boolean, count: Int) =
        hostile && !boss && !summoned && count < LIMIT

    fun raise(player: ServerPlayer, victim: net.minecraft.world.entity.LivingEntity) {
        if (victim !is Mob || !PerkTargets.isActive(player) || player.level() !== victim.level() ||
            !allowed(victim is Enemy, PerkBoss.isBoss(victim.javaClass), isFollower(victim), count(player.uuid))) return
        val level = player.level()
        val spirit = victim.type.create(level, EntitySpawnReason.MOB_SUMMONED) as? Mob ?: return
        spirit.addTag(TAG)
        spirit.setPos(victim.position())
        spirit.isNoAi = true
        spirit.isNoGravity = true
        spirit.noPhysics = true
        spirit.isSilent = true
        spirit.setCanPickUpLoot(false)
        spirit.setPersistenceRequired()
        spirit.skipDropExperience()
        spirit.customName = player.name.copy().append(" · ").append(victim.type.description)
        spirit.isCustomNameVisible = false
        if (!level.addFreshEntity(spirit)) return
        followers.getOrPut(player.uuid) { mutableListOf() }.add(spirit)
        level.sendParticles(ParticleTypes.SOUL, spirit.x, spirit.y + 0.5, spirit.z, 12, 0.3, 0.4, 0.3, 0.03)
        RecapService.recordTrigger(player, SummonPerks.Necromancer.id)
    }

    private fun defend(player: ServerPlayer, group: List<Mob>) {
        val level = player.level()
        val time = level.getServer().tickCount.toLong()
        val enemies = level.getEntitiesOfClass(Mob::class.java, player.boundingBox.inflate(16.0)) {
            it is Enemy && !isFollower(it) && !BeastService.controlled(it) && it.isAlive && !it.isInvulnerable && it.isAttackable &&
                !it.isAlliedTo(player) && it.distanceToSqr(player) <= 256.0 &&
                (it !is NeutralMob || it.target === player) && (it !is OwnableEntity || it.ownerReference == null)
        }.sortedWith(compareBy<Mob> { it.target !== player }.thenBy { it.distanceToSqr(player) })
        for ((index, mob) in group.withIndex()) {
            val angle = 2 * PI * index / group.size + time * 0.018
            val home = player.position().add(2.3 * cos(angle), 0.4 + 0.15 * sin(time * 0.12 + index), 2.3 * sin(angle))
            if (mob.distanceToSqr(player) > 32 * 32) mob.setPos(home)
            val target = enemies.getOrNull(index) ?: enemies.firstOrNull()
            val to = target?.position() ?: home
            val delta = to.subtract(mob.position())
            val yaw = Math.toDegrees(atan2(-delta.x, delta.z)).toFloat()
            mob.yRot = yaw
            mob.setYHeadRot(yaw)
            mob.setYBodyRot(yaw)
            mob.deltaMovement = Vec3.ZERO
            val ranged = mob is net.minecraft.world.entity.monster.skeleton.AbstractSkeleton &&
                mob !is net.minecraft.world.entity.monster.skeleton.WitherSkeleton
            if (target != null && target.isAlive && ranged && delta.lengthSqr() <= 12 * 12 && mob.hasLineOfSight(target)) {
                if ((time + 10 * index) % 30 == 0L) {
                    val start = mob.eyePosition
                    val beam = target.boundingBox.center.subtract(start)
                    val steps = (beam.length() * 2).toInt().coerceIn(2, 18)
                    for (i in 1..steps) {
                        val point = start.add(beam.scale(i.toDouble() / steps))
                        level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, point.x, point.y, point.z, 1, 0.0, 0.0, 0.0, 0.0)
                    }
                    target.hurtServer(level, mob.damageSources().mobAttack(mob), 4f)
                }
            } else if (target != null && target.isAlive && delta.lengthSqr() < 3.24) {
                if ((time + 10 * index) % 20 == 0L && mob.hasLineOfSight(target)) {
                    target.hurtServer(level, mob.damageSources().mobAttack(mob), 4f)
                    level.sendParticles(ParticleTypes.SOUL, target.x, target.y + 0.6, target.z, 4, 0.2, 0.2, 0.2, 0.02)
                }
            } else {
                mob.setPos(mob.position().add(delta.normalize().scale(minOf(0.64, delta.length()))))
            }
        }
    }

    fun register() {
        UseEntityCallback.EVENT.register { _, _, _, entity, _ ->
            if (isFollower(entity)) InteractionResult.FAIL else InteractionResult.PASS
        }
        ServerLivingEntityEvents.ALLOW_DEATH.register { entity, _, _ ->
            if (!isFollower(entity)) return@register true
            // 直接消散，避免掉落、经验、史莱姆分裂及重复复活。
            entity.discard()
            false
        }
        ServerPlayerEvents.LEAVE.register { clear(it.uuid) }
        ServerLivingEntityEvents.AFTER_DEATH.register { victim, _ -> if (victim is ServerPlayer) clear(victim.uuid) }
        ServerLifecycleEvents.SERVER_STOPPED.register { clearAll() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (server.tickCount % 2 != 0) return@register
            for ((id, members) in followers.toMap()) {
                val player = server.playerList.getPlayer(id)
                if (player == null || !PerkTargets.isActive(player) ||
                    PerkStateManager.get(id)?.hasPerk(SummonPerks.Necromancer.id) != true) {
                    clear(id)
                    continue
                }
                members.removeIf { mob ->
                    if (!mob.isAlive || mob.level() !== player.level()) { mob.discard(); true } else false
                }
                if (members.isEmpty()) followers.remove(id) else defend(player, members.toList())
            }
        }
    }
}
