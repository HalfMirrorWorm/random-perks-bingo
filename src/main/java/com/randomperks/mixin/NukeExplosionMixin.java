package com.randomperks.mixin;

import com.randomperks.game.NukeExplosionService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * "核电轻而易举": 召唤出的闪电苦力怕爆炸后, 把被炸成空气的方块填成随机矿石。
 *
 * <p>26.3 的爆炸实现是 {@link ServerExplosion}: {@code explode()} 先算爆炸位置列表,
 * 再破坏方块 / 点火。这里在 {@code calculateExplodedPositions} 的 RETURN 缓存列表,
 * 在 {@code explode} 的 TAIL 按列表补矿。
 *
 * <p>注意: {@code calculateExplodedPositions} 返回的是**整颗爆炸的球形体积**,
 * 默认 {@code shouldBlockExplode} 对空气也返回 true, 空气不会扣威力。所以这里在
 * 爆炸发生前先筛掉原本就是空气的位置, 只留下"爆炸前有方块"的坐标; {@code fillOres}
 * 再检查爆炸后是否变成空气 —— 抗爆方块 (仍是原方块) 与原本的空气都不会被动。
 *
 * <p>只对带 {@link NukeExplosionService#CREEPER_TAG} 的苦力怕生效, 普通苦力怕不受影响。
 */
@Mixin(ServerExplosion.class)
public abstract class NukeExplosionMixin {

    @Unique
    private List<BlockPos> randomperks$explodedPositions;

    @Inject(method = "calculateExplodedPositions", at = @At("RETURN"))
    private void randomperks$capturePositions(CallbackInfoReturnable<List<BlockPos>> cir) {
        ServerExplosion self = (ServerExplosion) (Object) this;
        ServerLevel level = self.level();
        List<BlockPos> all = cir.getReturnValue();
        List<BlockPos> kept = new ArrayList<>(all.size());
        for (BlockPos pos : all) {
            // 此刻方块还没被破坏: 非空气 = 原本存在的方块
            if (!level.getBlockState(pos).isAir()) kept.add(pos);
        }
        this.randomperks$explodedPositions = kept;
    }

    @Inject(method = "explode", at = @At("TAIL"))
    private void randomperks$fillOres(CallbackInfoReturnable<Integer> cir) {
        ServerExplosion self = (ServerExplosion) (Object) this;
        Entity source = self.getDirectSourceEntity();
        if (!NukeExplosionService.INSTANCE.isMarked(source)) return;

        List<BlockPos> positions = this.randomperks$explodedPositions;
        if (positions == null || positions.isEmpty()) return;
        NukeExplosionService.INSTANCE.fillOres(self.level(), positions);
    }
}
