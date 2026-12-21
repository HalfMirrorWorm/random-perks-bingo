package com.randomperks.mixin;

import com.randomperks.game.CrawlService;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class CrawlPoseMixin {
    // 陆地爬行使用 SWIMMING 姿势，不打开游泳状态。退出时由 updatePlayerPose 判断头顶空间。
    @Inject(method = "getDesiredPose()Lnet/minecraft/world/entity/Pose;", at = @At("RETURN"), cancellable = true)
    private void randomperks$crawl(CallbackInfoReturnable<Pose> cir) {
        if (CrawlService.overrideable(cir.getReturnValue()) && CrawlService.wantsCrawl((Player) (Object) this)) {
            cir.setReturnValue(Pose.SWIMMING);
        }
    }
}
