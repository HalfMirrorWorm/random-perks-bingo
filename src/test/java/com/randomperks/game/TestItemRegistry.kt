package com.randomperks.game

import net.minecraft.SharedConstants
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.data.registries.VanillaRegistries
import net.minecraft.server.Bootstrap

/** 离线测试共用原版物品组件，每个测试进程只绑定一次。 */
internal object TestItemRegistry {
    private var loaded = false

    @Synchronized
    fun load() {
        if (loaded) return
        SharedConstants.tryDetectVersion()
        val out = System.out
        val err = System.err
        try {
            Bootstrap.bootStrap()
        } finally {
            System.setOut(out)
            System.setErr(err)
        }
        val lookup = VanillaRegistries.createWorldLookup()
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach { it.apply() }
        loaded = true
    }
}
