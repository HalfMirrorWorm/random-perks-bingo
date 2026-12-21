package com.randomperks.network

import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier

/** 单独的可选通道，仅向持有者发送目标变化，空目标撤销路线。 */
data class NavigationS2C(val dimension: Identifier, val target: BlockPos?) : CustomPacketPayload {
    companion object {
        val ID = CustomPacketPayload.Type<NavigationS2C>(Identifier.fromNamespaceAndPath("random-perks-bingo", "navigation"))
        val CODEC: StreamCodec<RegistryFriendlyByteBuf, NavigationS2C> = StreamCodec.ofMember(
            { packet, buf ->
                buf.writeIdentifier(packet.dimension)
                buf.writeBoolean(packet.target != null)
                packet.target?.let { buf.writeBlockPos(it) }
            },
            { buf -> NavigationS2C(buf.readIdentifier(), if (buf.readBoolean()) buf.readBlockPos() else null) },
        )
    }

    override fun type() = ID
}
