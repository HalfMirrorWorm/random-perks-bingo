package com.randomperks.network

import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier

/** 只读提示，绝不接受客户端传入的配方或返还材料。 */
data class WorkPreviewS2C(val menuId: Int, val text: Component?) : CustomPacketPayload {
    companion object {
        val ID = CustomPacketPayload.Type<WorkPreviewS2C>(Identifier.fromNamespaceAndPath("random-perks-bingo", "work_preview"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, WorkPreviewS2C> = StreamCodec.ofMember(
            { packet, buf ->
                buf.writeVarInt(packet.menuId)
                buf.writeBoolean(packet.text != null)
                packet.text?.let { ComponentSerialization.STREAM_CODEC.encode(buf, it) }
            },
            { buf -> WorkPreviewS2C(buf.readVarInt(), if (buf.readBoolean()) ComponentSerialization.STREAM_CODEC.decode(buf) else null) },
        )
    }

    override fun type() = ID
}
