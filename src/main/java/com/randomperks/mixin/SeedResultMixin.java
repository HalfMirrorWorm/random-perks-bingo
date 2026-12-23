package com.randomperks.mixin;

import com.randomperks.game.GardenService;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ResultSlot.class)
public abstract class SeedResultMixin {
    @Shadow @Final private CraftingContainer craftSlots;
    @Shadow @Final private Player player;

    @Inject(method = "getRemainingItems", at = @At("HEAD"), cancellable = true)
    private void randomperks$consumeSeeds(CraftingInput input, Level level, CallbackInfoReturnable<NonNullList<ItemStack>> cir) {
        if (player instanceof ServerPlayer owner && GardenService.take(owner, craftSlots))
            cir.setReturnValue(NonNullList.withSize(input.size(), ItemStack.EMPTY));
    }
}
