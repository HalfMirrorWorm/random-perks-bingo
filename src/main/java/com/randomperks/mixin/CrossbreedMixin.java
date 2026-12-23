package com.randomperks.mixin;

import com.randomperks.game.GardenService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CraftingMenu.class)
public abstract class CrossbreedMixin {
    @Inject(method = "slotChangedCraftingGrid", at = @At("RETURN"))
    private static void randomperks$crossbreed(AbstractContainerMenu menu, ServerLevel level, Player player,
            CraftingContainer grid, ResultContainer output, RecipeHolder<CraftingRecipe> hint, CallbackInfo ci) {
        if (player instanceof ServerPlayer owner) GardenService.preview(menu, owner, grid, output);
    }
}
