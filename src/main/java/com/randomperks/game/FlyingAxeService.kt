package com.randomperks.game

import com.randomperks.RandomPerksMod
import com.randomperks.effect.PerkEffects
import com.randomperks.perk.content.HunterPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.ItemTags
import net.minecraft.util.Prediction
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.ProjectileUtil
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.phys.AABB
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** 实物随玩家保存；展示实体只负责飞行外观，没有可拾取的第二把斧。 */
object FlyingAxeService {
    const val DURATION = 72000
    const val TAG = "random-perks-bingo:flying_axe"
    private data class Flight(val model: Display.ItemDisplay, val slot: Int, var velocity: Vec3,
                              var age: Int = 0, var returning: Boolean = false)
    private val flights = mutableMapOf<UUID, Flight>()
    private lateinit var storage: AttachmentType<ItemStack>

    fun busy(player: ServerPlayer) = player.uuid in flights

    @JvmStatic
    fun canUse(player: Player, stack: ItemStack): Boolean {
        if (!stack.`is`(ItemTags.AXES) || stack !== player.mainHandItem || player.isSpectator ||
            (stack.nextDamageWillBreak() && !RiskPerks.infinite(player)) || !player.isAlive) return false
        val id = HunterPerks.FlyingAxe.id
        return if (player.level().isClientSide) ClientPerkFlags.has(id)
        else player is ServerPlayer && PerkSession.isEnabled() && !busy(player) &&
            PerkStateManager.get(player.uuid)?.hasPerk(id) == true && player.getAttached(storage) == null
    }

    internal fun speed(ticks: Int) = if (ticks < 10) 0.0 else 1.4 + 0.07 * (ticks - 10).coerceAtMost(10)

    @JvmStatic
    fun release(player: ServerPlayer, stack: ItemStack, remaining: Int) {
        if (!canUse(player, stack)) return
        val speed = speed(DURATION - remaining)
        if (speed == 0.0) return
        val level = player.level()
        val model = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED) ?: return
        model.addTag(TAG)
        model.setPos(player.eyePosition.add(0.0, -0.12, 0.0))
        model.setItemStack(stack.copyWithCount(1))
        model.setItemTransform(ItemDisplayContext.FIXED)
        model.setPosRotInterpolationDuration(2)
        model.yRot = player.yRot
        if (!level.addFreshEntity(model)) return
        stack.hurtAndBreak(1, player, EquipmentSlot.MAINHAND)
        if (stack.isEmpty) {
            model.discard()
            return
        }
        player.setAttached(storage, stack.split(1))
        flights[player.uuid] = Flight(model, player.inventory.selectedSlot, player.lookAngle.scale(speed))
        RecapService.recordTrigger(player, HunterPerks.FlyingAxe.id)
    }

    private fun advance(owner: ServerPlayer, f: Flight): Boolean {
        val level = owner.level()
        val model = f.model
        val axe = owner.getAttached(storage) ?: return false
        if (model.isRemoved || level !== model.level() || ++f.age > 70 ||
            PerkStateManager.get(owner.uuid)?.hasPerk(HunterPerks.FlyingAxe.id) != true) return false
        val from = model.position()
        model.xRot = (f.age * 44 % 360).toFloat()
        if (f.returning) {
            val home = owner.eyePosition.subtract(from)
            if (home.lengthSqr() <= 4.0) return false
            model.setPos(from.add(home.normalize().scale(2.0)))
            return true
        }
        val to = from.add(f.velocity)
        val next = BlockPos.containing(to)
        if (!level.worldBorder.isWithinBounds(next) || !level.hasChunk(next.x shr 4, next.z shr 4)) {
            f.returning = true
            return true
        }
        val block = level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner))
        val end = block.location
        val hit = ProjectileUtil.getEntityHitResult(level, model, from, end, AABB(from, end).inflate(0.6), {
            it is LivingEntity && it !== owner && it.isAlive && it.canBeHitByProjectile() &&
                !NecromancerService.isFollower(it) && (it !is Player ||
                owner.canHarmPlayer(it) && PerkStateManager.get(owner.uuid)?.hasPerk("summon_cursor") != true)
        }, 0.25f)
        val target = hit?.entity as? LivingEntity
        if (target != null) {
            val damage = axe.get(DataComponents.ATTRIBUTE_MODIFIERS)
                ?.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND) ?: 1.0
            target.hurtServer(level, owner.damageSources().thrown(model, owner), damage.toFloat())
        }
        model.setPos(hit?.location ?: end)
        f.velocity = f.velocity.scale(0.99).add(0.0, -0.045, 0.0)
        f.returning = target != null || block.type != HitResult.Type.MISS || f.age >= 16
        return true
    }

    fun recall(player: ServerPlayer) {
        val flight = flights.remove(player.uuid)
        flight?.model?.discard()
        val stack = player.removeAttached(storage) ?: return
        val inv = player.inventory
        if (flight != null && inv.getItem(flight.slot).isEmpty) inv.setItem(flight.slot, stack)
        else PerkEffects.giveStack(player, stack)
    }

    fun register() {
        storage = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "axe_in_flight")) {
            it.persistent(ItemStack.CODEC).copyOnDeath()
        }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            for ((id, flight) in flights.toMap()) {
                val player = server.playerList.getPlayer(id)
                if (player == null) flights.remove(id)?.model?.discard()
                else if (!advance(player, flight)) recall(player)
            }
        }
        ServerPlayConnectionEvents.JOIN.register { handler, _, _ -> recall(handler.player) }
        ServerPlayerEvents.LEAVE.register { recall(it) }
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, _ ->
            if (entity !is ServerPlayer) return@register
            flights.remove(entity.uuid)?.model?.discard()
            if (!entity.level().gameRules.get(GameRules.KEEP_INVENTORY)) {
                val stack = entity.getAttached(storage) ?: return@register
                if (entity.drop(stack.copy(), false, Prediction.SERVER_ONLY) != null) entity.removeAttached(storage)
            }
        }
        ServerPlayerEvents.AFTER_RESPAWN.register { _, player, _ -> recall(player) }
        ServerLifecycleEvents.SERVER_STOPPED.register { flights.clear() }
    }
}
