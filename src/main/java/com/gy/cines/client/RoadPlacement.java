package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.render.CinesWorldRenderer;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import com.gy.cines.server.data.DataValidator;
import com.gy.cines.util.RoadNetwork;
import com.gy.cines.util.RoadUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.List;

/**
 * 拖拽放置道路（客户端，单条）。
 *
 * 流程和 Cities: Skylines 一样：
 * 1. 手持道路管理器，按住右键，准星指到地面 —— 记下起点；
 * 2. 拖动过程中每帧更新终点，实时画出预览（白色）；
 * 3. 松开右键 —— 把这条道路发给服务端。
 *
 * 和批量模式一样，拖出来的是二次贝塞尔曲线：斜着拖会平滑地拐弯，
 * 单轴拖动仍然是直线。往左还是往右拐由按键切换（B），不再自动挑。
 * 长路会被切成多段，整组一次性发给服务端。
 *
 * 全部位置都在客户端算，但客户端只负责 “提议”：
 * 服务端会再校验权限、坐标范围、数量上限，然后才真正写入并广播。
 * 吸附（吸到节点 / 已有道路上）也在客户端做，因为它只是让预览更好看；
 * 服务端拆分旧路段时按最终坐标自己算，不依赖客户端说 “吸到了哪条”。
 *
 * 右键 + 左键同时按住时是批量 / 车道模式，由 {@link BatchRoadPlacement} 接管，
 * 这里通过 {@link #setBatchMode(boolean)} 让出控制权。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class RoadPlacement {

    /** 准星最远指多远（方块） */
    private static final double MAX_TARGET_DISTANCE = 48.0D;

    private static Vec3 start;
    private static Vec3 end;
    private static Vec3 startTangent;
    private static boolean dragging;

    /** 批量模式接管时这里什么都不做，避免两套拖拽抢同一个预览 */
    private static boolean batchMode;

    private RoadPlacement() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tick(Minecraft.getInstance());
    }

    /**
     * 批量 / 车道模式开关。
     *
     * 打开时会取消正在进行的单条拖拽，避免预览里残留一条普通道路。
     * 关闭由批量模式自己负责（它要等到按键松开才还回控制权）。
     */
    static void setBatchMode(boolean value) {
        if (value && !batchMode) {
            reset();
        }

        batchMode = value;
    }

    static boolean isBatchMode() {
        return batchMode;
    }

    /** 单条拖拽是否正在进行（批量模式用它判断该不该接管） */
    static boolean isDragging() {
        return dragging;
    }

    /**
     * 放弃当前的单条拖拽：不提交、不发请求。
     * 玩家在拖拽途中按下左键时，把这次操作让给批量 / 车道模式。
     */
    static void abort() {
        reset();
    }

    private static void tick(Minecraft minecraft) {
        if (batchMode) {
            return;
        }

        // 打开界面、换维度、退出世界时都把状态清干净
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
        Vec3 target = targetPoint(minecraft, RoadNetwork.SNAP_RADIUS);

        if (!dragging) {
            // 左右键一起按 = 批量模式，先别抢着开始单条拖拽
            if (useDown && attackDown) {
                return;
            }

            if (useDown && target != null) {
                start = target;
                end = target;
                startTangent = tangentAt(target);
                dragging = true;
                updatePreview();
            }
            return;
        }

        if (useDown) {
            if (target != null) {
                end = target;
                updatePreview();
            }
            return;
        }

        // 松开右键：创建道路
        createRoad();
        reset();
    }

    private static void createRoad() {
        if (start == null || end == null) {
            return;
        }

        if (start.distanceTo(end) < DataValidator.MIN_LENGTH) {
            return;
        }

        // 方向 / 可变道属性来自编辑器设置（G），和宽度、颜色一样是 “新建道路的默认值”
        List<LineSegment> route = ClientEditDefaults.applyDefaults(newRoute());

        if (route.isEmpty()) {
            return;
        }

        // 短的一步到位；长路被切成多段，整组一次发出去，避免逐条加入时互相拆分
        if (route.size() == 1) {
            CinesClientRequests.addLine(route.get(0));
        } else {
            CinesClientRequests.addPath(route);
        }
    }

    private static void updatePreview() {
        if (start == null || end == null) {
            return;
        }

        CinesWorldRenderer.setPreview(newRoute());
    }

    /**
     * 按编辑器设置生成路线：曲线模式会顺着起点的上一条路接弯道（避免硬折角），
     * 直线模式不管往哪拖都是直路。
     */
    private static List<LineSegment> newRoute() {
        if (ClientDisplaySettings.curvedRoads()) {
            return RoadUtil.route(
                    start,
                    end,
                    ClientEditDefaults.getWidth(),
                    ClientEditDefaults.getColor(),
                    ClientEditDefaults.isCurveRight(),
                    startTangent
            );
        }

        return RoadUtil.straightRoute(
                start,
                end,
                ClientEditDefaults.getWidth(),
                ClientEditDefaults.getColor()
        );
    }

    /** 起点如果正好落在某条路的端点上，返回那条路在该端点继续前进的方向 */
    private static Vec3 tangentAt(Vec3 point) {
        for (LineSegment line : ClientDataCache.getLines()) {
            if (point.distanceTo(line.end()) < 0.05D) {
                return line.end().subtract(line.curve());
            }

            if (point.distanceTo(line.start()) < 0.05D) {
                return line.start().subtract(line.curve());
            }
        }

        return null;
    }

    private static void reset() {
        start = null;
        end = null;
        startTangent = null;
        dragging = false;
        CinesWorldRenderer.clearPreview();
    }

    private static boolean isHoldingEditor(Player player) {
        return player.getMainHandItem().is(ModItems.ROAD_MANAGER.get())
                || player.getOffhandItem().is(ModItems.ROAD_MANAGER.get());
    }

    /**
     * 准星指到的地面点，并吸附到附近的节点 / 已有道路上。
     *
     * 用 player.pick(...) 自己打一条射线，而不是读 minecraft.hitResult：
     * 后者的更新时机跟 tick 顺序有关，自己算更可控，也方便改距离。
     *
     * @param radius 吸附半径（格）；批量模式用更小的半径，保证车道是整格的
     */
    static Vec3 targetPoint(Minecraft minecraft, double radius) {
        if (minecraft.player == null) {
            return null;
        }

        HitResult hit = minecraft.player.pick(MAX_TARGET_DISTANCE, 1.0F, false);

        if (!(hit instanceof BlockHitResult blockHit)
                || blockHit.getType() != HitResult.Type.BLOCK) {
            return null;
        }

        BlockPos pos = blockHit.getBlockPos();
        Vec3 location = blockHit.getLocation();
        AABB box = new AABB(pos);

        // 和服务端一致：点一定夹在被点击的方块内部
        Vec3 point = new Vec3(
                Mth.clamp(location.x, box.minX, box.maxX),
                Mth.clamp(location.y, box.minY, box.maxY),
                Mth.clamp(location.z, box.minZ, box.maxZ)
        );

        // 建路的端点先吸到方块中心，路中线才会压在方块中间而不是方块边上。
        // radius == 0 是曲线编辑器的自由控制点，那里要保持能拖到任意位置。
        Vec3 aligned = radius > 0.0D ? RoadUtil.blockCenter(point) : point;

        return RoadNetwork.snap(aligned, ClientDataCache.getLines(), radius);
    }
}
