package com.randomperks.state

import com.randomperks.game.PerkOfferService
import com.randomperks.perk.PerkRegistry
import com.randomperks.perk.content.SwiftPerks
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.StringTag
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.*

class PerkSaveFileTest {
    @TempDir lateinit var dir: Path
    private val game = UUID.randomUUID()
    private val id = UUID.randomUUID()
    private val path get() = dir.resolve("test.nbt")
    private val store get() = PerkSaveFile(path, game)
    private fun data(marker: String = "a") = PerkStatePersistence.encode(game, 200, true, listOf(
        PlayerPerkState(id).apply {
            memory["marker"] = marker
            cooldowns["skill"] = 230
            pendingOffers.add(listOf("swift_speed"))
            pendingOfferKinds.add(OfferKind.NORMAL)
            pendingOrder.addAll(listOf(ChoiceKind.TRAIT, ChoiceKind.PERK))
        }
    ))

    @Test fun `restart reloads the correct game with rebased timers and order`() {
        val session = store
        assertNull(session.load(5))
        session.save(data())
        val snapshot = store.load(20)!!
        assertTrue(snapshot.enabled)
        val restored = snapshot.players.getValue(id)
        assertEquals(50L, restored.cooldowns["skill"])
        assertEquals(listOf(ChoiceKind.TRAIT, ChoiceKind.PERK), restored.pendingOrder)
    }

    @Test fun `wrong game and future version never overwrite the primary or fall back`() {
        NbtIo.write(data(), path.resolveSibling("test.nbt.bak"))
        for (tag in listOf(data().apply { putString("game_id", UUID.randomUUID().toString()) },
            data().apply { putInt("version", 3) })) {
            NbtIo.write(tag, path)
            val before = Files.readAllBytes(path)
            val session = store
            assertFailsWith<IncompatibleSave> { session.load(0) }
            assertFailsWith<IllegalStateException> { session.save(data()) }
            assertContentEquals(before, Files.readAllBytes(path))
        }
    }

    @Test fun `bad last player cannot partially replace active players`() {
        val active = PerkStateManager.getOrCreate(id)
        try {
            val bad = data()
            val list = bad.getListOrEmpty("players")
            list.add(list.getCompoundOrEmpty(0).copy().apply { putString("uuid", "broken") })
            NbtIo.write(bad, path)
            val session = store
            assertFails { session.load(0) }
            assertSame(active, PerkStateManager.get(id))
            assertTrue(active.memory.isEmpty())
            assertFails { session.save(data()) }
            session.finish()
            assertTrue(Files.exists(path))
        } finally {
            PerkStateManager.forget(id)
        }
    }

    @Test fun `backup recovery archives corrupt bytes and preserves the last good version`() {
        val session = store
        session.startNew()
        session.save(data("a"))
        session.save(data("b"))
        val corrupt = byteArrayOf(0, 3)
        Files.write(path, corrupt)
        val recovered = store
        assertEquals("a", recovered.load(0)!!.players.getValue(id).memory["marker"])
        val archive = Files.list(dir).use { stream -> stream.filter { ".rejected-" in it.toString() }.findFirst().get() }
        assertContentEquals(corrupt, Files.readAllBytes(archive))
        recovered.save(data("c"))
        assertEquals("c", store.load(1)!!.players.getValue(id).memory["marker"])
        recovered.finish()
        assertFalse(Files.exists(path))
        assertFalse(Files.exists(path.resolveSibling("test.nbt.bak")))
        assertTrue(Files.exists(archive))
    }

    @Test fun `v1 skips retired ownership and replaces invalid cards without losing choices`() {
        PerkRegistry.clear()
        try {
            PerkRegistry.register(SwiftPerks.Speed)
            val old = data().apply { putInt("version", 1); remove("game_id") }
            val player = old.getListOrEmpty("players").getCompoundOrEmpty(0)
            val retired = StringTag.valueOf(PerkRegistry.RETIRED_ID)
            player.getListOrEmpty("owned").add(retired)
            player.getListOrEmpty("used").add(retired)
            val group = player.getListOrEmpty("pending").getListOrEmpty(0)
            group.clear()
            group.add(retired)
            NbtIo.write(old, path)
            val session = store
            val state = session.load(10)!!.players.getValue(id)
            assertTrue(state.ownedPerks.isEmpty() && state.usedPerks.isEmpty())
            state.consumeTraitChoice()
            assertEquals(PerkOfferService.Repair.REPLACED, PerkOfferService.repairHead(state))
            assertEquals(listOf("swift_speed"), state.currentOffer())
            assertEquals(1, state.totalPending)
            session.save(data())
            Files.write(path, byteArrayOf(0))
            assertNotNull(store.load(1))
        } finally {
            PerkRegistry.clear()
        }
    }
}
