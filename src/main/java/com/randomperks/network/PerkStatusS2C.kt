package com.randomperks.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier

data class LivePerk(val label: Component, val available: Boolean, val remaining: Int)

/** 仅给请求者本人发送动态状态，刷新时不重复发送图标和其他玩家的列表。 */
class PerkStatusS2C(val entries: Map<String, LivePerk>, val resonance: Component?) : CustomPacketPayload {
    companion object {
        val ID = CustomPacketPayload.Type<PerkStatusS2C>(Identifier.fromNamespaceAndPath("random-perks-bingo", "perk_status"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, PerkStatusS2C> = StreamCodec.ofMember(
            { packet, buf ->
                buf.writeVarInt(packet.entries.size)
                for ((id, info) in packet.entries) {
                    buf.writeUtf(id)
                    ComponentSerialization.STREAM_CODEC.encode(buf, info.label)
                    buf.writeBoolean(info.available)
                    buf.writeVarInt(info.remaining)
                }
                buf.writeBoolean(packet.resonance != null)
                packet.resonance?.let { ComponentSerialization.STREAM_CODEC.encode(buf, it) }
            },
            { buf ->
                val entries = buildMap {
                    repeat(buf.readVarInt().also { require(it in 0..512) }) {
                        val id = buf.readUtf()
                        put(id, LivePerk(ComponentSerialization.STREAM_CODEC.decode(buf), buf.readBoolean(), buf.readVarInt()))
                    }
                }
                PerkStatusS2C(entries, if (buf.readBoolean()) ComponentSerialization.STREAM_CODEC.decode(buf) else null)
            },
        )
    }

    override fun type() = ID
}
