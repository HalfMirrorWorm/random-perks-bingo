package com.randomperks.game

import com.randomperks.mixin.LootAccess
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.perk.content.SummonPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseEntityCallback
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.*
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.storage.loot.LootTable
import net.minecraft.world.level.storage.loot.entries.*
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.WeakHashMap

object BeastService {
    private data class Bond(val owner: UUID, val pet: Boolean)
    private val bonds = mutableMapOf<Mob, Bond>()
    private val food = WeakHashMap<LootTable, Set<Item>>()

    @JvmStatic
    fun controlled(mob: Mob) = !mob.level().isClientSide && mob in bonds
    fun owner(mob: Mob): UUID? = bonds[mob]?.takeIf { it.pet }?.owner
    fun tamed(entity: Entity) = entity is Mob && bonds[entity]?.pet == true
    internal fun count(owner: UUID, pet: Boolean) = bonds.count { (mob, bond) ->
        bond.owner == owner && bond.pet == pet && mob.isAlive && !mob.isRemoved
    }
    fun clear(owner: UUID, pet: Boolean) { bonds.entries.removeIf { it.value == Bond(owner, pet) } }
    fun clearAll() { bonds.clear(); food.clear() }

    private fun collect(table: LootTable, visited: MutableSet<LootTable>, result: MutableSet<Item>) {
        if (!visited.add(table)) return
        fun walk(entry: LootPoolEntryContainer) {
            when (entry) {
                is LootItem -> result.add((entry as LootAccess.Drop).`randomperks$item`().value())
                is CompositeEntryBase -> (entry as LootAccess.Children).`randomperks$children`().forEach(::walk)
                is NestedLootTable -> (entry as LootAccess.Tables).`randomperks$tables`().forEach { collect(it.value(), visited, result) }
            }
        }
        for (pool in (table as LootAccess.Pools).`randomperks$pools`()) pool.entries.forEach(::walk)
    }

    private fun diet(player: ServerPlayer, mob: Mob): Set<Item> {
        val key = mob.lootTable.orElse(null) ?: return emptySet()
        val table = player.level().getServer().reloadableRegistries().getLootTable(key)
        return food.getOrPut(table) { mutableSetOf<Item>().also { collect(table, mutableSetOf(), it) } }
    }

    private fun use(player: Player, mob: Mob, hand: InteractionHand): InteractionResult {
        if (!PerkControls.allowed(player) || !mob.isAlive || player.level() !== mob.level() ||
            !player.isWithinEntityInteractionRange(mob, 0.0) || !player.hasLineOfSight(mob)) return InteractionResult.PASS
        val stack = player.getItemInHand(hand)
        val id = when {
            mob is Animal && mob.isBaby && !mob.isAgeLocked && stack.`is`(Items.BONE_MEAL) -> HarvestPerks.BoneGrowth.id
            hand != InteractionHand.MAIN_HAND || PerkBoss.isBoss(mob.javaClass) -> return InteractionResult.PASS
            mob is Enemy && player.isShiftKeyDown && stack.isEmpty -> SummonPerks.Hypnotist.id
            !stack.isEmpty && !player.isShiftKeyDown -> SummonPerks.BeastTamer.id
            else -> return InteractionResult.PASS
        }
        if (player !is ServerPlayer) {
            // 驯服必须由服务端读取战利品表，客户端不抢占原版的普通交互。
            return if (id != SummonPerks.BeastTamer.id && ClientPerkFlags.has(id))
                InteractionResult.SUCCESS else InteractionResult.PASS
        }
        if (PerkStateManager.get(player.uuid)?.hasPerk(id) != true ||
            NecromancerService.isFollower(mob) || CarryService.isCarried(mob)) return InteractionResult.PASS
        if (id == HarvestPerks.BoneGrowth.id) {
            (mob as Animal).age = 0
            if (mob.isBaby) return InteractionResult.PASS
            stack.consume(1, player)
            player.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, mob.x, mob.eyeY, mob.z, 12, 0.4, 0.3, 0.4, 0.03)
        } else {
            val tame = id == SummonPerks.BeastTamer.id
            val old = bonds[mob]
            if (old?.pet == true || old != null && !tame || mob is OwnableEntity && mob.ownerReference != null ||
                mob.isPassenger || mob.isVehicle || mob.isNoAi) return InteractionResult.PASS
            if (tame) {
                if (stack.item !in diet(player, mob)) return InteractionResult.PASS
                stack.consume(1, player)
            }
            mob.navigation.stop()
            mob.target = null
            mob.setLastHurtByMob(null)
            mob.isAggressive = false
            bonds[mob] = Bond(player.uuid, tame)
            val label = if (tame) "tame" else "pacify"
            player.sendSystemMessage(Component.translatable("random-perks-bingo.field.$label", mob.name), true)
            player.level().sendParticles(if (tame) ParticleTypes.HEART else ParticleTypes.ENCHANT,
                mob.x, mob.eyeY, mob.z, 8, 0.35, 0.3, 0.35, 0.05)
        }
        RecapService.recordTrigger(player, id)
        return InteractionResult.SUCCESS
    }

    private fun follow(mob: Mob, owner: ServerPlayer, tick: Int) {
        if (CombatSkills.stunned(mob) || MagnetService.held(mob) || mob.isPassenger) return
        val level = owner.level()
        val enemy = level.getEntitiesOfClass(Mob::class.java, owner.boundingBox.inflate(10.0)) {
            it is Enemy && it !== mob && it.isAlive && !it.isAlliedTo(owner) && !controlled(it) &&
                !NecromancerService.isFollower(it) && !it.isInvulnerable &&
                (it !is NeutralMob || it.target === owner) && (it !is OwnableEntity || it.ownerReference == null)
        }.minByOrNull { it.distanceToSqr(owner) }
        // 驯兽师接管移动和攻击的狼也使用同一份狼群加成。
        val factor = if (mob is net.minecraft.world.entity.animal.wolf.Wolf)
            1.0 + NightAndPack.bonus(NightAndPack.packSize(owner.uuid)) else 1.0
        val goal = enemy ?: owner
        val delta = goal.position().subtract(mob.position())
        val reach = if (enemy == null) 2.5 else (mob.bbWidth + enemy.bbWidth) / 2 + 1.1
        mob.lookAt(goal, 45f, 30f)
        if (mob.distanceToSqr(owner) > 24 * 24) {
            val pos = owner.position().subtract(Vec3.directionFromRotation(0f, owner.yRot).scale(1.8))
            if (level.noCollision(mob, mob.boundingBox.move(pos.subtract(mob.position())))) mob.setPos(pos)
        } else if (delta.lengthSqr() > reach * reach) {
            val dir = Vec3(delta.x, 0.0, delta.z).normalize().scale(minOf(delta.length(), 0.38 * factor))
            mob.move(MoverType.SELF, if (mob.horizontalCollision && mob.onGround()) dir.add(0.0, 0.55, 0.0) else dir)
        } else if (enemy != null && tick % 20 == 0 && mob.hasLineOfSight(enemy)) {
            enemy.hurtServer(level, mob.damageSources().mobAttack(mob), (4.0 * factor).toFloat())
        }
    }

    private val hinted = WeakHashMap<ServerPlayer, Int>()
    private fun hint(p: ServerPlayer) {
        if (!RiskPerks.has(p, SummonPerks.BeastTamer.id) || !PerkControls.allowed(p)) return
        val eye = p.eyePosition
        val end = eye.add(p.lookAngle.scale(6.0))
        val mob = p.level().getEntitiesOfClass(Mob::class.java, p.boundingBox.inflate(6.0)) {
            it.isAlive && it.boundingBox.inflate(0.1).clip(eye, end).isPresent
        }.minByOrNull { it.distanceToSqr(p) }
        if (mob == null) { hinted.remove(p); return }
        if (hinted[p] == mob.id || controlled(mob) || NecromancerService.isFollower(mob) ||
            PerkBoss.isBoss(mob.javaClass) || !p.hasLineOfSight(mob) || mob.isNoAi ||
            mob is OwnableEntity && mob.ownerReference != null) return
        hinted[p] = mob.id
        val item = diet(p, mob).firstOrNull() ?: return
        p.sendSystemMessage(Component.translatable("random-perks-bingo.balance.diet", mob.name, ItemStack(item).hoverName), true)
    }

    fun register() {
        UseEntityCallback.EVENT.register { player, _, hand, entity, _ ->
            if (entity is Mob) use(player, entity, hand) else InteractionResult.PASS
        }
        ServerLivingEntityEvents.AFTER_DAMAGE.register { victim, _, _, taken, _ ->
            if (taken > 0f && victim is Mob && bonds[victim]?.pet == false) {
                bonds.remove(victim)
                (victim.level() as? ServerLevel)?.sendParticles(ParticleTypes.CRIT, victim.x, victim.eyeY,
                    victim.z, 7, 0.2, 0.15, 0.2, 0.1)
            }
        }
        ServerLivingEntityEvents.ALLOW_DAMAGE.register { victim, source, _ ->
            val mob = source.entity as? Mob
            val bond = mob?.let { bonds[it] }
            bond == null || bond.pet && victim is Enemy && !tamed(victim)
        }
        ServerPlayerEvents.LEAVE.register { p -> bonds.entries.removeIf { it.value.owner == p.uuid } }
        ServerLifecycleEvents.SERVER_STOPPED.register { clearAll() }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            if (server.tickCount % 10 == 0) server.playerList.players.forEach(::hint)
            if (server.tickCount % 2 == 0) for ((mob, bond) in bonds.toList()) {
                val owner = server.playerList.getPlayer(bond.owner)
                if (!mob.isAlive || owner == null || owner.level() !== mob.level()) bonds.remove(mob)
                else if (bond.pet && PerkTargets.isActive(owner)) follow(mob, owner, server.tickCount)
                else if (!bond.pet && server.tickCount % 30 == 0)
                    owner.level().sendParticles(ParticleTypes.ENCHANT, mob.x, mob.eyeY + 0.3, mob.z, 3, 0.2, 0.1, 0.2, 0.05)
            }
        }
    }
}
