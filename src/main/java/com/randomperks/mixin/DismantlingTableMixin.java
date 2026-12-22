package com.randomperks.mixin;

import com.randomperks.game.DismantlingTableService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 只接收服务端工作台空产物格的普通点击。其余点击继续走原版菜单。 */
@Mixin(AbstractContainerMenu.class)
public abstract class DismantlingTableMixin {
    @Inject(method = "clicked", at = @At("HEAD"), cancellable = true)
    private void randomperks$dismantle(int slot, int button, ContainerInput input, Player player, CallbackInfo ci) {
        if (slot == CraftingMenu.RESULT_SLOT && input == ContainerInput.PICKUP && (button == 0 || button == 1)
                && player instanceof ServerPlayer owner && (Object) this instanceof CraftingMenu table
                && DismantlingTableService.INSTANCE.tryDismantle(owner, table)) {
            ci.cancel();
        }
    }
}
