package com.randomperks.game

import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SummonPerks
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.FireworkExplosion
import net.minecraft.world.item.component.Fireworks
import net.minecraft.world.phys.AABB
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import java.util.UUID
import kotlin.test.*

class FlyingCatTest {
    @BeforeTest fun setup() = TestItemRegistry.load()

    @Test fun `only different players on one assigned team qualify`() {
        val user = UUID.randomUUID()
        val other = UUID.randomUUID()
        assertTrue(FlyingCatService.teammates(user, "red", other, "red"))
        assertFalse(FlyingCatService.teammates(user, "red", user, "red"))
        assertFalse(FlyingCatService.teammates(user, "red", other, "blue"))
        assertFalse(FlyingCatService.teammates(user, null, other, null))
        assertFalse(FlyingCatService.teammates(user, "red", other, null))
    }

    @Test fun `acquisition grants a fresh stack of sixteen flight two rockets`() {
        val perk = SummonPerks.FlyingCat
        val reward = perk.startingRockets()
        assertTrue(reward.`is`(Items.FIREWORK_ROCKET))
        assertEquals(16, reward.count)
        assertEquals(Fireworks(2, emptyList()), reward.get(DataComponents.FIREWORKS))
        reward.shrink(1)
        assertEquals(16, perk.startingRockets().count)
        assertEquals(1, perk.icon().count)
    }

    @Test fun `uses a rideable vanilla rocket with its own duration and stars`() {
        val perk = SummonPerks.FlyingCat
        assertEquals(PerkArchetype.SUMMON, perk.archetype)
        assertEquals(PerkRarity.PURPLE, perk.rarity)
        assertFalse(perk.isOneTime)
        assertTrue(perk.icon().`is`(Items.FIREWORK_ROCKET))
        // Entity.startRiding rejects a vehicle whose type cannot be serialized.
        assertTrue(EntityTypes.FIREWORK_ROCKET.canSerialize())
        val stack = ItemStack(Items.FIREWORK_ROCKET, 3)
        val data = Fireworks(3, listOf(FireworkExplosion.DEFAULT))
        stack.set(DataComponents.FIREWORKS, data)
        val launched = stack.copyWithCount(1)
        assertEquals(data, launched.get(DataComponents.FIREWORKS))
        assertEquals(1, launched.count)
        assertEquals(3, stack.count)
    }

    @Test fun `clearance includes passenger shoulders and the full next movement`() {
        val standing = AABB(-0.3, 0.0, -0.3, 0.3, 1.8, 0.3)
        val path = FlyingCatService.passengerPath(standing, 1.0)
        assertTrue(path.intersects(AABB(0.2, 2.0, 0.0, 1.0, 3.0, 1.0)))
        assertFalse(path.intersects(AABB(-1.0, -1.0, -1.0, 1.0, 0.0, 1.0)))
        assertFalse(path.intersects(AABB(-1.0, 3.0, -1.0, 1.0, 4.0, 1.0)))
    }

    @Test fun `landing protection is single use and tied to the launch dimension`() {
        val memory = mutableMapOf("other" to "preserved")
        assertFalse(FlyingCatService.consumeLanding(memory, "overworld"))
        FlyingCatService.protectLanding(memory, "overworld")
        assertTrue(FlyingCatService.consumeLanding(memory, "overworld"))
        assertFalse(FlyingCatService.consumeLanding(memory, "overworld"))
        FlyingCatService.protectLanding(memory, "overworld")
        assertFalse(FlyingCatService.consumeLanding(memory, "nether"))
        assertEquals(mapOf("other" to "preserved"), memory)
    }

    @Test fun `rocket hooks target only the original flight tick and explosion damage`() {
        val type = FireworkRocketEntity::class.java
        val bytes = checkNotNull(type.getResourceAsStream("FireworkRocketEntity.class")).use { it.readBytes() }
        val methods = ClassFile.of().parse(bytes).methods()
        assertEquals(1, methods.count { it.methodName().equalsString("tick") && it.methodType().equalsString("()V") })
        val dmg = methods.single { it.methodName().equalsString("dealExplosionDamage") }
        assertEquals("(Lnet/minecraft/server/level/ServerLevel;)V", dmg.methodType().stringValue())
        val calls = methods.single { it.methodName().equalsString("explode") }.code().orElseThrow()
            .filterIsInstance<InvokeInstruction>().map { it.name().stringValue() }
        assertTrue(calls.indexOf("broadcastEntityEvent") in 0 until calls.indexOf("dealExplosionDamage"))
        assertTrue(calls.indexOf("discard") > calls.indexOf("dealExplosionDamage"))
    }

    @Test fun `mount succeeds before clearing grounded state advancing history or spending a rocket`() {
        val data = checkNotNull(FlyingCatService::class.java.getResourceAsStream("FlyingCatService.class"))
            .use { it.readBytes() }
        val steps = ClassFile.of().parse(data).methods().single { it.methodName().equalsString("launch") }
            .code().orElseThrow().filterIsInstance<InvokeInstruction>().map { it.name().stringValue() }
        val order = listOf("addFreshEntity", "startRiding", "setOnGround", "resetFallDistance", "consume", "recordTrigger")
        assertEquals(order, steps.filter { it in order })
        assertTrue(steps.indexOf("discard") in steps.indexOf("startRiding") + 1 until steps.indexOf("consume"))
    }
}
