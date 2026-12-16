package com.randomperks.game

import com.randomperks.mixin.ConsumableBoostMixin
import net.minecraft.world.food.FoodData
import net.minecraft.world.food.Foods
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MealBoostTest {
    private fun hunger(level: Int, saturation: Float = 0f) = FoodData().apply {
        foodLevel = level
        setSaturation(saturation)
    }

    @Test
    fun `read the last food before vanilla consumes the stack`() {
        // TAIL 时最后一件物品已经变成空栈，无法再读取 FOOD。
        val hook = ConsumableBoostMixin::class.java.declaredMethods
            .mapNotNull { it.getAnnotation(Inject::class.java) }
            .single { "onConsume" in it.method }.at.single()
        assertEquals("INVOKE", hook.value)
        assertEquals("Lnet/minecraft/world/item/ItemStack;consume(ILnet/minecraft/world/entity/LivingEntity;)V", hook.target)
        assertEquals(At.Shift.NONE, hook.shift)
    }

    @Test
    fun `bread doubles both values and only the bonus fills the player`() {
        val data = hunger(10)
        data.eat(Foods.BREAD)
        assertTrue(data.needsFood())
        assertTrue(PerkBoostQuery.applyMealBonus(data, Foods.BREAD, boosted = true))
        assertEquals(20, data.foodLevel)
        assertEquals(12f, data.saturationLevel)
    }

    @Test
    fun `one serving of mushroom stew doubles without filling the player`() {
        val data = hunger(4)
        data.eat(Foods.MUSHROOM_STEW)
        assertFalse(PerkBoostQuery.applyMealBonus(data, Foods.MUSHROOM_STEW, boosted = true))
        assertEquals(16, data.foodLevel)
        assertEquals(14.4f, data.saturationLevel, 0.0001f)
    }

    @Test
    fun `without gourmet only vanilla fullness counts`() {
        for (start in listOf(14, 15)) {
            val data = hunger(start)
            data.eat(Foods.BREAD)
            assertEquals(start == 15, PerkBoostQuery.applyMealBonus(data, Foods.BREAD, boosted = false))
            assertEquals(start + 5, data.foodLevel)
            assertEquals(6f, data.saturationLevel)
        }
    }

    @Test
    fun `cake slice converts modifier to saturation points once`() {
        val data = hunger(16)
        data.eat(2, 0.1f)
        val slice = PerkBoostQuery.cakeSlice(2, 0.1f)
        assertTrue(PerkBoostQuery.applyMealBonus(data, slice, boosted = true))
        assertEquals(20, data.foodLevel)
        assertEquals(0.8f, data.saturationLevel, 0.0001f)
    }

    @Test
    fun `bonus respects vanilla hunger and saturation limits`() {
        val data = hunger(19, 18f)
        data.eat(Foods.BREAD)
        assertTrue(PerkBoostQuery.applyMealBonus(data, Foods.BREAD, boosted = true))
        assertEquals(20, data.foodLevel)
        assertEquals(20f, data.saturationLevel)
    }
}
