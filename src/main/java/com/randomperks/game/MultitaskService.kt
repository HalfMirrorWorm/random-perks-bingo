package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.recap.RecapService
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** 主手仍由原版驱动。副手绑定实际物品引用，换手、打断或失去词条都不能继续使用旧物品。 */
object MultitaskService {
    private val id get() = ArtisanPerks.Multitask.id
    private val slowdown = Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "multitask")
    private val attributes get() = listOf(Attributes.ATTACK_SPEED, Attributes.BLOCK_BREAK_SPEED)
    private data class Use(val stack: ItemStack, var remaining: Int)
    private val active = mutableMapOf<ServerPlayer, Use>()
    private var acting: ServerPlayer? = null

    @JvmStatic fun enabled(p: Player) = RiskPerks.has(p, id) && PerkControls.allowed(p)
    internal fun parallel(using: Boolean, swinging: Boolean, dual: Boolean) = using && (swinging || dual)

    @JvmStatic fun slowed(p: Player) = p.isUsingItem && enabled(p) &&
        parallel(p.isUsingItem, p.isSwinging, if (p is ServerPlayer) simultaneous(p)
            else p.usedItemHand == InteractionHand.MAIN_HAND && canStartOffhand(p)) &&
        !(if (p.level().isClientSide)
        ClientPerkFlags.isDownsideSuppressed(id) else p is ServerPlayer && PerkDownsideSuppression.isSuppressed(p, id))
    internal fun progress(tick: Int) = tick % 4 != 0

    internal fun supported(stack: ItemStack): Boolean {
        if (stack.isEmpty || PortalService.marked(stack)) return false
        if (stack.`is`(Items.CROSSBOW)) return stack.get(DataComponents.CHARGED_PROJECTILES)?.isEmpty != false
        return stack.`is`(Items.BOW) || stack.`is`(Items.TRIDENT) || stack.`is`(Items.SHIELD) ||
            stack.has(DataComponents.CONSUMABLE)
    }

    fun canStartOffhand(p: Player): Boolean {
        val item = p.offhandItem
        if (!supported(item) || p.cooldowns.isOnCooldown(item)) return false
        if (item.get(DataComponents.CONSUMABLE)?.canConsume(p, item) == false) return false
        if ((item.`is`(Items.BOW) || item.`is`(Items.CROSSBOW)) && p.getProjectile(item).isEmpty && !p.hasInfiniteMaterials()) return false
        if (item.`is`(Items.TRIDENT) && item.nextDamageWillBreak()) return false
        return item.getUseDuration(p) > 0
    }

    @JvmStatic fun start(p: ServerPlayer) {
        if (!enabled(p) || !p.isUsingItem || p.usedItemHand != InteractionHand.MAIN_HAND || p in active) return
        if (!canStartOffhand(p)) return
        val item = p.offhandItem
        active[p] = Use(item, item.getUseDuration(p))
    }

    @JvmStatic fun stop(p: ServerPlayer) { active.remove(p) }
    @JvmStatic fun usingOffhand(user: LivingEntity) = acting === user

    internal fun sameUse(started: ItemStack, current: ItemStack, mainActive: Boolean, coolingDown: Boolean) =
        mainActive && !coolingDown && started === current && !current.isEmpty

    private fun valid(p: ServerPlayer, use: Use) = enabled(p) && p.isAlive &&
        sameUse(use.stack, p.offhandItem, p.isUsingItem && p.usedItemHand == InteractionHand.MAIN_HAND,
            p.cooldowns.isOnCooldown(use.stack))

    internal fun simultaneous(p: ServerPlayer) = active[p]?.let { valid(p, it) } == true

    @JvmStatic fun shield(user: LivingEntity): ItemStack? {
        if (user !is Player || !user.isUsingItem || user.usedItemHand != InteractionHand.MAIN_HAND ||
            !user.offhandItem.`is`(Items.SHIELD) || !enabled(user) || user.cooldowns.isOnCooldown(user.offhandItem)) return null
        if (user is ServerPlayer && active[user]?.stack !== user.offhandItem) return null
        val delay = user.offhandItem.get(DataComponents.BLOCKS_ATTACKS)?.blockDelayTicks() ?: return null
        return user.offhandItem.takeIf { user.ticksUsingItem >= delay || RiskPerks.has(user, "hunter_parry") }
    }

    /** 两端每四刻暂停一刻使用进度；不改变物品本身的耐久或使用时长组件。 */
    @JvmStatic fun pause(user: LivingEntity): Boolean {
        if (user !is Player) return false
        if (!progress(user.tickCount) && slowed(user)) return true
        if (user !is ServerPlayer) return false
        val use = active[user] ?: return false
        if (!valid(user, use)) {
            stop(user)
            return false
        }
        if (use.stack.`is`(Items.SHIELD)) return false
        acting = user
        try {
            use.stack.onUseTick(user.level(), user, use.remaining)
            if (--use.remaining == 0 && active.remove(user) != null && use.stack === user.offhandItem) {
                if (use.stack.get(DataComponents.CONSUMABLE)?.canConsume(user, use.stack) == true) {
                    val result = use.stack.finishUsingItem(user.level(), user)
                    if (user.offhandItem === use.stack) user.setItemInHand(InteractionHand.OFF_HAND, result)
                    RecapService.recordTrigger(user, id)
                }
            }
        } finally { acting = null }
        return false
    }

    @JvmStatic fun release(p: ServerPlayer) {
        val use = active.remove(p) ?: return
        if (!valid(p, use) || use.stack.has(DataComponents.CONSUMABLE) || use.stack.`is`(Items.SHIELD)) return
        acting = p
        try {
            use.stack.releaseUsing(p.level(), p, use.remaining)
            RecapService.recordTrigger(p, id)
        } finally { acting = null }
    }

    fun remove(p: ServerPlayer) {
        stop(p)
        for (stat in attributes) p.getAttribute(stat)?.removeModifier(slowdown)
    }

    fun clear() { active.clear(); acting = null }

    fun register() {
        ServerPlayerEvents.LEAVE.register { remove(it) }
        ServerPlayerEvents.AFTER_RESPAWN.register { old, _, _ -> stop(old) }
        ServerLifecycleEvents.SERVER_STOPPED.register { clear() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            for (p in server.playerList.players) {
                if (!RiskPerks.has(p, id)) continue
                val slow = slowed(p)
                for (stat in attributes) {
                    val attr = p.getAttribute(stat) ?: continue
                    if (slow && !attr.hasModifier(slowdown))
                        attr.addTransientModifier(AttributeModifier(slowdown, -0.25, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL))
                    if (!slow && attr.hasModifier(slowdown)) attr.removeModifier(slowdown)
                }
            }
        }
    }
}
