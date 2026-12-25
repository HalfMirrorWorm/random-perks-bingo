package com.randomperks.game.cursor

import com.randomperks.effect.PerkEffects
import com.randomperks.game.*
import com.randomperks.game.cursor.CursorSurvey.Use
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.state.PerkStateManager
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents
import net.minecraft.advancements.triggers.CriteriaTriggers
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.*
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.animal.fish.AbstractFish
import net.minecraft.world.entity.animal.sheep.Sheep
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.context.UseOnContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.BucketPickup
import net.minecraft.world.level.block.entity.BrushableBlockEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3

internal data class Target(
    val task: CursorTask, val icon: Item, val duration: Int,
    val site: CursorSurvey.Site? = null, val entity: Entity? = null,
    val recycled: Item? = null,
) {
    fun location(player: ServerPlayer) = entity?.position() ?: site?.pos?.let(Vec3::atCenterOf)
        ?: player.position().add(0.0, 2.1, 0.0)
}

internal object CursorActions {
    fun offLimits(mob: Mob) = mob.hasCustomName() || mob.isLeashed || mob.isPassenger || mob.isVehicle ||
        mob is OwnableEntity && mob.ownerReference != null || BeastService.controlled(mob) ||
        NecromancerService.isFollower(mob) || CarryService.isCarried(mob) || PerkBoss.isBoss(mob.javaClass)

    fun reachable(p: ServerPlayer, mob: Mob) = mob.level() === p.level() && mob.isAlive && !mob.isRemoved &&
        p.level().isPositionEntityTicking(mob.blockPosition()) && !mob.isInvulnerable && mob.isAttackable && mob.distanceToSqr(p) <= CursorSurvey.RANGE_SQR &&
        !mob.isAlliedTo(p) && !offLimits(mob)

    fun hostile(p: ServerPlayer, mob: Mob) = mob is Enemy && reachable(p, mob) &&
        (mob.target === p || mob !is NeutralMob && p.hasLineOfSight(mob))

    fun prey(type: EntityType<*>): List<Item> = when (type) {
        EntityTypes.COW, EntityTypes.MOOSHROOM -> listOf(Items.LEATHER, Items.BEEF)
        EntityTypes.HORSE, EntityTypes.DONKEY -> listOf(Items.LEATHER)
        EntityTypes.CHICKEN -> listOf(Items.FEATHER, Items.CHICKEN)
        EntityTypes.SKELETON, EntityTypes.STRAY, EntityTypes.BOGGED, EntityTypes.PARCHED -> listOf(Items.BONE, Items.ARROW)
        EntityTypes.ZOMBIE, EntityTypes.HUSK -> listOf(Items.ROTTEN_FLESH)
        EntityTypes.CREEPER -> listOf(Items.GUNPOWDER)
        EntityTypes.SPIDER, EntityTypes.CAVE_SPIDER -> listOf(Items.STRING, Items.SPIDER_EYE)
        EntityTypes.ENDERMAN -> listOf(Items.ENDER_PEARL)
        EntityTypes.SLIME -> listOf(Items.SLIME_BALL)
        EntityTypes.BLAZE -> listOf(Items.BLAZE_ROD)
        EntityTypes.RABBIT -> listOf(Items.RABBIT_HIDE, Items.RABBIT_FOOT, Items.RABBIT)
        EntityTypes.SQUID -> listOf(Items.INK_SAC)
        EntityTypes.GLOW_SQUID -> listOf(Items.GLOW_INK_SAC)
        EntityTypes.PIG -> listOf(Items.PORKCHOP)
        EntityTypes.SHEEP -> listOf(Items.MUTTON)
        EntityTypes.HOGLIN -> listOf(Items.PORKCHOP, Items.LEATHER)
        EntityTypes.COD -> listOf(Items.COD)
        EntityTypes.SALMON -> listOf(Items.SALMON)
        EntityTypes.TROPICAL_FISH -> listOf(Items.TROPICAL_FISH)
        EntityTypes.PUFFERFISH -> listOf(Items.PUFFERFISH)
        EntityTypes.DROWNED -> listOf(Items.ROTTEN_FLESH)
        EntityTypes.GUARDIAN, EntityTypes.ELDER_GUARDIAN -> listOf(Items.PRISMARINE_SHARD, Items.PRISMARINE_CRYSTALS)
        EntityTypes.WITHER_SKELETON -> listOf(Items.BONE, Items.COAL, Items.WITHER_SKELETON_SKULL)
        EntityTypes.MAGMA_CUBE -> listOf(Items.MAGMA_CREAM)
        EntityTypes.GHAST -> listOf(Items.GHAST_TEAR, Items.GUNPOWDER)
        EntityTypes.BREEZE -> listOf(Items.BREEZE_ROD)
        else -> emptyList()
    }

    private fun wool(sheep: Sheep): Item = Items.WOOL.pick(sheep.color)

    fun products(mob: Mob, tools: List<ItemStack>, growth: Boolean): List<Pair<Item, Item>> = buildList {
        if (mob.isBaby) {
            if (growth && mob is net.minecraft.world.entity.animal.Animal && !mob.isAgeLocked &&
                tools.any { it.`is`(Items.BONE_MEAL) }) {
                if (mob is Sheep && tools.any { it.`is`(Items.SHEARS) }) add(wool(mob) to Items.BONE_MEAL)
                if (mob.type == EntityTypes.COW && tools.any { it.`is`(Items.BUCKET) }) add(Items.MILK_BUCKET to Items.BONE_MEAL)
            }
            return@buildList
        }
        if (mob is AbstractFish && mob.fromBucket()) return@buildList
        for (drop in prey(mob.type)) add(drop to Items.AIR)
        if (mob is Sheep && !mob.isSheared)
            add(wool(mob) to if (tools.any { it.`is`(Items.SHEARS) }) Items.SHEARS else Items.AIR)
        if (mob.type == EntityTypes.COW || mob.type == EntityTypes.MOOSHROOM) add(Items.MILK_BUCKET to Items.BUCKET)
        if (mob is AbstractFish && !mob.fromBucket()) add(mob.bucketItemStack.item to Items.WATER_BUCKET)
    }

    internal fun weapon(stacks: List<ItemStack>): ItemStack = stacks
        .filter { it.`is`(ItemTags.SWORDS) || it.`is`(ItemTags.AXES) }
        .maxByOrNull { damage(it) } ?: ItemStack.EMPTY

    fun damage(stack: ItemStack) = stack.get(DataComponents.ATTRIBUTE_MODIFIERS)
        ?.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND) ?: 1.0

    fun pickup(p: ServerPlayer, drop: ItemEntity): Boolean {
        if (!drop.isAlive || drop.level() !== p.level() || drop.hasPickUpDelay() ||
            drop.owner != null && drop.owner !== p || drop.distanceToSqr(p) > CursorSurvey.RANGE_SQR) return false
        val count = drop.item.count
        drop.playerTouch(p)
        return drop.isRemoved || drop.item.count < count
    }

    /** 只携回本次动作中新出现的真实掉落实体，背包放不下仍留在原地。 */
    fun collectNew(p: ServerPlayer, pos: Vec3, accepts: (Item) -> Boolean = { true }, action: () -> Boolean): Item? {
        val area = AABB.ofSize(pos, 4.0, 4.0, 4.0)
        fun drops() = p.level().getEntitiesOfClass(ItemEntity::class.java, area) { it.isAlive }
        val previous = drops().mapTo(hashSetOf()) { it.id }
        if (!action()) return null
        var carried = Items.AIR
        for (drop in drops()) {
            if (drop.id in previous || drop.owner != null || drop.tickCount != 0) continue
            val item = drop.item.item
            if (!accepts(item)) continue
            drop.setNoPickUpDelay()
            if (pickup(p, drop)) carried = item else drop.setDefaultPickUpDelay()
        }
        return carried
    }

    fun animal(p: ServerPlayer, mob: Mob, tool: ItemStack): Boolean {
        if (!reachable(p, mob) || !p.hasLineOfSight(mob) || !p.mayInteract(p.level(), mob.blockPosition())) return false
        if (tool.`is`(Items.BONE_MEAL) && mob is net.minecraft.world.entity.animal.Animal && mob.isBaby &&
            !mob.isAgeLocked && PerkStateManager.get(p.uuid)?.hasPerk(HarvestPerks.BoneGrowth.id) == true) {
            mob.age = 0
            if (mob.isBaby) return false
            tool.consume(1, p)
            return true
        }
        if (mob.isBaby) return false
        if (mob is Sheep && mob.readyForShearing() && tool.`is`(Items.SHEARS)) {
            mob.shear(p.level(), SoundSource.PLAYERS, tool)
            tool.hurtAndBreak(1, p, EquipmentSlot.MAINHAND)
            return true
        }
        if (mob is AbstractFish && !mob.fromBucket() && tool.`is`(Items.WATER_BUCKET)) {
            val bucket = mob.bucketItemStack
            mob.saveToBucketTag(bucket)
            mob.discard()
            tool.shrink(1)
            CriteriaTriggers.FILLED_BUCKET.trigger(p, bucket)
            PerkEffects.giveStack(p, bucket)
            return true
        }
        if ((mob.type == EntityTypes.COW || mob.type == EntityTypes.MOOSHROOM) && tool.`is`(Items.BUCKET)) {
            tool.shrink(1)
            PerkEffects.giveStack(p, ItemStack(Items.MILK_BUCKET))
            return true
        }
        return false
    }

    fun brush(p: ServerPlayer, pos: BlockPos, brush: ItemStack): Boolean {
        if (!brush.`is`(Items.BRUSH) || !CursorSurvey.accessible(p, pos)) return false
        val level = p.level()
        val sand = level.getBlockEntity(pos) as? BrushableBlockEntity ?: return false
        if (!sand.brush(level.gameTime, level, p, Direction.UP, brush)) return false
        brush.hurtAndBreak(1, p, EquipmentSlot.MAINHAND)
        return true
    }

    fun block(p: ServerPlayer, site: CursorSurvey.Site, item: Item, tool: ItemStack, survey: CursorSurvey): Boolean {
        val level = p.level()
        val pos = site.pos
        if (!CursorSurvey.accessible(p, pos) || !site.matches(level.getBlockState(pos)) || tool.item !== site.tool) return false
        val state = site.state
        val perks = PerkStateManager.get(p.uuid) ?: return false
        if (site.use in listOf(Use.MINE, Use.SILK, Use.SMELT, Use.SLICE)) {
            if (site.use == Use.SMELT && !perks.hasPerk(com.randomperks.perk.content.DelverPerks.AutoSmelt.id)) return false
            if (site.use == Use.SLICE && ResourceLimits.placedFruit(level, pos)) return false
            if (!survey.mine(p, site, item, tool)) return false
            if (site.use == Use.SLICE && perks.hasPerk(HarvestPerks.FruitNinja.id))
                GardenService.fruit(state.block)?.let { PerkEffects.giveStack(p, ItemStack(it)) }
            return true
        }
        if (site.use == Use.CUT && perks.hasPerk(HarvestPerks.Cuttings.id)) {
            val sapling = GardenService.sapling(state.block) ?: return false
            tool.hurtAndBreak(1, p, EquipmentSlot.MAINHAND)
            PerkEffects.giveStack(p, ItemStack(sapling))
            return true
        }
        if (site.use == Use.HARDEN) return CursorConcrete.harden(p, site, item, tool)
        if (site.use == Use.BERRIES || site.use == Use.CARVE) {
            val hit = BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false)
            if (site.use == Use.BERRIES) return state.useWithoutItem(level, p, hit).consumesAction()
            return tool.`is`(Items.SHEARS) && state.useItemOn(tool, level, p, InteractionHand.MAIN_HAND, hit).consumesAction()
        }
        if (site.use == Use.WATER || site.use == Use.LAVA || site.use == Use.POWDER) {
            if (site.use != Use.POWDER && !state.fluidState.isSource || !tool.`is`(Items.BUCKET)) return false
            if (!PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, p, pos, state, null)) return false
            val bucket = (state.block as? BucketPickup)?.pickupBlock(p, level, pos, state) ?: return false
            if (bucket.isEmpty) return false
            tool.shrink(1)
            PerkEffects.giveStack(p, bucket)
            return true
        }
        if (site.use == Use.BOTTLE && state.block === Blocks.WATER && tool.`is`(Items.GLASS_BOTTLE)) {
            tool.shrink(1)
            PerkEffects.giveStack(p, PotionContents.createItemStack(Items.POTION, Potions.WATER))
            return true
        }
        if (site.use == Use.BRUSH) return brush(p, pos, tool)
        if (site.use == Use.PLANT && (!level.getBlockState(pos.above()).isAir || !p.mayInteract(level, pos.above()))) return false
        if (site.use !in listOf(Use.STRIP, Use.GROW, Use.TILL, Use.PLANT)) return false
        val hit = BlockHitResult(Vec3.atCenterOf(pos).add(0.0, 0.5, 0.0), Direction.UP, pos, false)
        val used = tool.useOn(UseOnContext(level, p, InteractionHand.MAIN_HAND, tool, hit)).consumesAction()
        if (used && site.use == Use.STRIP && level.getBlockState(pos).block.asItem() === item)
            survey.rememberStripped(pos, level.getBlockState(pos), level.gameTime)
        return used
    }
}
