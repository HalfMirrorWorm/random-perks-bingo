package com.randomperks.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.randomperks.client.CrawlInput;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
public abstract class CrawlKeyMixin {
    // 观察原始按下和松开，兼容切换潜行、鼠标绑定以及同一游戏刻内的短按。
    @Inject(method = "set(Lcom/mojang/blaze3d/platform/InputConstants$Key;Z)V", at = @At("HEAD"))
    private static void randomperks$tapSneak(InputConstants.Key key, boolean down, CallbackInfo ci) {
        CrawlInput.onKey(key, down);
    }
}
