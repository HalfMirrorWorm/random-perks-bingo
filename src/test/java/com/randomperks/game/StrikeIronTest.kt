package com.randomperks.game

import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.HunterPerks
import com.randomperks.state.PlayerPerkState
import net.minecraft.core.Holder
import net.minecraft.tags.DamageTypeTags
import net.minecraft.tags.TagKey
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageType
import net.minecraft.world.item.Items
import java.util.UUID
import kotlin.test.*

class StrikeIronTest {
    private val perk = HunterPerks.StrikeIron
    private val state = PlayerPerkState(UUID.randomUUID())

    @BeforeTest fun setup() {
        TestItemRegistry.load()
        state.ownedPerks.add(perk)
    }

    private fun source(tag: TagKey<DamageType>?) = object : DamageSource(Holder.direct(DamageType("test", 0f))) {
        override fun `is`(key: TagKey<DamageType>) = key == tag
    }

    @Test fun `every melee or projectile hit grants a fresh single ingot without charges`() {
        assertEquals(PerkArchetype.HUNTER, perk.archetype)
        assertEquals(PerkRarity.BLUE, perk.rarity)
        assertFalse(perk.isOneTime)
        for (tag in listOf(DamageTypeTags.IS_PLAYER_ATTACK, DamageTypeTags.IS_PROJECTILE)) {
            val hit = source(tag)
            repeat(3) {
                val reward = assertNotNull(perk.reward(state, hit))
                assertTrue(reward.`is`(Items.IRON_INGOT))
                assertEquals(1, reward.count)
                reward.shrink(1)
            }
        }
    }

    @Test fun `non attack damage and players without the perk give nothing`() {
        assertNull(perk.reward(state, source(null)))
        assertNull(perk.reward(state, source(DamageTypeTags.IS_FIRE)))
        val hit = source(DamageTypeTags.IS_PLAYER_ATTACK)
        assertNull(perk.reward(null, hit))
        state.reset()
        assertNull(perk.reward(state, hit))
    }
}
