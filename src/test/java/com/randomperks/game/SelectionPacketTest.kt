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
        assertTrue(roundTrip(PerkListRequestC2S.CODEC, PerkListRequestC2S(true)).statusOnly)
        assertFalse(roundTrip(PerkListRequestC2S.CODEC, PerkListRequestC2S()).statusOnly)
    }
}
