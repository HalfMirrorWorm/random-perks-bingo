package com.randomperks.game

import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.animal.cow.Cow
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.monster.ElderGuardian
import net.minecraft.world.entity.monster.Guardian
import net.minecraft.world.entity.monster.warden.Warden
import net.minecraft.world.item.Items
import net.minecraft.world.item.SpawnEggItem
import org.junit.jupiter.api.BeforeAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerkBossTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun loadItemComponents() = TestItemRegistry.load()
    }

    @Test
    fun `all four bosses are excluded from capture and riding`() {
        for (type in listOf(EnderDragon::class.java, WitherBoss::class.java, Warden::class.java, ElderGuardian::class.java)) {
            assertTrue(PerkBoss.isBoss(type), type.simpleName)
        }
    }

    @Test
    fun `ordinary guardians and cows remain eligible and have spawn eggs`() {
        assertFalse(PerkBoss.isBoss(Guardian::class.java))
        assertFalse(PerkBoss.isBoss(Cow::class.java))
        assertEquals(Items.GUARDIAN_SPAWN_EGG, SpawnEggItem.byId(EntityTypes.GUARDIAN).orElseThrow().value())
        assertEquals(Items.COW_SPAWN_EGG, SpawnEggItem.byId(EntityTypes.COW).orElseThrow().value())
    }

    @Test
    fun `boss box keeps one entry for each original spawn egg`() {
        val types = listOf(EntityTypes.ENDER_DRAGON, EntityTypes.WITHER, EntityTypes.WARDEN, EntityTypes.ELDER_GUARDIAN)
        val eggs = types.map { SpawnEggItem.byId(it).orElseThrow().value() }
        assertEquals(eggs, PerkBoss.entries.map { it.spawnEgg })
    }
}
