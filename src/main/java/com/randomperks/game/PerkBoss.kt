package com.randomperks.game

import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.monster.ElderGuardian
import net.minecraft.world.entity.monster.warden.Warden
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items

/** 盲盒、捕获、骑乘与回溯共用的 Boss 名单。每项对应一枚等权的盲盒奖励。 */
enum class PerkBoss(private val mobClass: Class<out Mob>, val spawnEgg: Item) {
    ENDER_DRAGON(EnderDragon::class.java, Items.ENDER_DRAGON_SPAWN_EGG),
    WITHER(WitherBoss::class.java, Items.WITHER_SPAWN_EGG),
    WARDEN(Warden::class.java, Items.WARDEN_SPAWN_EGG),
    ELDER_GUARDIAN(ElderGuardian::class.java, Items.ELDER_GUARDIAN_SPAWN_EGG),
    ;

    companion object {
        @JvmStatic
        fun isBoss(type: Class<out Entity>): Boolean = entries.any { it.mobClass.isAssignableFrom(type) }
    }
}
