package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.perk.content.HunterPerks
import com.randomperks.perk.content.SummonPerks
import com.randomperks.perk.content.SwiftPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import java.util.UUID

object NightAndPack {
    private val boots = Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "snow_boots")
    private val pack = Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "wolf_pack")
    private val wolves = mutableSetOf<Wolf>()
    private val counts = mutableMapOf<UUID, Int>()
    private val effects get() = listOf(MobEffects.SPEED, MobEffects.STRENGTH, MobEffects.JUMP_BOOST, MobEffects.NIGHT_VISION)
    private val granted = mutableMapOf<UUID, MutableMap<Holder<MobEffect>, MobEffectInstance>>()

    internal fun terrain(block: Block) = when (block) {
        Blocks.SNOW, Blocks.SNOW_BLOCK, Blocks.POWDER_SNOW, Blocks.SAND, Blocks.RED_SAND,
        Blocks.MUD, Blocks.SOUL_SAND -> true
        else -> false
    }

    fun onTerrain(p: ServerPlayer): Boolean {
        if (p.isPassenger || p.abilities.flying || p.isFallFlying || !p.isAlive) return false
        val at = p.level().getBlockState(p.blockPosition()).block
        return at == Blocks.POWDER_SNOW || p.onGround() && (at == Blocks.SNOW || terrain(p.blockStateOn.block))
    }

    fun removeBoots(p: ServerPlayer) { p.getAttribute(Attributes.MOVEMENT_SPEED)?.removeModifier(boots) }

    private fun updateBoots(p: ServerPlayer) {
        val speed = p.getAttribute(Attributes.MOVEMENT_SPEED) ?: return
        if (onTerrain(p)) {
            if (!speed.hasModifier(boots)) speed.addTransientModifier(
                AttributeModifier(boots, 0.4, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL))
        } else if (speed.hasModifier(boots)) removeBoots(p)
    }

    internal fun bonus(count: Int) = count.coerceAtLeast(0) / 10.0
    fun packSize(owner: UUID) = counts[owner] ?: 0

    private fun owner(wolf: Wolf) = if (wolf.isTame) wolf.ownerReference?.uuid else BeastService.owner(wolf)
    private fun updateWolf(wolf: Wolf, count: Int) {
        for (stat in listOf(Attributes.MOVEMENT_SPEED, Attributes.ATTACK_DAMAGE)) {
            val attr = wolf.getAttribute(stat) ?: continue
            val value = bonus(count)
            if ((attr.getModifier(pack)?.amount ?: 0.0) == value) continue
            if (count == 0) attr.removeModifier(pack) else attr.addOrUpdateTransientModifier(
                AttributeModifier(pack, value, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL))
        }
    }

    fun removePack(id: UUID) {
        counts.remove(id)
        wolves.filter { owner(it) == id }.forEach { updateWolf(it, 0) }
    }

    private fun updatePacks() {
        counts.clear()
        if (wolves.isEmpty()) return
        val nearby = mutableMapOf<Wolf, UUID>()
        for (wolf in wolves) {
            if (!wolf.isAlive || wolf.isOrderedToSit) continue
            val owner = owner(wolf) ?: continue
            if (PerkStateManager.get(owner)?.hasPerk(SummonPerks.WolfPack.id) != true) continue
            val player = wolf.level().getServer()?.playerList?.getPlayer(owner) ?: continue
            if (wolf.level() !== player.level() || wolf.distanceToSqr(player) > 32 * 32) continue
            nearby[wolf] = owner
            counts[owner] = packSize(owner) + 1
        }
        for (wolf in wolves) updateWolf(wolf, nearby[wolf]?.let(::packSize) ?: 0)
    }

    internal fun isNight(time: Long) = time.mod(24000L) in 13000L..22999L
    fun night(p: ServerPlayer) = !p.level().dimensionType().hasFixedTime() && isNight(p.level().overworldClockTime)

    /** 不覆盖药水和永久夜视。清理时只移除自己仍持有的同一效果实例。 */
    fun removeNight(p: ServerPlayer) {
        val owned = granted.remove(p.uuid) ?: return
        for ((type, instance) in owned) {
            if (p.getEffect(type) === instance && instance.amplifier == 0 && instance.duration in 1..260)
                p.removeEffect(type)
        }
    }

    private val shelterUntil = java.util.WeakHashMap<ServerPlayer, Long>()
    fun shelter(p: ServerPlayer) {
        if (night(p) || p.level().dimensionType().hasFixedTime()) return
        shelterUntil[p] = p.level().gameTime + 200L
        p.sendSystemMessage(net.minecraft.network.chat.Component.translatable("random-perks-bingo.balance.shelter"), true)
    }
    fun remove(p: ServerPlayer) {
        shelterUntil.remove(p)
        removeNight(p)
    }

    private fun updateNight(p: ServerPlayer) {
        val level = p.level()
        if (night(p) && PerkTargets.isActive(p)) {
            val owned = granted.getOrPut(p.uuid) { mutableMapOf() }
            for (type in effects) {
                val old = p.getEffect(type)
                if (old != null && (owned[type] !== old || old.amplifier != 0 || old.duration !in 1..220)) continue
                val power = MobEffectInstance(type, 260, 0, true, false, true)
                p.addEffect(power)
                p.getEffect(type)?.let { owned[type] = it }
            }
            return
        }
        removeNight(p)
        if (p.isCreative || !PerkTargets.isActive(p) || PerkDownsideSuppression.isSuppressed(p, HunterPerks.Vampirism.id)) return
        if ((shelterUntil[p] ?: 0L) > level.gameTime) return
        if (level.isBrightOutside && !level.isRaining && !p.isInWaterOrRain && level.canSeeSky(BlockPos.containing(p.eyePosition)))
            p.igniteForSeconds(2f)
    }

    private fun drain(victim: LivingEntity, source: DamageSource) {
        val p = source.entity as? ServerPlayer ?: return
        if (victim === p || victim.isAlliedTo(p) || !p.isAlive || p.health >= p.maxHealth ||
            source.directEntity !== p && source.directEntity !is Projectile ||
            source.`is`(net.minecraft.world.damagesource.DamageTypes.THORNS) ||
            !RiskPerks.has(p, HunterPerks.Vampirism.id) || !night(p)) return
        p.heal(2f)
        RecapService.recordTrigger(p, HunterPerks.Vampirism.id)
    }

    fun register() {
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ -> if (entity is Wolf) wolves.add(entity) }
        ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            if (entity is Wolf) {
                wolves.remove(entity)
                updateWolf(entity, 0)
            }
        }
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, source, _, taken, _ ->
            if (taken > 0f) drain(victim, source)
        }
        ServerLivingEntityEvents.AFTER_DEATH.register { victim, source ->
            if (victim is ServerPlayer) removeNight(victim)
            drain(victim, source)
        }
        ServerPlayerEvents.LEAVE.register { removeNight(it); removePack(it.uuid) }
        ServerLifecycleEvents.SERVER_STOPPED.register { wolves.clear(); counts.clear(); granted.clear() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (server.tickCount % 10 == 0) updatePacks()
            for (p in server.playerList.players) {
                val state = PerkStateManager.get(p.uuid) ?: continue
                if (state.hasPerk(SwiftPerks.SnowBoots.id)) updateBoots(p)
                if (server.tickCount % 10 == 0 && state.hasPerk(HunterPerks.Vampirism.id)) updateNight(p)
            }
        }
    }
}
