package com.randomperks.game

import com.randomperks.mixin.NyaAxeUseMixin
import com.randomperks.state.PlayerPerkState
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NyaAxeTest {
    @Test
    fun `read the marker after a hit but before vanilla breaks the axe`() {
        val hook = NyaAxeUseMixin::class.java.declaredMethods
            .mapNotNull { it.getAnnotation(Inject::class.java) }
            .single { "postHurtEnemy" in it.method }.at.single()
        assertEquals("INVOKE", hook.value)
        assertEquals(
            "Lnet/minecraft/world/item/ItemStack;hurtAndBreak(ILnet/minecraft/world/entity/LivingEntity;" +
                "Lnet/minecraft/world/entity/EquipmentSlot;)V",
            hook.target,
        )
        assertEquals(At.Shift.NONE, hook.shift)
    }

    @Test
    fun `a hit records usage and applies weakness for this round`() {
        val state = PlayerPerkState(UUID.randomUUID())
        assertTrue(NyaAxeService.recordUse(state))
        assertEquals("1", state.memory[NyaAxeService.USED_MEMORY_KEY])
        state.reset()
        assertNull(state.memory[NyaAxeService.USED_MEMORY_KEY])
    }

    @Test
    fun `purifying the axe suppresses weakness but still records usage`() {
        val state = PlayerPerkState(UUID.randomUUID())
        PerkDownsideSuppression.set(state, "artisan_nya_axe")
        assertFalse(NyaAxeService.recordUse(state))
        assertEquals("1", state.memory[NyaAxeService.USED_MEMORY_KEY])
    }

    @Test
    fun `purifying another perk leaves the axe penalty active`() {
        val state = PlayerPerkState(UUID.randomUUID())
        PerkDownsideSuppression.set(state, "seeker_lay_flat")
        assertTrue(NyaAxeService.recordUse(state))
    }
}
