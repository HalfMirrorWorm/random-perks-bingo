package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.perk.content.HunterPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.*
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionResult
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile
import net.minecraft.world.item.Items
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.WeakHashMap
import kotlin.math.atan2

object CombatSkills {
    const val WINDOW = 6
    const val STUN = 80
    const val BOUNCES = 3
    internal fun withinWindow(ticks: Int) = ticks in 0 until WINDOW
    private lateinit var until: AttachmentType<Long>
    private val stunned = mutableSetOf<LivingEntity>()
    private val shots = WeakHashMap<Projectile, Boolean>()

    @JvmStatic
    fun stunned(entity: LivingEntity): Boolean = ::until.isInitialized &&
        (entity.getAttached(until) ?: 0L) > entity.level().gameTime

    @JvmStatic
    fun stunTicks(entity: LivingEntity) = if (::until.isInitialized)
        ((entity.getAttached(until) ?: 0L) - entity.level().gameTime).coerceIn(0L, STUN.toLong()).toInt() else 0

    @JvmStatic
    fun parrying(entity: LivingEntity): Boolean {
        if (entity !is Player || !withinWindow(entity.ticksUsingItem) ||
            !entity.useItem.`is`(Items.SHIELD) && MultitaskService.shield(entity) == null) return false
        return if (entity.level().isClientSide) ClientPerkFlags.has(HunterPerks.Parry.id)
        else PerkStateManager.get(entity.uuid)?.hasPerk(HunterPerks.Parry.id) == true
    }

    @JvmStatic
    fun parry(player: ServerPlayer, damage: DamageSource) {
        val attacker = damage.entity as? LivingEntity ?: return
        if (attacker === player || !attacker.isAlive || attacker.isSpectator) return
        disable(attacker, STUN)
        player.level().playSound(null, player.x, player.y, player.z,
            net.minecraft.sounds.SoundEvents.SHIELD_BLOCK, net.minecraft.sounds.SoundSource.PLAYERS, 0.9f, 1.65f)
        val edge = player.eyePosition.add(player.lookAngle.scale(0.65))
        player.level().sendParticles(ParticleTypes.ELECTRIC_SPARK, edge.x, edge.y - 0.25, edge.z, 14, 0.22, 0.23, 0.15, 0.12)
        if (attacker is ServerPlayer)
            attacker.sendSystemMessage(Component.translatable("random-perks-bingo.field.stun"), true)
        RecapService.recordTrigger(player, HunterPerks.Parry.id)
    }

    internal fun disable(target: LivingEntity, ticks: Int) {
        val end = maxOf(target.getAttached(until) ?: 0L, target.level().gameTime + ticks)
        target.setAttached(until, end)
        stunned.add(target)
        target.stopUsingItem()
        if (target is Mob) target.navigation.stop()
    }

    private fun eligible(owner: ServerPlayer, target: LivingEntity): Boolean {
        if (target === owner || !target.isAlive || target.isSpectator || !target.isAttackable ||
            target.isAlliedTo(owner) || NecromancerService.isFollower(target) || target is Mob && BeastService.controlled(target)) return false
        if (target is OwnableEntity && target.ownerReference != null) return false
        return target !is Player || owner.canHarmPlayer(target) &&
            PerkStateManager.get(owner.uuid)?.hasPerk("summon_cursor") != true
    }

    const val TAG = "random-perks-bingo:ricochet"
    private class Flight(val model: Display.ItemDisplay, val owner: ServerPlayer, val power: Float,
                         val seen: MutableSet<LivingEntity>, var target: LivingEntity, var ticks: Int = 0)
    private val flights = mutableListOf<Flight>()

    private fun nearest(owner: ServerPlayer, last: LivingEntity, seen: Set<LivingEntity>) =
        owner.level().getEntitiesOfClass(LivingEntity::class.java, last.boundingBox.inflate(8.0)) {
            it !in seen && eligible(owner, it) && it.distanceToSqr(last) <= 64 && last.hasLineOfSight(it)
        }.minWithOrNull(compareBy<LivingEntity> {
            when (it) {
                is net.minecraft.world.entity.monster.Enemy -> 0
                is Player -> 1
                else -> 2
            }
        }.thenBy { it.distanceToSqr(last) })

    /** 每发只创建一次飞行外观，沿途逐段碰撞。原弹射物仍由原版处理拾取、传送或爆炸。 */
    @JvmStatic
    fun bounce(shot: Projectile, first: LivingEntity) {
        val owner = shot.owner as? ServerPlayer ?: return
        val level = shot.level() as? ServerLevel ?: return
        if (owner.level() !== level || !eligible(owner, first) ||
            PerkStateManager.get(owner.uuid)?.hasPerk(HunterPerks.Ricochet.id) != true ||
            shots.put(shot, true) != null) return
        val hit = mutableSetOf(first)
        val next = nearest(owner, first, hit) ?: return
        val model = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED) ?: return
        val stack = when (shot) {
            is AbstractArrow -> shot.pickupItemStackOrigin
            is ThrowableItemProjectile -> shot.item
            else -> ItemStack(Items.FIRE_CHARGE)
        }
        model.addTag(TAG)
        model.setItemStack(stack.copyWithCount(1))
        model.setItemTransform(ItemDisplayContext.FIXED)
        model.setPos(first.boundingBox.center)
        model.setPosRotInterpolationDuration(1)
        if (!level.addFreshEntity(model)) return
        val power = when {
            shot is net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball ->
                if (PerkBoostQuery.isBigSnowball(shot)) 3f else 0f
            shot is ThrowableItemProjectile && shot.item.`is`(Items.EGG) -> 0f
            else -> (shot.deltaMovement.length() * 2).coerceIn(1.0, 6.0).toFloat()
        }
        flights.add(Flight(model, owner, power, hit, next))
    }

    internal fun nextPoint(start: Vec3, target: Vec3): Vec3 {
        val delta = target.subtract(start)
        return if (delta.lengthSqr() <= 2.25) target else start.add(delta.normalize().scale(1.5))
    }

    private fun advance(f: Flight): Boolean {
        val owner = f.owner
        val model = f.model
        val target = f.target
        val level = owner.level()
        if (++f.ticks > 30 || model.isRemoved || level !== model.level() || level !== target.level() ||
            !PerkTargets.isActive(owner) || !eligible(owner, target) ||
            PerkStateManager.get(owner.uuid)?.hasPerk(HunterPerks.Ricochet.id) != true) return false
        val from = model.position()
        val goal = target.boundingBox.center
        val end = nextPoint(from, goal)
        val clip = level.clip(ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner))
        if (clip.type != HitResult.Type.MISS) return false
        model.yRot = Math.toDegrees(atan2(from.x - end.x, end.z - from.z)).toFloat()
        model.setPos(end)
        level.sendParticles(ParticleTypes.CRIT, end.x, end.y, end.z, 4, 0.06, 0.06, 0.06, 0.02)
        if (end != goal) return true
        if (f.power > 0f) target.hurtServer(level, owner.damageSources().thrown(model, owner), f.power)
        else level.sendParticles(ParticleTypes.POOF, target.x, target.y + target.bbHeight * 0.5, target.z, 3, 0.1, 0.1, 0.1, 0.01)
        if (f.seen.size == 1) RecapService.recordTrigger(owner, HunterPerks.Ricochet.id)
        f.seen.add(target)
        if (f.seen.size > BOUNCES) return false
        f.target = nearest(owner, target, f.seen) ?: return false
        return true
    }

    fun register() {
        until = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "stunned_until")) {
            it.syncWith(ByteBufCodecs.VAR_LONG, AttachmentSyncPredicate.all())
        }
        fun action(player: Player) = if (stunned(player)) InteractionResult.FAIL else InteractionResult.PASS
        AttackEntityCallback.EVENT.register { p, _, _, _, _ -> action(p) }
        AttackBlockCallback.EVENT.register { p, _, _, _, _ -> action(p) }
        UseEntityCallback.EVENT.register { p, _, _, _, _ -> action(p) }
        UseItemCallback.EVENT.register { p, _, _ -> action(p) }
        UseBlockCallback.EVENT.register { p, _, _, _ -> action(p) }
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { _, source, _ ->
            val attacker = source.directEntity as? LivingEntity
            attacker == null || !stunned(attacker)
        }
        ServerTickEvents.END_SERVER_TICK.register {
            for (flight in flights.toList()) {
                if (!advance(flight)) {
                    flight.model.discard()
                    flights.remove(flight)
                }
            }
            stunned.removeIf { mob ->
                if (!mob.isAlive || !stunned(mob)) {
                    mob.removeAttached(until)
                    true
                } else {
                    if (mob.tickCount % 5 == 0) (mob.level() as? ServerLevel)?.sendParticles(
                        ParticleTypes.CRIT, mob.x, mob.eyeY + 0.45, mob.z, 4, 0.25, 0.08, 0.25, 0.0)
                    false
                }
            }
        }
        ServerLifecycleEvents.SERVER_STOPPED.register { clear() }
    }

    fun clear() {
        stunned.forEach { it.removeAttached(until) }
        stunned.clear()
        shots.clear()
        flights.forEach { it.model.discard() }
        flights.clear()
    }
}
