package com.randomperks.mixin;

import com.randomperks.client.FieldInput;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MagnetScrollMixin {
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void randomperks$distance(long window, double dx, double dy, CallbackInfo ci) {
        if (FieldInput.scroll(dy)) ci.cancel();
    }
}
