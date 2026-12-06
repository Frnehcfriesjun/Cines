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
 * 一次会沿拖动方向放出一整组平行道路 —— 中间一条 + 两侧各 laneCount 条，
 * 也就是 laneCount * 2 + 1 条，正好是“道路两侧的车道”。
 *
 * 和单条拖拽（{@link RoadPlacement}）的分工：
 * - 右键单独按 → 单条拖拽；
 * - 右键 + 左键一起按 → 这里接管，并让 RoadPlacement 暂时让出控制权。
 *
 * 折点会吸到整数格角（{@link RoadUtil#corners}），所以车道在拐弯处也是整格的，
 * 一组车道形状完全一致、不会互相穿插。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class BatchRoadPlacement {

    /** 每条车道之间的间距（格） */
    public static final double LANE_SPACING = 2.0D;

    /** 两侧各放几条车道（默认 1 → 共 3 条） */
    public static final int DEFAULT_LANES = 1;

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
            updatePreview();
            return;
        }

        if (both) {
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

        List<LineSegment> segments = RoadUtil.lanes(
                start,
                end,
                ClientEditDefaults.getWidth(),
                ClientEditDefaults.getColor(),
                DEFAULT_LANES,
                LANE_SPACING
        );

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
                DEFAULT_LANES,
                LANE_SPACING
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
