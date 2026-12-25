package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.perk.content.HunterPerks
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.Holder
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attribute
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3

object RiskPerks {
    const val XP_COST = 27 // 原版 10 级升到 11 级
    private val levelId = Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "levelism")
    private val lifeId = Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "life_pack")
    private val levelStats get() = listOf(Attributes.MOVEMENT_SPEED, Attributes.BLOCK_BREAK_SPEED, Attributes.ATTACK_DAMAGE)

    @JvmStatic
    fun has(player: Player, id: String) = if (player.level().isClientSide)
        player.isLocalPlayer && ClientPerkFlags.has(id)
    else PerkSession.isEnabled() && PerkStateManager.get(player.uuid)?.hasPerk(id) == true

    @JvmStatic fun levelism(player: Player) = has(player, HunterPerks.Levelism.id)
    private val wearUntil = java.util.WeakHashMap<ServerPlayer, Long>()

    @JvmStatic fun protect(player: ServerPlayer, damage: Int): Int {
        if (damage <= 0 || !infinite(player)) return damage
        wearUntil[player] = player.level().gameTime + 60
        return 0
    }

    fun clearWear(p: ServerPlayer) { wearUntil.remove(p) }
    internal fun wearActive(p: ServerPlayer) = (wearUntil[p] ?: 0L) > p.level().gameTime &&
        !PerkDownsideSuppression.isSuppressed(p, ArtisanPerks.Endurance.id)

    @JvmStatic fun infinite(player: Player) = has(player, ArtisanPerks.Endurance.id)

    @JvmStatic
    fun exhaustion(player: Player, amount: Float): Float =
        if (amount > 0 && player is ServerPlayer && infinite(player) && wearActive(player)) amount * 2 else amount

    internal fun behind(yaw: Float, offset: Vec3): Boolean {
        val length = offset.horizontalDistance()
        if (length < 0.001) return false
        val front = Vec3.directionFromRotation(0f, yaw)
        return (front.x * offset.x + front.z * offset.z) / length <= -0.5
    }

    @JvmStatic
    fun backstab(attacker: ServerPlayer, target: LivingEntity) =
        attacker !== target && has(attacker, HunterPerks.Backstab.id) &&
            attacker.isWithinAttackRange(attacker.mainHandItem, target.boundingBox, 0.0) &&
            behind(target.yBodyRot, attacker.position().subtract(target.position()))

    internal fun emptyMain(items: List<ItemStack>) = (9 until minOf(36, items.size)).count { items[it].isEmpty }
    fun freeSlots(player: ServerPlayer) = emptyMain(player.inventory.nonEquipmentItems)
    internal fun levelBonus(level: Int) = level.coerceAtLeast(0) * 0.03

    private fun adjust(p: ServerPlayer, stat: Holder<Attribute>, id: Identifier, value: Double,
                       op: AttributeModifier.Operation) {
        val attr = p.getAttribute(stat) ?: return
        if ((attr.getModifier(id)?.amount ?: 0.0) == value) return
        if (value == 0.0) attr.removeModifier(id) else attr.addOrUpdateTransientModifier(AttributeModifier(id, value, op))
        if (stat == Attributes.MAX_HEALTH && p.health > p.maxHealth) p.health = p.maxHealth
    }

    fun removeLevel(p: ServerPlayer) {
        for (stat in levelStats) p.getAttribute(stat)?.removeModifier(levelId)
    }
    fun removeLife(p: ServerPlayer) =
        adjust(p, Attributes.MAX_HEALTH, lifeId, 0.0, AttributeModifier.Operation.ADD_VALUE)

    fun register() {
        ServerLivingEntityEvents.AFTER_DAMAGE.register { target, source, _, taken, _ ->
            val attacker = source.entity as? ServerPlayer
            if (taken > 0 && attacker != null && source.directEntity === attacker &&
                source.`is`(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK) && backstab(attacker, target)) {
                attacker.level().playSound(null, target.blockPosition(), net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_CRIT,
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.55f, 1.6f)
            }
            if (target is ServerPlayer && taken > 0 && target.experienceLevel > 0 && levelism(target) &&
                !PerkDownsideSuppression.isSuppressed(target, HunterPerks.Levelism.id)) target.giveExperienceLevels(-1)
        }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            for (p in server.playerList.players) {
                val state = PerkStateManager.get(p.uuid) ?: continue
                if (state.hasPerk(HunterPerks.Levelism.id)) {
                    val bonus = levelBonus(p.experienceLevel)
                    for (stat in levelStats) adjust(p, stat, levelId, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
                }
                if (state.hasPerk(ArtisanPerks.LifePack.id)) {
                    val before = p.health
                    adjust(p, Attributes.MAX_HEALTH, lifeId, freeSlots(p) * 2.0, AttributeModifier.Operation.ADD_VALUE)
                    if (p.health < before) p.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                        "random-perks-bingo.balance.pack_loss", kotlin.math.ceil(before - p.health).toInt()), true)
                }
            }
        }
    }
}
