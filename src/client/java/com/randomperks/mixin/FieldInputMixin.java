package com.randomperks.mixin;

import com.randomperks.client.FieldInput;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class FieldInputMixin {
    @Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
    private void randomperks$grab(CallbackInfo ci) {
        if (FieldInput.pick((Minecraft)(Object)this)) ci.cancel();
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void randomperks$start(CallbackInfo ci) {
        if (FieldInput.begin((Minecraft)(Object)this)) ci.cancel();
    }

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void randomperks$launch(CallbackInfoReturnable<Boolean> cir) {
        if (FieldInput.attack()) cir.setReturnValue(false);
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void randomperks$hold(boolean attacking, CallbackInfo ci) {
        if (FieldInput.capturing() || FieldInput.gunHeld()) ci.cancel();
    }
}
