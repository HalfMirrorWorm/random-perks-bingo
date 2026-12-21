package com.randomperks.game

import com.randomperks.mixin.ConsumableBoostMixin
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.HarvestPerks
import com.randomperks.perk.content.SwiftPerks
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.Consumable
import org.spongepowered.asm.mixin.injection.Inject
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.*

class WolfDownTest {
    private val perk = HarvestPerks.WolfDown
    private val owned = mutableSetOf(perk.id)

    @BeforeTest fun setup() = TestItemRegistry.load()

    @Test fun `instant food is a passive purple harvest perk`() {
        assertEquals(PerkRarity.PURPLE, perk.rarity)
        assertEquals(PerkArchetype.HARVEST, perk.archetype)
        assertFalse(perk.isOneTime)
        assertTrue(perk.icon().`is`(Items.COOKED_PORKCHOP))
    }

    @Test fun `foods retain their original components and stack until consumption`() {
        for (item in listOf(Items.BREAD, Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE, Items.CHORUS_FRUIT,
            Items.MUSHROOM_STEW, Items.SUSPICIOUS_STEW, Items.HONEY_BOTTLE)) {
            val stack = ItemStack(item)
            val before = stack.copy()
            assertTrue(perk.applies(stack, owned::contains), item.toString())
            assertFalse(perk.applies(stack) { false })
            assertTrue(ItemStack.matches(before, stack))
        }
        assertNotNull(ItemStack(Items.CHORUS_FRUIT).get(DataComponents.USE_COOLDOWN))
        assertFalse(ItemStack(Items.BREAD).get(DataComponents.FOOD)!!.canAlwaysEat())
        assertTrue(ItemStack(Items.GOLDEN_APPLE).get(DataComponents.FOOD)!!.canAlwaysEat())
    }

    @Test fun `ordinary drinks and nonfoods stay unchanged and sugar requires both perks`() {
        for (item in listOf(Items.POTION, Items.MILK_BUCKET, Items.BOW, Items.STONE, Items.SUGAR)) {
            assertFalse(perk.applies(ItemStack(item), owned::contains))
        }
        assertFalse(perk.applies(ItemStack.EMPTY, owned::contains))
        owned.add(SwiftPerks.EdibleSugar.id)
        assertTrue(perk.applies(ItemStack(Items.SUGAR), owned::contains))
        owned.remove(perk.id)
        assertFalse(perk.applies(ItemStack(Items.SUGAR), owned::contains))
    }

    @Test fun `last stew returns a bowl and stacked honey yields a single bottle`() {
        val stew = ItemStack(Items.MUSHROOM_STEW)
        val bowl = stew.get(DataComponents.USE_REMAINDER)!!.convertIntoRemainder(ItemStack.EMPTY, 1, false) {
            fail("Last serving must replace the held item")
        }
        assertTrue(bowl.`is`(Items.BOWL))
        assertEquals(1, bowl.count)
        val honey = ItemStack(Items.HONEY_BOTTLE, 3)
        val leftovers = mutableListOf<ItemStack>()
        val remainder = honey.get(DataComponents.USE_REMAINDER)!!
        honey.shrink(1)
        val held = remainder.convertIntoRemainder(honey, 3, false) { leftovers.add(it) }
        assertTrue(held.`is`(Items.HONEY_BOTTLE))
        assertEquals(2, held.count)
        assertTrue(leftovers.single().`is`(Items.GLASS_BOTTLE))
        assertEquals(1, leftovers.single().count)
    }

    private fun calls(type: Class<*>, method: String): List<String> {
        val path = "/" + type.name.replace('.', '/') + ".class"
        val bytes = checkNotNull(type.getResourceAsStream(path)).use { it.readBytes() }
        return ClassFile.of().parse(bytes).methods().single { it.methodName().equalsString(method) }
            .code().orElseThrow().filterIsInstance<InvokeInstruction>().map { it.name().stringValue() }
    }

    @Test fun `hook runs between food eligibility and the original eating delay`() {
        val hook = ConsumableBoostMixin::class.java.declaredMethods.single {
            it.getAnnotation(Inject::class.java)?.method?.contains("startConsuming") == true
        }
        val inject = hook.getAnnotation(Inject::class.java)
        assertTrue(inject.cancellable)
        assertEquals("Lnet/minecraft/world/item/component/Consumable;consumeTicks()I", inject.at.single().target)
        val start = calls(Consumable::class.java, "startConsuming")
        assertEquals(1, start.count { it == "consumeTicks" })
        assertTrue(start.indexOf("canConsume") in 0 until start.indexOf("consumeTicks"))
        assertTrue(start.indexOf("consumeTicks") < start.indexOf("startUsingItem"))
        val instant = calls(ConsumableBoostMixin::class.java, hook.name)
        assertEquals(1, instant.count { it == "finishUsingItem" })
        assertTrue("heldItemTransformedTo" in instant)
        assertFalse("startUsingItem" in instant)
        assertEquals(1, calls(ItemStack::class.java, "finishUsingItem").count { it == "applyAfterUseComponentSideEffects" })
    }
}
