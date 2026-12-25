package com.randomperks.client

import com.randomperks.client.net.ClientPerkNetworking
import com.randomperks.game.DashRules
import com.randomperks.game.DoubleJumpGlideGate
import com.randomperks.mixin.LivingEntityJumpVelocityInvoker
import com.randomperks.network.DashC2S
import com.randomperks.network.DoubleJumpC2S
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.Items
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.world.phys.Vec3

/**
 * 客户端主动能力检测 (按键 → C2S 包)。
 *
 * 二段跳: 在空中按下跳跃键时发送一次请求 (每次腾空只发一次; 服务端负责验证词条与冷却)。
 *
 * 与鞘翅的协作: 装备鞘翅时,**第一次**空中按跳优先二段跳
 * (通过 [DoubleJumpGlideGate] 让原版 checkGliding 返回 false, 不启动滑翔);
 * 二段跳用掉、且松开过跳跃键之后,**下一次**按跳才触发鞘翅滑翔
 * (必要时主动补发 START_FALL_FLYING, 上升阶段同样可用)。
 */
object AbilityHandler {

    private const val DOUBLE_JUMP_PERK = "swift_double_jump"

    private var jumpHeldLastTick = false
    private var doubleJumpUsedThisAirTime = false

    private var sneakHeldLastTick = false
    private var dashReadyAt = 0L

    fun restoreDashCooldown(remainingTicks: Int) {
        val now = Minecraft.getInstance().level?.gameTime ?: return
        dashReadyAt = now + remainingTicks
    }

    /** 二段跳后仍按住跳跃键: 继续让出滑翔, 直到松手 (否则"按住不放"会立刻转成滑翔) */
    private var glideSuppressedUntilRelease = false

    /** 已连续离地的 tick 数 (用于排除"起跳那一下"同 tick 就触发二段跳) */
    private var airTicks = 0

    // 本地玩家同一时刻只驾驶一只坐骑。
    private var mountId = -1
    private var vertical = 0.0

    fun previousVertical(id: Int) = if (mountId == id) vertical else 0.0
    fun rememberVertical(id: Int, value: Double) {
        mountId = id
        vertical = value
    }

    fun reset() {
        rememberVertical(-1, 0.0)
        jumpHeldLastTick = false
        doubleJumpUsedThisAirTime = false
        sneakHeldLastTick = false
        dashReadyAt = 0L
        glideSuppressedUntilRelease = false
        airTicks = 0
        DoubleJumpGlideGate.suppress = false
    }

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            CrawlInput.tick(client)
            val player = client.player
            if (player?.vehicle == null) rememberVertical(-1, 0.0)
            if (player == null) {
                reset()
                return@register
            }
            if (player.onGround()) {
                doubleJumpUsedThisAirTime = false
                airTicks = 0
            } else airTicks++
            if (!client.isWindowActive || client.gui.screen() != null || !com.randomperks.game.PerkControls.allowed(player)) {
                // 控制恢复时不能把仍按着的按键误当成一次新按下。期间落地照常复位。
                jumpHeldLastTick = client.options.keyJump.isDown
                sneakHeldLastTick = client.options.keyShift.isDown
                if (!jumpHeldLastTick) glideSuppressedUntilRelease = false
                DoubleJumpGlideGate.suppress = false
                return@register
            }

            val jumpPressed = client.options.keyJump.isDown
            val justPressed = jumpPressed && !jumpHeldLastTick
            jumpHeldLastTick = jumpPressed
            if (!jumpPressed) glideSuppressedUntilRelease = false

            val hasPerk = ClientPerkNetworking.hasPerk(DOUBLE_JUMP_PERK)
            val airborne = !player.onGround() && !player.isFallFlying && player.getVehicle() == null
            // 二段跳额外要求不在水中 (否则等于"水中跳跃"; 冲刺不受此限制)
            val canDoubleJump = airborne && !player.isInWater

            if (justPressed && canDoubleJump && !doubleJumpUsedThisAirTime && airTicks >= 2 && hasPerk) {
                // 二段跳 (装备鞘翅时同样优先于滑翔)
                doubleJumpUsedThisAirTime = true
                glideSuppressedUntilRelease = true

                // 本地预测: 立即把垂直速度**置为**一次标准跳跃冲量 (移动由客户端结算, 不等服务端回包)。
                // 置位而非叠加 —— 参考 Origins 等主流二段跳做法: 任何时机按下都得到一致的标准跳跃高度
                val impulse = (player as LivingEntityJumpVelocityInvoker).invokeGetJumpVelocity()
                player.deltaMovement = Vec3(player.deltaMovement.x, impulse.toDouble(), player.deltaMovement.z)

                if (ClientPlayNetworking.canSend(DoubleJumpC2S.ID)) {
                    ClientPlayNetworking.send(DoubleJumpC2S())
                }
            } else if (justPressed && airborne && doubleJumpUsedThisAirTime && hasPerk &&
                player.getItemBySlot(EquipmentSlot.CHEST).`is`(Items.ELYTRA)
            ) {
                // 二段跳已用 → 这一次按跳让给鞘翅。
                // 原版 tickMovement 也会自行判断, 但这里主动补发一次: 上升阶段同样能开滑翔
                // (canGlide 只要求"不在落地/骑乘/漂浮 + 有鞘翅", 服务端也接受), 重复包无副作用。
                player.connection.send(
                    ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING),
                )
            }

            // 冲刺独立于二段跳的滑翔限制。每次按下潜行键只请求一次。
            val sneakPressed = client.options.keyShift.isDown
            val sneakJustPressed = sneakPressed && !sneakHeldLastTick
            sneakHeldLastTick = sneakPressed

            if (sneakJustPressed && ClientPerkNetworking.hasPerk(DashRules.PERK_ID) &&
                ClientPlayNetworking.canSend(DashC2S.ID)
            ) {
                val now = player.level().gameTime
                DashRules.velocityIfReady(player, now, dashReadyAt)?.let { velocity ->
                    dashReadyAt = now + DashRules.COOLDOWN_TICKS
                    player.deltaMovement = velocity
                    ClientPlayNetworking.send(DashC2S())
                }
            }

            // 二段跳、冲刺优先。水上漂只接管疾跑中即将触水的下落。
            if (!sneakPressed) com.randomperks.game.WaterSkipRules.predict(player)

            // 给原版 checkGliding 的让位开关 (下一 tick 生效):
            // 二段跳还没用 → 优先二段跳; 二段跳后仍按住 → 继续压住滑翔, 直到松手后的下一次按下
            DoubleJumpGlideGate.suppress = hasPerk && canDoubleJump &&
                (!doubleJumpUsedThisAirTime || glideSuppressedUntilRelease)
        }
    }
}
