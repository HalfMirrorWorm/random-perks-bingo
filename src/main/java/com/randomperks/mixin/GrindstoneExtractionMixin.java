package com.randomperks.mixin;

import com.randomperks.game.MaterialRecovery;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.world.inventory.GrindstoneMenu$4")
public abstract class GrindstoneExtractionMixin {
    @Inject(method = "onTake", at = @At("HEAD"))
    private void randomperks$save(Player owner, ItemStack result, CallbackInfo ci) {
        if (owner instanceof ServerPlayer player) MaterialRecovery.grind(player);
    }
}
