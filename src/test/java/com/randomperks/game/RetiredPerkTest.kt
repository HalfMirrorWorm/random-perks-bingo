package com.randomperks.game

import com.randomperks.perk.PerkRarity
import com.randomperks.perk.PerkRegistry
import com.randomperks.perk.content.PerkContent
import kotlin.test.*

class RetiredPerkTest {
    @Test fun `only Creative Flash remains mythic and no retired perk can be granted`() {
        TestItemRegistry.load()
        PerkRegistry.clear()
        try {
            PerkContent.registerAll()
            assertNull(PerkRegistry.byId(PerkRegistry.RETIRED_ID))
            val all = PerkRegistry.all
            assertEquals(listOf("mythic_creative_flash"), all.filter { it.rarity == PerkRarity.MYTHIC }.map { it.id })
            assertEquals(13, all.count { it.rarity == PerkRarity.TRAIT })
            assertEquals(154, all.count { it.id != "seeker_lay_flat" })
            assertEquals(PerkRarity.MYTHIC, PerkRegistry.historyRarity(PerkRegistry.RETIRED_ID))
            assertNull(javaClass.classLoader.getResource("com/randomperks/mixin/WorldBlockChangeMixin.class"))
        } finally {
            PerkRegistry.clear()
        }
    }
}
