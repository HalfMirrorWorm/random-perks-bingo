package com.randomperks.game

import com.randomperks.client.render.NavigatorPath
import com.randomperks.client.render.NavigatorPath.Step
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.SeekerPerks
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import kotlin.test.*

class NavigatorTest {
    private val start = Step(0, 64.0, 0)
    private fun destination(x: Int, y: Int, z: Int) = NavigatorService.Target(
        Identifier.fromNamespaceAndPath("minecraft", "village_plains"), BlockPos(x, y, z)
    )

    @Test fun `navigator is passive and belongs to the purple seeker pool`() {
        assertEquals(PerkRarity.PURPLE, SeekerPerks.Navigator.rarity)
        assertEquals(PerkArchetype.SEEKER, SeekerPerks.Navigator.archetype)
        assertFalse(SeekerPerks.Navigator.isOneTime)
    }

    @Test fun `nearest structure uses height and respects the radius`() {
        val search = NavigatorService.Search(BlockPos(0, 64, 0))
        search.consider(listOf(destination(1025, 64, 0)))
        assertNull(search.best)
        search.consider(listOf(destination(1024, 64, 0)))
        assertEquals(1024, search.best?.pos?.x)
        val closer = destination(-10, 64, -20)
        search.consider(listOf(destination(3, -20, 3), closer, destination(80, 64, 90)))
        assertEquals(closer, search.best)
    }

    @Test fun `negative chunks start at player and stop early for nearby targets`() {
        val search = NavigatorService.Search(BlockPos(-1, 64, -17))
        search.consider(listOf(destination(-2, 64, -17)))
        val chunks = generateSequence { search.next() }.take(200).toList()
        assertEquals(-1, chunks.first().x())
        assertEquals(-2, chunks.first().z())
        assertTrue(chunks.size in 9..100)
        assertEquals(chunks.size, chunks.distinct().size)
    }

    @Test fun `long route only computes a short local segment`() {
        val path = NavigatorPath.plan(start, 500, 0) { _, _, _ -> 64.0 }
        assertEquals(NavigatorPath.LOOK_AHEAD, path.last().x)
        assertTrue(path.all { it.z == 0 })
    }

    @Test fun `route bends around a wall without clipping corners`() {
        val path = NavigatorPath.plan(start, 9, 0) { x, z, _ -> if (x == 3 && z in -2..2) null else 64.0 }
        assertEquals(9, path.last().x)
        assertEquals(0, path.last().z)
        assertTrue(path.any { it.x == 3 && kotlin.math.abs(it.z) == 3 })
        assertTrue(path.none { it.x == 3 && it.z in -2..2 })
    }

    @Test fun `slabs steps and cliffs use the actual surface elevation`() {
        val path = NavigatorPath.plan(start, 5, 0) { x, z, _ ->
            if (z != 0) null else when (x) {
                0 -> 64.0
                1 -> 64.5
                2 -> 65.5
                3 -> 63.5
                else -> 58.0
            }
        }
        assertEquals(listOf(64.0, 64.5, 65.5, 63.5), path.map { it.y })
    }

    @Test fun `no path through sealed corners or unloaded chunks`() {
        val path = NavigatorPath.plan(start, 9, 9) { x, z, _ -> if (x == z) 64.0 else null }
        assertEquals(listOf(start), path)
        assertEquals(listOf(start), NavigatorPath.plan(start, 0, 0) { _, _, _ -> error("already there") })
    }
}
