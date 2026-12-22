package com.randomperks.game

import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SwiftPerks
import net.minecraft.server.network.ServerGamePacketListenerImpl
import net.minecraft.world.phys.Vec3
import java.lang.classfile.ClassFile
import kotlin.test.*

class WaterSkipTest {
    @Test fun `water skip is a passive blue swift perk and the movement hook exists`() {
        TestItemRegistry.load()
        val perk = SwiftPerks.WaterSkip
        assertEquals(PerkRarity.BLUE, perk.rarity)
        assertEquals(PerkArchetype.SWIFT, perk.archetype)
        assertFalse(perk.isOneTime)
        val bytes = checkNotNull(ServerGamePacketListenerImpl::class.java
            .getResourceAsStream("ServerGamePacketListenerImpl.class")).use { it.readBytes() }
        val movement = ClassFile.of().parse(bytes).methods().single { it.methodName().equalsString("handlePlayerKnownMovement") }
        assertEquals("(Lnet/minecraft/world/phys/Vec3;)V", movement.methodType().stringValue())
    }

    @Test fun `keeps bhop momentum and leaves climbing diving and high falls alone`() {
        val v = Vec3(0.5, -0.16, -0.34)
        assertEquals(Vec3(v.x, 0.32, v.z), WaterSkipRules.bounce(v, 0.11))
        assertNull(WaterSkipRules.bounce(Vec3(0.0, -0.1, 0.0), 0.03))
        assertNull(WaterSkipRules.bounce(Vec3(0.3, 0.42, 0.0), 0.0))
        assertNull(WaterSkipRules.bounce(Vec3(0.3, -1.4, 0.0), 0.0))
        assertNull(WaterSkipRules.bounce(v, 0.3))
        assertNull(WaterSkipRules.bounce(v, -0.4))
    }

    @Test fun `ordinary sprint stays over the surface for successive bounces without gaining altitude`() {
        var gap = 1.0 / 9
        var vy = -0.0784
        var bounces = 0
        repeat(200) {
            WaterSkipRules.bounce(Vec3(0.28, vy, 0.0), gap)?.let {
                vy = it.y
                bounces++
            }
            gap += vy
            assertTrue(gap in -0.2..1.4, "gap=$gap")
            vy = (vy - 0.08) * 0.98
        }
        assertTrue(bounces in 18..27, "count=$bounces")
    }
}
