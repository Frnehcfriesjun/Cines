package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.render.CinesWorldRenderer;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import com.gy.cines.util.RoadUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.List;

/**
 * 批量放置 / 车道（客户端）。
 *
 * 操作：手持道路管理器，右键 + 左键同时按住并拖动，松开任意一个键即完成。
 * 一次会沿拖动方向放出一整组平行道路 —— 两侧各 laneCount 条，
 * 设置里开着中间线时再加上中间一条（laneCount * 2 + 1 条），
 * 关掉中间线时整组偏移半档（laneCount * 2 条，也就是偶数车道）。
 * laneCount 和中间线开关都来自设置界面，预览和放置都用同一个值。
 *
 * 和单条拖拽（{@link RoadPlacement}）的分工：
 * - 右键单独按 → 单条拖拽；
 * - 右键 + 左键一起按 → 这里接管，并让 RoadPlacement 暂时让出控制权。
 *
 * 拖动出来的路是二次贝塞尔曲线：斜着拖时控制点落在折角上，得到一个平滑的弯
 * 而不是 90° 直角；往左还是往右弯由按键切换（ClientEditDefaults.isCurveRight），
 * 不再是按拖动方向自动挑。单轴拖动仍然是直线。起终点吸到方块中心
 * （{@link RoadUtil#curve}），所以一组车道形状完全一致、不会互相穿插。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class BatchRoadPlacement {

    /** 车道间距的下限（格）：宽度再窄，两条车道也不会完全叠在一起 */
    private static final double MIN_LANE_SPACING = 0.5D;

    /**
     * 相邻车道中线之间的距离（格）：直接等于道路宽度，两条车道正好边缘相接。
     *
     * 以前这里固定写死 2 格，默认 3 格宽的车道就已经互相压掉一格；
     * 把宽度调到 7 格想画大车道时，整组车道会叠成一坨，寻路那边虽然按宽度
     * 放宽了变道距离，实际却看不出也走不出 “并排车道” 的样子。
     * 现在间距跟着宽度走，宽车道并排时中心相距就是一个宽度，
     * 变道距离（两条路半宽之和 + 余量）刚好覆盖，宽车道也能正常变道。
     */
    public static double laneSpacing() {
        return Math.max(
                MIN_LANE_SPACING,
                ClientEditDefaults.getWidth() + ClientEditDefaults.getLaneGap()
        );
    }

    /** 批量模式的吸附半径：小一点，让车道落在整格上 */
    private static final double SNAP_RADIUS = 1.0D;

    private static Vec3 start;
    private static Vec3 end;
    private static boolean active;

    private BatchRoadPlacement() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tick(Minecraft.getInstance());
    }

    private static void tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            reset();
            return;
        }

        if (!isHoldingEditor(minecraft.player)) {
            reset();
            return;
        }

        boolean useDown = minecraft.options.keyUse.isDown();
        boolean attackDown = minecraft.options.keyAttack.isDown();
        boolean both = useDown && attackDown;

        if (!active) {
            // 两个键都松开了，把控制权还给单条拖拽
            if (!useDown && RoadPlacement.isBatchMode()) {
                RoadPlacement.setBatchMode(false);
            }

            if (!both) {
                return;
            }

            // 左键按下就表示要批量放：正在进行中的单条拖拽直接让位，不提交
            if (RoadPlacement.isDragging()) {
                RoadPlacement.abort();
            }

            Vec3 target = RoadPlacement.targetPoint(minecraft, SNAP_RADIUS);

            if (target == null) {
                return;
            }

            start = target;
            end = target;
            active = true;
            RoadPlacement.setBatchMode(true);

            // 左键是这次的起手式：如果刚才已经按住左键在挖方块，赶紧停下，
            // 不然服务端会继续把那个方块挖掉（取消 LeftClickBlock 在生存模式拦不住）。
            if (minecraft.gameMode != null) {
                minecraft.gameMode.stopDestroyBlock();
            }

            updatePreview();
            return;
        }

        if (both) {
            if (minecraft.gameMode != null && minecraft.gameMode.isDestroying()) {
                minecraft.gameMode.stopDestroyBlock();
            }

            Vec3 target = RoadPlacement.targetPoint(minecraft, SNAP_RADIUS);

            if (target != null) {
                end = target;
                updatePreview();
            }
            return;
        }

        // 松开任意一个键：整组道路一次性提交
        finish();

        active = false;
        start = null;
        end = null;
        CinesWorldRenderer.clearPreview();

        // 右键还按着就先别让单条拖拽接手，等它松开
        if (!useDown) {
            RoadPlacement.setBatchMode(false);
        }
    }

    private static void finish() {
        if (start == null || end == null) {
            return;
        }

        // 整组车道用同一套方向 / 可变道属性，来自编辑器设置（G）
        List<LineSegment> segments = ClientEditDefaults.applyDefaults(RoadUtil.lanes(
                start,
                end,
                ClientEditDefaults.getWidth(),
                ClientEditDefaults.getColor(),
                ClientEditDefaults.getLanesPerSide(),
                laneSpacing(),
                ClientEditDefaults.hasCenterLine(),
                ClientEditDefaults.isCurveRight()
        ));

        if (segments.isEmpty()) {
            return;
        }

        CinesClientRequests.addPath(segments);
    }

    private static void updatePreview() {
        if (start == null || end == null) {
            return;
        }

        CinesWorldRenderer.setPreview(RoadUtil.lanes(
                start,
                end,
                ClientEditDefaults.getWidth(),
                ClientEditDefaults.getColor(),
                ClientEditDefaults.getLanesPerSide(),
                laneSpacing(),
                ClientEditDefaults.hasCenterLine(),
                ClientEditDefaults.isCurveRight()
        ));
    }

    private static void reset() {
        if (active) {
            CinesWorldRenderer.clearPreview();
        }

        active = false;
        start = null;
        end = null;
        RoadPlacement.setBatchMode(false);
    }

    private static boolean isHoldingEditor(Player player) {
        return player.getMainHandItem().is(ModItems.ROAD_MANAGER.get())
                || player.getOffhandItem().is(ModItems.ROAD_MANAGER.get());
    }
}
