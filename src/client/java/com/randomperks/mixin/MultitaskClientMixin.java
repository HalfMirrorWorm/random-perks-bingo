package com.randomperks.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.randomperks.game.MultitaskService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MultitaskClientMixin {
    @Shadow public LocalPlayer player;
    @Shadow private int rightClickDelay;

    // 右键松开时仍须执行原版 releaseUsingItem。只放开按住使用键时的攻击输入。
    @ModifyExpressionValue(method = "handleKeybinds", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z"))
    private boolean randomperks$allowAttack(boolean using) {
        return using && (!((Minecraft)(Object)this).options.keyUse.isDown() || !MultitaskService.enabled(player));
    }

    @ModifyExpressionValue(method = "continueAttack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z"))
    private boolean randomperks$allowMining(boolean using) {
        return using && !MultitaskService.enabled(player);
    }

    @ModifyExpressionValue(method = "startUseItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;isDestroying()Z"))
    private boolean randomperks$allowEating(boolean mining) {
        return mining && !MultitaskService.enabled(player);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void randomperks$slowRepeat(CallbackInfo ci) {
        if (rightClickDelay > 0 && player != null && player.tickCount % 4 == 0 && MultitaskService.slowed(player))
            rightClickDelay++;
    }
}
