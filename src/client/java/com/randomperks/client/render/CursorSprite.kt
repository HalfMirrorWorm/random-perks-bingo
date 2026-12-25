package com.randomperks.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer

/** 相邻同色像素合并成四边形。描边、亮边和彩色填充互不叠压。 */
object CursorSprite {
    private val rows = listOf(
        "##",
        "#W#",
        "#WW#",
        "#WHW#",
        "#WHHW#",
        "#WHCCW#",
        "#WHCCCW#",
        "#WHCCCCW#",
        "#WHCCCCCW#",
        "#WHCCCCCCW#",
        "#WHCCCCCCCW#",
        "#WHCCCCSSSSW#",
        "#WHCCCCWWWWWW#",
        "#WHCCWCCW#####",
        "#WHCW#WCW#",
        "#WWW##WCCW#",
        "#WW#  #WCW#",
        "###   #WCSW#",
        "       #WW#",
        "        ##"
    )
    private class Run(val x: Float, val y: Float, val width: Int, val height: Int, val ink: Int)
    private val runs = buildList {
        // 只在初始化时合并连续色块，避免每帧逐像素提交。
        val cells = rows.map { it.toCharArray() }
        for ((y, row) in cells.withIndex()) {
            for (x in row.indices) {
                val pixel = row[x]
                if (pixel == ' ') continue
                var end = x + 1
                while (end < row.size && row[end] == pixel) end++
                var bottom = y + 1
                while (bottom < cells.size && (x until end).all { cells[bottom].getOrNull(it) == pixel }) bottom++
                for (line in y until bottom) cells[line].fill(' ', x, end)
                add(Run(x - 6f, 10f - y, end - x, bottom - y, "#WHCS".indexOf(pixel)))
            }
        }
    }

    private fun shade(rgb: Int, scale: Int, lift: Int): Int {
        fun channel(shift: Int) = (((rgb shr shift) and 255) * scale / 100 + lift) shl shift
        return channel(16) or channel(8) or channel(0)
    }
    private val palettes = CursorVisuals.colors.map { rgb ->
        intArrayOf(0x111827, 0xFCFEFF, shade(rgb, 45, 140), rgb, shade(rgb, 69, 0))
    }

    fun draw(buffer: VertexConsumer, pose: PoseStack, index: Int, alpha: Int) {
        val palette = palettes[index]
        for (run in runs) {
            val argb = (alpha shl 24) or palette[run.ink]
            val left = run.x
            val top = run.y
            val right = left + run.width
            buffer.addVertex(pose.last(), left, top - run.height, 0f).setColor(argb)
            buffer.addVertex(pose.last(), right, top - run.height, 0f).setColor(argb)
            buffer.addVertex(pose.last(), right, top, 0f).setColor(argb)
            buffer.addVertex(pose.last(), left, top, 0f).setColor(argb)
        }
    }
}
