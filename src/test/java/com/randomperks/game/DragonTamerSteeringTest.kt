package com.randomperks.game

import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.animal.equine.Donkey
import net.minecraft.world.entity.animal.equine.Horse
import net.minecraft.world.entity.animal.happyghast.HappyGhast
import net.minecraft.world.entity.animal.pig.Pig
import net.minecraft.world.entity.monster.Strider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DragonTamerSteeringTest {
    @Test
    fun `horses use perk movement only without a saddle regardless of armor`() {
        for (type in listOf(Horse::class.java, Donkey::class.java)) {
            for (armor in listOf(false, true)) {
                assertEquals(true, DragonTamerService.steeringOverride(type, saddled = false, bodyArmor = armor))
                assertEquals(false, DragonTamerService.steeringOverride(type, saddled = true, bodyArmor = armor))
            }
        }
    }

    @Test
    fun `pigs and striders use perk movement with or without a saddle`() {
        for (type in listOf(Pig::class.java, Strider::class.java)) {
            for (saddled in listOf(false, true)) {
                assertEquals(true, DragonTamerService.steeringOverride(type, saddled, bodyArmor = false))
            }
        }
    }

    @Test
    fun `a happy ghast with a harness keeps vanilla controls`() {
        val type = HappyGhast::class.java
        assertEquals(false, DragonTamerService.steeringOverride(type, saddled = false, bodyArmor = true))
        assertEquals(true, DragonTamerService.steeringOverride(type, saddled = false, bodyArmor = false))
    }

    @Test
    fun `other mobs still use the controller check at mount time`() {
        assertNull(DragonTamerService.steeringOverride(Mob::class.java, saddled = false, bodyArmor = false))
    }
}
