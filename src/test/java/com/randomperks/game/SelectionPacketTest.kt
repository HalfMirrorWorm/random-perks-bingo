package com.randomperks.game

import com.randomperks.network.*
import com.randomperks.state.InventorySelection
import com.randomperks.state.PlayerPerkState
import com.randomperks.state.takeSelection
import io.netty.buffer.Unpooled
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.StreamCodec
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.BeforeAll
import java.util.UUID
import kotlin.test.*

class SelectionPacketTest {
    companion object {
        @BeforeAll @JvmStatic fun load() = TestItemRegistry.load()
    }

    @Test fun `workstation preview and clear preserve menu identity`() {
        for (text in listOf(Component.translatable("random-perks-bingo.balance.extract").append(" Silk Touch"), null)) {
            val packet = WorkPreviewS2C(17, text)
            assertEquals(packet, roundTrip(WorkPreviewS2C.CODEC, packet))
        }
    }

    private val token = UUID.randomUUID()
    private val stack = ItemStack(Items.DIAMOND, 7)
    private val view = InventorySelection("transfer", UUID.randomUUID(), listOf(stack.copy(), ItemStack.EMPTY), token)

    @Test
    fun `selected stacks must keep their id count and components`() {
        fun matches(item: ItemStack) = view.matches(listOf(0), 1) { item }
        assertTrue(matches(stack.copy()))
        assertFalse(matches(ItemStack(Items.DIRT, 7)))
        assertFalse(matches(stack.copyWithCount(6)))
        assertFalse(matches(ItemStack.EMPTY))
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("gift"))
        assertFalse(matches(stack))
    }

    @Test
    fun `reject invalid duplicate and missing slots before removing any items`() {
        assertFalse(view.matches(listOf(0, 0), 2) { stack })
        assertFalse(view.matches(listOf(0, 1), 2) { stack })
        assertFalse(view.matches(listOf(2), 1) { stack })
        assertFalse(view.matches(listOf(0), 2) { stack })
    }

    @Test
    fun `an old reply cannot consume or reuse the current selection`() {
        val state = PlayerPerkState(UUID.randomUUID())
        state.selection = view
        assertNull(state.takeSelection("transfer", UUID.randomUUID()))
        assertNull(state.takeSelection("steal", token))
        assertSame(view, state.takeSelection("transfer", token))
        assertNull(state.takeSelection("transfer", token))
        state.selection = view
        state.reset()
        assertNull(state.selection)
    }

    private fun <T : Any> roundTrip(codec: StreamCodec<RegistryFriendlyByteBuf, T>, packet: T): T {
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY))
        try {
            codec.encode(buf, packet)
            val decoded = codec.decode(buf)
            assertEquals(0, buf.readableBytes())
            return decoded
        } finally {
            buf.release()
        }
    }

    @Test
    fun `item picker packets preserve the panel and the selected slots`() {
        val items = listOf(stack, ItemStack.EMPTY)
        val a = roundTrip(StealOpenS2C.CODEC, StealOpenS2C(token, "Alex", items))
        val b = roundTrip(ItemSelectOpenS2C.CODEC, ItemSelectOpenS2C(token, "remote_transfer", items, 4))
        assertEquals(token, a.token)
        assertEquals(token, b.token)
        assertTrue(ItemStack.matches(a.items.first(), stack))
        assertTrue(b.items.last().isEmpty)
        assertEquals(token, roundTrip(StealPickC2S.CODEC, StealPickC2S(1, token)).token)
        val reply = roundTrip(ItemSelectC2S.CODEC, ItemSelectC2S(token, "remote_transfer", listOf(3, 5)))
        assertEquals(listOf(3, 5), reply.slots)
        assertEquals(token, reply.token)
    }

    @Test
    fun `status refresh retains localized components without reopening the list`() {
        val live = LivePerk(Component.translatable("random-perks-bingo.status.cooldown", "0:03"), false, 2)
        val packet = PerkStatusS2C(mapOf("swift_dash" to live), Component.literal("Alex"))
        val decoded = roundTrip(PerkStatusS2C.CODEC, packet)
        assertEquals("Alex", decoded.resonance?.string)
        assertEquals(live, decoded.entries["swift_dash"])
        assertTrue(roundTrip(PerkListRequestC2S.CODEC, PerkListRequestC2S(true)).updateOnly)
        assertFalse(roundTrip(PerkListRequestC2S.CODEC, PerkListRequestC2S()).updateOnly)
    }

    @Test fun `stale clicks cannot consume a refreshed or reset choice`() {
        val state = PlayerPerkState(token)
        val kind = com.randomperks.state.ChoiceKind.PERK
        state.pendingOrder.add(kind)
        state.pendingOffers.add(listOf("a", "b"))
        val first = state.openMenu(kind, state.currentOffer()!!)
        assertTrue(state.accepts(first, kind, "b"))
        assertFalse(state.accepts(first, kind, "unknown"))
        assertFalse(state.accepts(first, com.randomperks.state.ChoiceKind.TRAIT, "a"))
        state.pendingOffers[0] = listOf("c", "b")
        assertFalse(state.accepts(first, kind))
        val fresh = state.openMenu(kind, state.currentOffer()!!)
        assertFalse(state.accepts(first, kind, "b"))
        assertTrue(state.accepts(fresh, kind, "c"))
        state.reset()
        state.pendingOrder.add(kind)
        state.pendingOffers.add(listOf("c", "b"))
        assertFalse(state.accepts(fresh, kind, "c"))
    }

    @Test fun `normal and trait menus carry distinct reply ids`() {
        val option = PerkOptionData("a", 0, 1, stack)
        val normal = roundTrip(PerkOfferS2C.CODEC, PerkOfferS2C(listOf(option), 3, token))
        assertEquals(token, normal.token)
        assertEquals(3, normal.refreshCharges)
        val reply = roundTrip(PerkPickC2S.CODEC, PerkPickC2S(normal.token, normal.options.single().id))
        assertEquals("a", reply.perkId)
        assertEquals(token, reply.token)
        assertEquals(token, roundTrip(PerkRefreshC2S.CODEC, PerkRefreshC2S(token)).token)
        val trait = roundTrip(TraitOfferS2C.CODEC, TraitOfferS2C(listOf(option), token))
        val pick = roundTrip(TraitPickC2S.CODEC, TraitPickC2S(trait.token, trait.options.single().id))
        assertEquals(token, pick.token)
        assertEquals("a", pick.perkId)
    }

    @Test fun `reset notifications reset open menus and restore the pending count even at zero`() {
        for (count in listOf(0, 3)) {
            val notify = roundTrip(PerkNotifyS2C.CODEC, PerkNotifyS2C(count, true))
            assertEquals(count, notify.pendingCount)
            assertTrue(notify.invalidate)
        }
        val roster = roundTrip(PerkListS2C.CODEC, PerkListS2C(3, listOf(PlayerPerkList(token, "a", emptyList())), ListMode.REPLACE))
        assertEquals(ListMode.REPLACE, roster.mode)
        val unchanged = PlayerPerkList(UUID.randomUUID(), "other", emptyList())
        val renamed = roster.players.single().copy(name = "b")
        val patch = roundTrip(PerkListS2C.CODEC, PerkListS2C(3, listOf(renamed), ListMode.PATCH))
        assertEquals(listOf(unchanged, renamed), patch.merge(listOf(unchanged) + roster.players))
        assertEquals(roster.players, roster.merge(listOf(unchanged)))
        assertEquals(token, roster.players.single().uuid)
    }

    @Test fun `delta updates preserve stable entries and can explicitly clear a link`() {
        val a = LivePerk(Component.literal("ready"), true, 2)
        val b = LivePerk(Component.literal("wait"), false, 1)
        val before = PerkStatusS2C(mapOf("a" to a, "b" to b), Component.literal("Alex"))
        assertNull(before.changesSince(before))
        val after = PerkStatusS2C(mapOf("a" to b, "b" to b), null)
        val delta = roundTrip(PerkStatusS2C.CODEC, after.changesSince(before)!!)
        assertEquals(setOf("a"), delta.entries.keys)
        val merged = before.mergedWith(delta)
        assertEquals(after.entries, merged.entries)
        assertNull(merged.resonance)
        assertNotNull(PerkStatusS2C(after.entries, Component.literal("Alex")).changesSince(after))
    }

    @Test fun `navigation retains the dimension negative coordinates and explicit clear`() {
        val dim = net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft", "the_nether")
        for (pos in listOf(net.minecraft.core.BlockPos(-420, -33, 700), null)) {
            val packet = NavigationS2C(dim, pos)
            assertEquals(packet, roundTrip(NavigationS2C.CODEC, packet))
        }
    }

    @Test fun `crawl toggle has no arguments and state sync works in both directions`() {
        assertEquals(CrawlToggleC2S.ID, roundTrip(CrawlToggleC2S.CODEC, CrawlToggleC2S()).type())
        for (active in listOf(false, true)) {
            assertEquals(active, roundTrip(CrawlStateS2C.CODEC, CrawlStateS2C(active)).active)
        }
    }
}
