package com.randomperks.mixin;

import com.randomperks.client.AbilityHandler;
import com.randomperks.game.DashRules;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundCooldownPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 原版在客户端主线程处理完冷却包后，同步冲刺的本地预测。 */
@Mixin(ClientPacketListener.class)
public abstract class DashCooldownMixin {
    @Inject(method = "handleItemCooldown", at = @At("TAIL"))
    private void randomperks$restoreDashCooldown(ClientboundCooldownPacket packet, CallbackInfo ci) {
        if (DashRules.COOLDOWN_GROUP.equals(packet.cooldownGroup())) {
            AbilityHandler.INSTANCE.restoreDashCooldown(packet.duration());
        }
    }
}
