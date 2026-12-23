package com.randomperks.network

import net.minecraft.core.BlockPos
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier

/** 只上传按键动作。抓取目标及距离由服务端判定。 */
data class MagnetAction(val action: Int) : CustomPacketPayload {
    companion object {
        const val GRAB = 0
        const val DROP = 1
        const val THROW = 2
        const val CLOSER = 3
        const val FARTHER = 4
        val ID = CustomPacketPayload.Type<MagnetAction>(Identifier.fromNamespaceAndPath("random-perks-bingo", "magnet"))
        val CODEC = StreamCodec.of<RegistryFriendlyByteBuf, MagnetAction>(
            { buf, msg -> buf.writeVarInt(msg.action) }, { MagnetAction(it.readVarInt()) })
    }
    override fun type() = ID
}

/** 首格走原版放置，余下格子只能由最近一次实际放置的锚点向一个轴向延伸。 */
data class BuildLine(val origin: BlockPos, val axis: Int, val count: Int) : CustomPacketPayload {
    companion object {
        val ID = CustomPacketPayload.Type<BuildLine>(Identifier.fromNamespaceAndPath("random-perks-bingo", "build_line"))
        val CODEC = StreamCodec.of<RegistryFriendlyByteBuf, BuildLine>({ buf, msg ->
            buf.writeBlockPos(msg.origin)
            buf.writeVarInt(msg.axis)
            buf.writeVarInt(msg.count)
        }, { BuildLine(it.readBlockPos(), it.readVarInt(), it.readVarInt()) })
    }
    override fun type() = ID
}

/** 只报告滚动方向，目标列表和地图更新由服务端决定。 */
data class AtlasScroll(val forward: Boolean) : CustomPacketPayload {
    companion object {
        val ID = CustomPacketPayload.Type<AtlasScroll>(Identifier.fromNamespaceAndPath("random-perks-bingo", "atlas_scroll"))
        val CODEC = StreamCodec.of<RegistryFriendlyByteBuf, AtlasScroll>(
            { buf, packet -> buf.writeBoolean(packet.forward) }, { AtlasScroll(it.readBoolean()) })
    }
    override fun type() = ID
}

/** 只发送颜色或清除动作。服务端自行射线检测。 */
data class PortalShot(val action: Int) : CustomPacketPayload {
    companion object {
        const val BLUE = 0
        const val ORANGE = 1
        const val CLEAR = 2
        val ID = CustomPacketPayload.Type<PortalShot>(Identifier.fromNamespaceAndPath("random-perks-bingo", "portal_shot"))
        val CODEC = StreamCodec.of<RegistryFriendlyByteBuf, PortalShot>(
            { buf, packet -> buf.writeVarInt(packet.action) }, { PortalShot(it.readVarInt()) })
    }
    override fun type() = ID
}
