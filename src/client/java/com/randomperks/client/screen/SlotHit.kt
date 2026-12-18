package com.randomperks.client.screen

/** 用当前事件坐标命中格子。间隙、边界外及不足一行的尾部都不接受点击。 */
fun slotAt(
    x: Double, y: Double, left: Int, top: Int, columns: Int, pitch: Int, count: Int, gap: Int = 0,
): Int {
    if (x < left || y < top) return -1
    val dx = (x - left).toInt()
    val dy = (y - top).toInt()
    if (dx >= columns * pitch || dx % pitch >= pitch - gap || dy % pitch >= pitch - gap) return -1
    return (dy / pitch * columns + dx / pitch).takeIf { it in 0 until count } ?: -1
}
