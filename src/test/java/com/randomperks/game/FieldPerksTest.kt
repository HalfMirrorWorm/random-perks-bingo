package com.randomperks.game

import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.*
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.data.registries.VanillaRegistries
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Blocks
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.*

class FieldPerksTest {
    @BeforeTest fun init() = TestItemRegistry.load()

    @Test fun `eleven additions use the intended rarity pools`() {
        val blue = listOf(DelverPerks.Salvage, DelverPerks.Trench, DelverPerks.Dowsing, SwiftPerks.Vault)
        val purple = listOf(DelverPerks.FineTouch, DelverPerks.AutoSmelt, DelverPerks.Prospector,
            ArtisanPerks.Extraction, HunterPerks.FlyingAxe, SwiftPerks.Climbing)
        assertTrue(blue.all { it.rarity == PerkRarity.BLUE })
        assertTrue(purple.all { it.rarity == PerkRarity.PURPLE })
        assertEquals(PerkRarity.GOLD, SummonPerks.Necromancer.rarity)
        val perks = blue + purple + SummonPerks.Necromancer
        assertEquals(11, perks.map { it.id }.distinct().size)
        assertTrue(perks.all { !it.icon().isEmpty && !it.isOneTime })
    }

    @Test fun `a silk copy removes fortune without changing the real tool`() {
        val enchants = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.ENCHANTMENT)
        val fortune = enchants.getOrThrow(Enchantments.FORTUNE)
        val silk = enchants.getOrThrow(Enchantments.SILK_TOUCH)
        val efficiency = enchants.getOrThrow(Enchantments.EFFICIENCY)
        val held = ItemStack(Items.DIAMOND_PICKAXE)
        held.enchant(fortune, 3)
        held.enchant(efficiency, 4)
        held.damageValue = 58
        val copy = MiningProducts.preciseCopy(held, silk)
        assertEquals(1, copy.enchantments.getLevel(silk))
        assertEquals(0, copy.enchantments.getLevel(fortune))
        assertEquals(4, copy.enchantments.getLevel(efficiency))
        assertEquals(58, copy.damageValue)
        assertEquals(0, held.enchantments.getLevel(silk))
        assertEquals(3, held.enchantments.getLevel(fortune))
    }

    @Test fun `smelting scales with actual fortune drops and splits legal stacks`() {
        val result = ItemStack(Items.COPPER_INGOT, 2)
        val stacks = MiningProducts.batches(36, result)
        assertEquals(listOf(64, 8), stacks.map { it.count })
        assertTrue(stacks.all { it.item === Items.COPPER_INGOT })
        assertEquals(2, result.count)
        assertTrue(MiningProducts.batches(1, ItemStack.EMPTY).isEmpty())
    }

    @Test fun `primary materials are returned in full even for a shovel with more sticks than metal`() {
        for ((tool, count) in listOf(Items.IRON_SHOVEL to 1, Items.IRON_AXE to 3,
                Items.IRON_PICKAXE to 3, Items.IRON_CHESTPLATE to 8, Items.IRON_LEGGINGS to 7)) {
            val inputs = List(count) { ItemStack(Items.IRON_INGOT) } + List(2) { ItemStack(Items.STICK) }
            val refund = assertNotNull(MaterialRecovery.primary(ItemStack(tool), inputs))
            assertSame(Items.IRON_INGOT, refund.item)
            assertEquals(count, refund.count)
        }
        assertNull(MaterialRecovery.primary(ItemStack(Items.ELYTRA), emptyList()))
        val fishing = MaterialRecovery.primary(ItemStack(Items.CARROT_ON_A_STICK),
            listOf(ItemStack(Items.FISHING_ROD), ItemStack(Items.CARROT)))
        assertSame(Items.CARROT, fishing?.item)
    }

    @Test fun `grindstone combines removed enchants at highest level without curses`() {
        val lookup = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.ENCHANTMENT)
        val curse = lookup.getOrThrow(Enchantments.VANISHING_CURSE)
        val sharp = lookup.getOrThrow(Enchantments.SHARPNESS)
        val unbreaking = lookup.getOrThrow(Enchantments.UNBREAKING)
        val a = ItemStack(Items.DIAMOND_SWORD).apply { enchant(sharp, 2); enchant(curse, 1) }
        val b = ItemStack(Items.DIAMOND_SWORD).apply { enchant(sharp, 4); enchant(unbreaking, 3) }
        val book = assertNotNull(MaterialRecovery.extract(listOf(a, b)) { it == curse })
        assertSame(Items.ENCHANTED_BOOK, book.item)
        val saved = assertNotNull(book.get(DataComponents.STORED_ENCHANTMENTS))
        assertEquals(4, saved.getLevel(sharp))
        assertEquals(3, saved.getLevel(unbreaking))
        assertEquals(0, saved.getLevel(curse))
        assertNull(MaterialRecovery.extract(listOf(a)) { true })
        assertNull(MaterialRecovery.extract(listOf(ItemStack.EMPTY)) { false })
    }

    @Test fun `other vein skips the whole connected cluster even across diagonals`() {
        val origin = BlockPos.ZERO
        val other = BlockPos(4, -1, 4)
        val ores = setOf(origin.above(), BlockPos(1, 2, 1), BlockPos(2, 2, 2), other)
        assertEquals(setOf(other), OreSurvey.otherVein(origin, ores))
        assertTrue(OreSurvey.otherVein(origin, ores - other).isEmpty())
        assertEquals(0, OreSurvey.heading(0.0, -2.0))
        assertEquals(1, OreSurvey.heading(2.0, -2.0))
        assertEquals(4, OreSurvey.heading(0.0, 2.0))
        assertEquals(6, OreSurvey.heading(-2.0, 0.0))
    }

    @Test fun `vault is sprint only and preserves larger steps`() {
        assertEquals(0.6f, TerrainMovement.height(0.6f, false))
        assertEquals(2f, TerrainMovement.height(0.6f, true))
        assertEquals(3f, TerrainMovement.height(3f, true))
    }

    @Test fun `axe requires a half second charge with capped flight speed`() {
        assertEquals(0.0, FlyingAxeService.speed(9))
        assertTrue(FlyingAxeService.speed(10) > 0)
        assertTrue(FlyingAxeService.speed(20) > FlyingAxeService.speed(10))
        assertEquals(FlyingAxeService.speed(20), FlyingAxeService.speed(90))
    }

    @Test fun `only new hostile non bosses can occupy one of five follower slots`() {
        assertTrue(NecromancerService.allowed(true, false, false, 4))
        assertFalse(NecromancerService.allowed(true, false, false, 5))
        assertFalse(NecromancerService.allowed(true, true, false, 0))
        assertFalse(NecromancerService.allowed(false, false, false, 0))
        assertFalse(NecromancerService.allowed(true, false, true, 0))
    }

    @Test fun `mixin targets and the single break callback match the game jar`() {
        fun methods(name: String) = ClassFile.of().parse(checkNotNull(javaClass.getResourceAsStream(
            "/net/minecraft/$name.class")).use { it.readBytes() }).methods()
        val stack = methods("world/item/ItemStack")
        val apply = stack.single { it.methodName().equalsString("applyDamage") }
        assertEquals(1, apply.code().orElseThrow().filterIsInstance<InvokeInstruction>().count {
            it.owner().asInternalName() == "java/util/function/Consumer" && it.name().equalsString("accept")
        })
        for (name in listOf("use", "releaseUsing", "getUseDuration", "getUseAnimation"))
            assertEquals(1, stack.count { it.methodName().equalsString(name) })
        val slot = methods("world/inventory/GrindstoneMenu$4").single { it.methodName().equalsString("onTake") }
        assertEquals("(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;)V", slot.methodType().stringValue())
        val living = methods("world/entity/LivingEntity")
        for (name in listOf("maxUpStep", "onClimbable")) assertEquals(1, living.count { it.methodName().equalsString(name) })
        val mode = methods("server/level/ServerPlayerGameMode")
        for (name in listOf("handleBlockBreakAction", "destroyBlock")) assertEquals(1, mode.count { it.methodName().equalsString(name) })
    }
}
