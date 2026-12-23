package com.randomperks.game

import com.mojang.serialization.Codec
import com.randomperks.RandomPerksMod
import com.randomperks.effect.PerkEffects
import com.randomperks.perk.content.ArtisanPerks
import com.randomperks.recap.RecapService
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.shapes.CollisionContext

object TemporaryTerrain {
    const val STEP_TICKS = 600L
    const val FREEZE_TICKS = 40
    private const val MARK = "rp_air_step"
    private val perk get() = ArtisanPerks.AirSteps.id
    // 到期刻为正表示屏障，为负表示临时冰。世界与背包各自记录，回收无需加载远处区块。
    private lateinit var cells: AttachmentType<Map<String, Long>>
    private lateinit var returns: AttachmentType<List<Long>>

    internal fun stack(count: Int) = ItemStack(Items.BARRIER, count).apply {
        set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply { putBoolean(MARK, true) }))
        set(DataComponents.CUSTOM_NAME, Component.translatable("random-perks-bingo.perk.artisan_air_steps.name"))
    }

    @JvmStatic fun marked(stack: ItemStack) = stack.`is`(Items.BARRIER) &&
        stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.getBooleanOr(MARK, false) == true

    fun give(p: ServerPlayer) = PerkEffects.giveStack(p, stack(16))

    private fun permitted(p: ServerPlayer, pos: BlockPos): Boolean {
        val level = p.level()
        return p.mayBuild() && level.isInsideBuildHeight(pos) && level.hasChunk(pos.x shr 4, pos.z shr 4) &&
            level.worldBorder.isWithinBounds(pos) && p.mayInteract(level, pos)
    }

    private fun use(p: Player, hand: InteractionHand, hit: BlockHitResult?): InteractionResult {
        val item = p.getItemInHand(hand)
        if (!marked(item)) return InteractionResult.PASS
        if (!RiskPerks.has(p, perk) || p.isSpectator || CombatSkills.stunned(p)) return InteractionResult.FAIL
        if (p !is ServerPlayer) return InteractionResult.SUCCESS
        val level = p.level()
        val pos = when {
            hit != null -> hit.blockPos.relative(hit.direction)
            p.lookAngle.y < -0.75 -> p.blockPosition().below()
            else -> BlockPos.containing(p.eyePosition.add(p.lookAngle.scale(3.0)))
        }
        val state = Blocks.BARRIER.defaultBlockState()
        if (!permitted(p, pos) || !p.isWithinBlockInteractionRange(pos, 1.0) || !level.getBlockState(pos).isAir ||
            !level.isUnobstructed(state, pos, CollisionContext.empty()) || !level.setBlockAndUpdate(pos, state))
            return InteractionResult.FAIL
        val due = level.gameTime + STEP_TICKS
        level.setAttached(cells, level.getAttached(cells).orEmpty() + (pos.asLong().toString() to due))
        item.shrink(1)
        p.setAttached(returns, p.getAttached(returns).orEmpty() + due)
        RecapService.recordTrigger(p, perk)
        return InteractionResult.SUCCESS
    }

    @JvmStatic fun canFreeze(p: ServerPlayer, victim: LivingEntity) = victim !is Player ||
        (p.canHarmPlayer(victim) && PerkStateManager.get(p.uuid)?.hasPerk("summon_cursor") != true)

    @JvmStatic fun freeze(victim: LivingEntity) {
        if (!victim.isAlive) return
        CombatSkills.disable(victim, FREEZE_TICKS)
        victim.ticksFrozen = maxOf(victim.ticksFrozen, FREEZE_TICKS * 2)
        (victim.level() as? ServerLevel)?.sendParticles(ParticleTypes.SNOWFLAKE, victim.x, victim.eyeY, victim.z,
            18, 0.45, 0.45, 0.45, 0.05)
    }

    @JvmStatic fun freezeSurface(snow: Snowball): Boolean {
        val level = snow.level() as? ServerLevel ?: return false
        if (!PerkBoostQuery.isBigSnowball(snow) || snow.isInWater || snow.deltaMovement.y >= 0) return false
        val owner = snow.owner as? ServerPlayer ?: return false
        if (owner.level() !== level) return false
        val start = snow.position()
        val hit = level.clip(ClipContext(start, start.add(snow.deltaMovement), ClipContext.Block.COLLIDER,
            ClipContext.Fluid.SOURCE_ONLY, snow))
        if (hit.type != HitResult.Type.BLOCK || !level.getBlockState(hit.blockPos).`is`(Blocks.WATER)) return false
        val newCells = mutableMapOf<String, Long>()
        for (x in -1..1) for (z in -1..1) {
            val pos = hit.blockPos.offset(x, 0, z)
            if (!permitted(owner, pos)) continue
            val water = level.getBlockState(pos)
            if (!water.`is`(Blocks.WATER) || !water.fluidState.isSource || !level.getBlockState(pos.above()).isAir) continue
            if (level.setBlock(pos, Blocks.FROSTED_ICE.defaultBlockState(), Block.UPDATE_ALL))
                newCells[pos.asLong().toString()] = -(level.gameTime + 200L)
        }
        if (newCells.isEmpty()) return false
        level.setAttached(cells, level.getAttached(cells).orEmpty() + newCells)
        level.sendParticles(ParticleTypes.SNOWFLAKE, hit.location.x, hit.location.y, hit.location.z, 24, 1.0, 0.2, 1.0, 0.05)
        snow.discard()
        return true
    }

    internal fun restore(current: Block, expiry: Long): Block? = when {
        expiry > 0 && current === Blocks.BARRIER -> Blocks.AIR
        expiry < 0 && current === Blocks.FROSTED_ICE -> Blocks.WATER
        else -> null
    }

    private fun expire(level: ServerLevel, reset: Boolean) {
        val current = level.getAttached(cells) ?: return
        if (!reset && current.values.none { kotlin.math.abs(it) <= level.gameTime }) return
        val next = current.toMutableMap()
        for ((key, deadline) in current) {
            if (!reset && kotlin.math.abs(deadline) > level.gameTime) continue
            val pos = BlockPos.of(key.toLong())
            if (!level.hasChunk(pos.x shr 4, pos.z shr 4)) {
                if (reset) next[key] = if (deadline > 0) 1L else -1L
                continue
            }
            val block = restore(level.getBlockState(pos).block, deadline)
            if (block == null || level.setBlockAndUpdate(pos, block.defaultBlockState())) next.remove(key)
        }
        if (next.isEmpty()) level.removeAttached(cells)
        else if (next != current) level.setAttached(cells, next)
    }

    fun reset(server: MinecraftServer) {
        if (!::cells.isInitialized) return
        server.allLevels.forEach { expire(it, true) }
        server.playerList.players.forEach { it.removeAttached(returns) }
    }

    fun register() {
        cells = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "temporary_cells")) {
            it.persistent(Codec.unboundedMap(Codec.STRING, Codec.LONG))
        }
        returns = AttachmentRegistry.create(Identifier.fromNamespaceAndPath(RandomPerksMod.MOD_ID, "step_returns")) {
            it.persistent(Codec.LONG.listOf()).copyOnDeath()
        }
        UseBlockCallback.EVENT.register { p, _, hand, hit -> use(p, hand, hit) }
        UseItemCallback.EVENT.register { p, _, hand -> use(p, hand, null) }
        ServerTickEvents.END_SERVER_TICK.register { server ->
            for (level in server.allLevels) expire(level, false)
            for (p in server.playerList.players) {
                val due = p.getAttached(returns) ?: continue
                if (!PerkTargets.isActive(p)) continue
                val left = due.filter { it > p.level().gameTime }
                if (left.size == due.size) continue
                if (left.isEmpty()) p.removeAttached(returns) else p.setAttached(returns, left)
                if (RiskPerks.has(p, perk)) repeat(due.size - left.size) { PerkEffects.giveStack(p, stack(1)) }
            }
        }
    }
}
