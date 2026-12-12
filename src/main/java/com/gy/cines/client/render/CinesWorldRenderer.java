package com.gy.cines.client.render;

import com.gy.cines.Cines;
import com.gy.cines.client.ClientDisplaySettings;
import com.gy.cines.client.Navigation;
import com.gy.cines.data.Junction;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.data.RoadJunctions;
import com.gy.cines.item.ModItems;
import com.gy.cines.traffic.SignalConfig;
import com.gy.cines.traffic.TrafficSignals;
import com.gy.cines.traffic.TrafficVehicle;
import com.gy.cines.util.RoadNetwork;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.level.LightLayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 世界里的道路渲染。
 *
 * 渲染分两步：
 * - 每条道路：一条有宽度的 “带子”（四边形，不是 GL 线段，所以宽度是真实世界宽度）；
 * - 每个节点：一个圆点 + 外围细圆环，半径 = 圆点半径 + 0.2 格。
 *
 * 节点不是存在数据里的，而是从所有道路端点推导出来的（见 RoadNetwork）：
 * 同一个路口无论连了几条路，圆点只画一次，不会互相叠在一起。
 * 节点只在玩家手持任意一个 Cines 编辑物品时显示，平时画面保持干净。
 *
 * POI 不画成立杆，而是画成一个始终朝向相机、悬在节点上方的圆形图标。
 * 导航路线画成一条亮色带子，铺在道路上面一点。
 *
 * 颜色来自 LineSegment.color()，由调用处作为参数传进每个绘制函数。
 *
 * 为什么用四边形而不是 GL_LINES？
 * 原版 RenderType.lines() 的线宽被显卡限制（Windows 上基本只有 1px），
 * 而且不随距离变化。用四边形才能真正画出 “3 格宽” 的道路。
 *
 * 数据来源只有一个：ClientDataCache。渲染器自己不保存道路列表。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class CinesWorldRenderer {

    /** 圆点比线宽粗多少倍（1.5 = 半径是线宽的一半的 1.5 倍） */
    private static final double DOT_SCALE = 1.5D;

    /** 圆点最小半径，防止细线的节点小到看不见 */
    private static final double MIN_DOT_RADIUS = 0.3D;

    /** 外环离圆点外缘多远（格） */
    private static final double RING_OFFSET = 0.2D;

    /** 外环本身的粗细（格） */
    private static final double RING_THICKNESS = 0.08D;

    /** 圆环 / 圆点用多少段近似，越大越圆也越费性能 */
    private static final int CIRCLE_SEGMENTS = 24;

    /** 一条弯道拆成多少段折线来画，越大越平滑 */
    private static final int CURVE_SEGMENTS = 16;

    /** 拐角处 miter 最多伸到半宽的几倍，防止急转弯时拉出一根长尖刺 */
    private static final double MAX_MITER = 3.0D;

    /** miter 的最小 cos 值（约 70° 折角），再尖就直接用半宽，不再延伸 */
    private static final double MIN_MITER_COS = 0.34D;

    /** 拖拽预览的颜色（不透明白色，方便和正式道路区分） */
    private static final int PREVIEW_COLOR = 0xFFFFFFFF;

    /** 竖直方向抬高一点，避免和地面闪烁（z-fighting） */
    private static final double SURFACE_OFFSET = 0.03D;

    /** 超过这个距离的道路 / POI 不渲染（方块） */
    private static final double MAX_RENDER_DISTANCE = 256.0D;

    // ----- 节点缓存 -----

    /** ClientDataCache 每次更新都会换一个新列表，比较引用就知道要不要重算节点 */
    private static List<LineSegment> cachedLines;
    private static List<RoadNetwork.Node> cachedNodes = List.of();

    // ----- 路口白框 -----

    /**
     * 路口白框比道路标线再抬高一点点。
     * 共面重绘会闪烁（z-fighting），抬 0.004 格肉眼看不出高低，却能把闪点盖干净。
     */
    private static final double JUNCTION_LIFT = 0.004D;

    /** 节点坐标量化倍数，和 RoadNetwork 一致：0.01 格以内算同一个节点 */
    private static final double NODE_QUANTIZE = 100.0D;

    /** 白框从最大路宽再往外放这么多格 */
    private static final double JUNCTION_MARGIN = 0.6D;

    /** 白框线宽（格） */
    private static final double JUNCTION_BORDER_WIDTH = 0.04D;

    /** 白框颜色：纯白 */
    private static final int JUNCTION_BORDER_COLOR = 0xFFFFFFFF;

    private static long cachedJunctionSignature = -1L;
    private static List<JunctionBorder> cachedJunctionBorders = List.of();

    /** 拐角补缝缓存的线段列表与多边形 */
    private static List<LineSegment> cachedBendLines;
    private static List<JunctionBorder> cachedBendBorders = List.of();

    /** 拖拽中的预览道路（单条拖拽是 1 条，批量 / 车道是一整组），空表示没在拖 */
    private static List<LineSegment> previewLines = List.of();

    /** 由 RoadPlacement / BatchRoadPlacement 每帧更新 */
    public static void setPreview(List<LineSegment> lines) {
        previewLines = List.copyOf(lines);
    }

    public static void clearPreview() {
        previewLines = List.of();
    }

    /**
     * 曲线编辑器的预览（正在改的那条路 + 控制点手柄）。
     *
     * 和拖拽预览分开存：三个模式各写各的，谁也不会把别人的预览清掉。
     */
    private static List<LineSegment> editorPreview = List.of();

    public static void setEditorPreview(List<LineSegment> lines) {
        editorPreview = List.copyOf(lines);
    }

    public static void clearEditorPreview() {
        editorPreview = List.of();
    }

    // ----- POI 图标（朝向相机的圆形标签） -----

    /** 图标中心比道路高多少格，避免贴在地面被切一半 */
    private static final double POI_ICON_HEIGHT = 0.9D;

    /** 圆形图标半径 */
    private static final double POI_ICON_RADIUS = 0.38D;

    /** 外圈描边的厚度 */
    private static final double POI_ICON_RING = 0.06D;

    // ----- 导航路线 -----

    /** 导航路线比道路宽一点，好认 */
    private static final float NAVIGATION_WIDTH = 0.35F;

    /** 导航路线颜色（亮青色） */
    private static final int NAVIGATION_COLOR = 0xFF32D2FF;

    /** 导航路线再抬高一点，压住道路不闪 (z-fighting) */
    private static final double NAVIGATION_LIFT = 0.05D;

    // ----- 标线颜色 -----

    /** 路面颜色亮度低于这个值就用白色标线，否则用黑色，保证在路面上看得清 */
    private static final double ARROW_DARK_LUMINANCE = 0.5D;

    /** 标线比地面再抬高一点，压在地面上不闪 */
    private static final double MARKING_LIFT = 0.015D;

    // ----- 交通车辆 -----

    /** 车身比路面再抬高一点，不会陷进路面 */
    private static final double VEHICLE_LIFT = 0.0D;

    /** 车模相对路面的额外高度补偿：GeckoLib 模型底部实测比路面高约 4 像素。 */
    private static final double VEHICLE_MODEL_DROP = -0.25D;

    /** 车灯颜色：暖白前灯 / 红色刹车灯 */
    private static final int HEADLIGHT_COLOR = 0xFFFFF2B0;
    private static final int BRAKE_LIGHT_COLOR = 0xFFFF2A2A;

    /** 驾驶舱玻璃与轮胎的颜色 */
    private static final int GLASS_COLOR = 0xFF263238;
    private static final int WHEEL_COLOR = 0xFF1B1B1B;
    private static final int HUB_COLOR = 0xFFB8BCC2;
    private static final int UNDERBODY_COLOR = 0xFF15161A;
    private static final int BUMPER_COLOR = 0xFF2E2E33;
    private static final int MIRROR_COLOR = 0xFF23262B;

    /** 车辆配色：按 UUID 哈希从这里面挑一个，同一辆车颜色永远一样 */
    private static final int[] VEHICLE_COLORS = {
            0xFFE8E8E8,
            0xFFD34F4F,
            0xFF4F7FD3,
            0xFF4FBF77,
            0xFFE0B34F,
            0xFF8B5CD6,
            0xFF3FBFC0
    };

    /** 服务端大约每 4 tick（200ms）发一次车辆位置；插值就按这个周期走 */
    private static final long VEHICLE_UPDATE_NANOS = 150_000_000L;

    /** 每辆车的插值状态（渲染线程私有），把 5Hz 的快照插成连续移动 */
    private static final Map<UUID, VehicleInterp> vehicleInterps = new HashMap<>();

    /** 调试轨迹：车辆 id -> 最近走过的位置（最新在队尾） */
    private static final Map<UUID, Deque<TrailPoint>> vehicleTrails = new HashMap<>();

    private static final double TRAIL_OFFSET = 0.05D;
    private static final double TRAIL_HALF_WIDTH = 0.035D;
    private static final int TRAIL_COLOR = 0xFF66E0FF;
    private static final int TRAIL_END_COLOR = 0xFFFFFFFF;
    private static final int TRAIL_HEADING_COLOR = 0xFFFF9A3D;
    private static final int TRAIL_PATH_COLOR = 0xFF8CFF66;
    private static final double PROBE_LENGTH = 4.5D;

    private CinesWorldRenderer() {
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        // 半透明方块之后渲染：水面、玻璃之上的覆盖层效果最自然
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level == null) {
            return;
        }

        // 缓存里的数据属于另一个维度时不要画（例如刚传送、同步包还没到）
        if (!ClientDataCache.isForDimension(minecraft.level.dimension().location())) {
            return;
        }

        List<LineSegment> lines = ClientDataCache.getLines();
        List<Poi> pois = ClientDataCache.getPois();

        List<LineSegment> preview = previewLines;
        List<LineSegment> editing = editorPreview;
        List<Vec3> navigation = Navigation.points();

        net.minecraft.resources.ResourceLocation dimension = minecraft.level.dimension().location();
        ClientTrafficCache.Snapshot trafficSnapshot = ClientTrafficCache.get(dimension);
        List<TrafficVehicle> vehicles = trafficSnapshot.vehicles();
        double trafficTime = ClientTrafficCache.simTime(dimension);
        double signalGreen = trafficSnapshot.signalGreenSeconds();
        double signalYellow = trafficSnapshot.signalYellowSeconds();

        if (lines.isEmpty() && pois.isEmpty() && preview.isEmpty()
                && editing.isEmpty() && navigation.isEmpty() && vehicles.isEmpty()) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();

        // POI 图标是面向相机的 billboard：用相机朝向算出图标的 “右” 和 “上”
        Vec3 look = Vec3.directionFromRotation(
                event.getCamera().getXRot(),
                event.getCamera().getYRot()
        );
        Vec3 billboardRight = billboardRight(look);
        Vec3 billboardUp = billboardRight.cross(look);

        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        // 世界坐标 -> 相机相对坐标：所有顶点都用世界坐标算，这里统一平移
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f matrix = poseStack.last().pose();

        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        VertexConsumer consumer = buffers.getBuffer(RenderType.DEBUG_QUADS);

        boolean showRoads = ClientDisplaySettings.showRoads();
        boolean showTraffic = ClientDisplaySettings.showTraffic();
        boolean showSignals = ClientDisplaySettings.showSignals();

        // 道路本体只画标线：两侧边线 + 边线内侧小三角 + 车道中心虚线
        if (showRoads) {
            List<JunctionShape> junctions = junctionShapes(lines, dimension);

            for (LineSegment line : lines) {
                if (!isVisible(camera, line)) {
                    continue;
                }

                renderSegment(consumer, matrix, line, line.color(), junctions);
            }

            for (JunctionShape junction : junctions) {
                if (isWithinRenderDistance(camera, junction.center(), 2.0D)) {
                    renderJunctionBorder(consumer, matrix, junction);
                }
            }

            // 停止线是道路标线的一部分（跟信号灯有没有无关），跟着“显示道路”走
            for (JunctionShape junction : junctions) {
                if (!isWithinRenderDistance(camera, junction.center(), 4.0D)) {
                    continue;
                }

                for (ArmMark arm : junction.arms()) {
                    renderStopLine(consumer, matrix, arm);
                }
            }

            // 两条角度不同的路在端点相接时不是路口：补一块边框，盖住拐角外侧的 V 形缺口
            for (JunctionBorder bend : bendBorders(lines)) {
                if (isWithinRenderDistance(camera, bend.center(), 2.0D)) {
                    renderBorderPolygon(consumer, matrix, bend.polygon());
                }
            }

            // 路口走向标属于路口本身，跟道路开关一起显示
            renderJunctionArrows(consumer, matrix, junctions, camera);
        }

        // 划线式编辑：选中一条车道口后，跟着准星画预览线
        renderLinkPreview(consumer, matrix);

        // 车辆：服务端模拟出来的位置，客户端只画一个小盒子
        if (showTraffic) {
            renderVehicles(
                    poseStack, consumer, matrix, vehicles, camera, buffers,
                    event.getPartialTick().getGameTimeDeltaPartialTick(false)
            );
        }

        // 红绿灯、停止线、人行道：路口附属物单独一个开关
        if (showSignals) {
            renderSignals(
                    consumer, matrix, lines, camera,
                    trafficTime, signalGreen, signalYellow, dimension
            );
        }

        // 节点单独画：同一个路口只画一个圆点。
        // 不拿任何编辑物品时节点全部隐藏，避免平时画面里飘着一堆圆点。
        if (showRoads && minecraft.player != null && ModItems.isHoldingTool(minecraft.player)) {
            for (RoadNetwork.Node node : nodesOf(lines)) {
                if (isWithinRenderDistance(camera, node.position(), 2.0D)) {
                    renderDot(consumer, matrix, node.position(), node.width(), node.color());
                }
            }
        }

        for (Poi poi : pois) {
            if (isWithinRenderDistance(camera, poi.position(), POI_ICON_HEIGHT)) {
                renderPoi(consumer, matrix, poi, billboardRight, billboardUp, look);
            }
        }

        // POI 名称 + 人数（住宅是居住人数，其它 POI 是当前停在里面的人数）。
        // 文字单独用一个 immediate BufferSource：共享的 BufferSource 不能整体 flush，
        // 否则会把还在用的 builder 结束掉，下一次 getBuffer 拿回一个“没在构建”的 builder（Not building!）。
        try (com.mojang.blaze3d.vertex.ByteBufferBuilder textBuffer =
                     new com.mojang.blaze3d.vertex.ByteBufferBuilder(512)) {
            MultiBufferSource.BufferSource textBuffers = MultiBufferSource.immediate(textBuffer);

            renderPoiLabels(
                    minecraft,
                    poseStack,
                    textBuffers,
                    pois,
                    camera,
                    event.getCamera().getYRot(),
                    minecraft.level.dimension().location()
            );
            renderVehicleDebugLabels(
                    minecraft,
                    poseStack,
                    textBuffers,
                    camera,
                    event.getCamera().getYRot()
            );

            textBuffers.endBatch();
        }

        // 导航路线：这些点已经是沿真实道路曲线采样出来的，整条一次画完。
        // 若两点一段各画各的，弯道上相邻两段的横截面方向不同，外侧会裂开小缝。
        if (navigation.size() >= 2) {
            Vec3[] route = new Vec3[navigation.size()];

            for (int i = 0; i < route.length; i++) {
                route[i] = navigation.get(i).add(0.0D, NAVIGATION_LIFT, 0.0D);
            }

            renderRibbon(consumer, matrix, route, NAVIGATION_WIDTH, NAVIGATION_COLOR);
        }

        // 拖拽预览：和正式道路一样的形状，但用白色
        for (LineSegment line : preview) {
            renderSegment(consumer, matrix, line, PREVIEW_COLOR);
            renderDot(consumer, matrix, line.start(), line.width(), PREVIEW_COLOR);
            renderDot(consumer, matrix, line.end(), line.width(), PREVIEW_COLOR);
        }

        // 曲线编辑器：白色显示改完之后的样子 + 从中点到控制点的细手柄
        for (LineSegment line : editing) {
            renderSegment(consumer, matrix, line, PREVIEW_COLOR);
            renderDot(consumer, matrix, line.start(), line.width(), PREVIEW_COLOR);
            renderDot(consumer, matrix, line.end(), line.width(), PREVIEW_COLOR);
        }

        poseStack.popPose();

        // 把这一批顶点真正提交给显卡；文字已经在自己的 buffer 里提交过了。
        // 注意这里只能 endBatch(DEBUG_QUADS)，不能 endBatch() 整个 BufferSource。
        buffers.endBatch(RenderType.DEBUG_QUADS);
    }

    /**
     * 在 POI 图标上方画名称和人数。
     *
     * 住宅显示居住人数，其它 POI 显示当前停在里面的人数（服务端算好随交通快照下发）。
     * 文字始终面向相机，用 SEE_THROUGH 模式，不会被方块挡住。
     */
    private static void renderVehicleDebugLabels(
            Minecraft minecraft,
            PoseStack poseStack,
            MultiBufferSource buffers,
            Vec3 camera,
            float cameraYaw
    ) {
        for (VehicleDebugLabel label : vehicleDebugLabels) {
            if (!isWithinRenderDistance(camera, label.position(), 3.0D)) {
                continue;
            }

            poseStack.pushPose();
            poseStack.translate(label.position().x, label.position().y, label.position().z);
            poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-cameraYaw));
            float vehicleScale = (float) Math.max(0.018D, Math.min(0.05D, camera.distanceTo(label.position()) * 0.004D));
            poseStack.scale(-vehicleScale, -vehicleScale, vehicleScale);
            Matrix4f labelMatrix = poseStack.last().pose();
            float width = minecraft.font.width(label.text());
            minecraft.font.drawInBatch(label.text(), -width / 2.0F, 0.0F, 0xFFFFE066, false, labelMatrix, buffers, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
            poseStack.popPose();
        }
    }

    private static void renderPoiLabels(
            Minecraft minecraft,
            PoseStack poseStack,
            MultiBufferSource buffers,
            List<Poi> pois,
            Vec3 camera,
            float cameraYaw,
            net.minecraft.resources.ResourceLocation dimension
    ) {
        ClientTrafficCache.Snapshot snapshot = ClientTrafficCache.get(dimension);

        for (Poi poi : pois) {
            if (!isWithinRenderDistance(camera, poi.position(), POI_ICON_HEIGHT)) {
                continue;
            }

            int people = poi.type() == Poi.Type.HOUSE
                    ? poi.residents()
                    : snapshot.peopleAt(poi.id(), dimension);

            String text = people > 0
                    ? poi.label() + " (" + people + ")"
                    : poi.label();

            poseStack.pushPose();
            poseStack.translate(
                    poi.position().x,
                    poi.position().y + POI_ICON_HEIGHT + 0.55D,
                    poi.position().z
            );
            poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-cameraYaw));
            float poiScale = (float) Math.max(0.018D, Math.min(0.055D, camera.distanceTo(poi.position()) * 0.004D));
            poseStack.scale(-poiScale, -poiScale, poiScale);
            Matrix4f labelMatrix = poseStack.last().pose();
            float width = minecraft.font.width(text);
            minecraft.font.drawInBatch(text, -width / 2.0F, 0.0F, 0xFFFFFFFF, false, labelMatrix, buffers, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
            poseStack.popPose();
        }
    }

    /**
     * 取节点列表。
     *
     * 节点是从线段端点推导的，每次数据变化都要重算；
     * 但渲染是每帧都跑的，所以用列表引用做缓存，数据没变就直接用上次的结果。
     */
    private static List<RoadNetwork.Node> nodesOf(List<LineSegment> lines) {
        if (lines != cachedLines) {
            cachedLines = lines;
            cachedNodes = RoadNetwork.nodes(lines);
        }

        return cachedNodes;
    }

    // -------------------- 路口补缝 --------------------

    /** 一个路口的白色边框：由各来向的停止线半平面裁出来的多边形，顶点已抬到路面上 */
    private record JunctionBorder(Vec3 center, List<Vec3> polygon) {
    }

    /**
     * 用每条来向的停止线当“半平面”把路口裁成一个多边形。
     *
     * 每条来向贡献一条边，边到路口的距离就是那条路自己的停止线距离；
     * 来向不足 4 条时补上虚拟边（方向和已有来向都差 45° 以上），
     * 让路口始终是个封闭的四边以上的框，而不是缺一边的三角形。
     */
    private static List<Vec3> junctionPolygon(JunctionShape shape) {
        Vec3 center = shape.center();
        List<Vec3> points = new ArrayList<>();

        for (ArmMark arm : shape.arms()) {
            Vec3 stop = center.add(arm.direction().scale(arm.stopDistance()));
            Vec3 side = perpendicular(arm.direction()).scale(arm.halfWidth());

            points.add(stop.add(side));
            points.add(stop.subtract(side));
        }

        if (points.size() < 3) {
            return List.of();
        }

        points.sort((a, b) -> {
            int byX = Double.compare(a.x, b.x);
            return byX != 0 ? byX : Double.compare(a.z, b.z);
        });

        List<Vec3> hull = new ArrayList<>();

        for (Vec3 point : points) {
            while (hull.size() >= 2 && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), point) <= 0.0D) {
                hull.remove(hull.size() - 1);
            }

            hull.add(point);
        }

        int lowerSize = hull.size() + 1;

        for (int i = points.size() - 2; i >= 0; i--) {
            Vec3 point = points.get(i);

            while (hull.size() >= lowerSize && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), point) <= 0.0D) {
                hull.remove(hull.size() - 1);
            }

            hull.add(point);
        }

        hull.remove(hull.size() - 1);

        return hull.size() >= 3 ? hull : points;
    }
    /** 二维（水平面）凸包：单调链，返回逆时针顶点；点数不足时原样返回 */
    private static List<Vec3> convexHull(List<Vec3> points) {
        if (points.size() < 3) {
            return points;
        }

        List<Vec3> sorted = new ArrayList<>(points);
        sorted.sort((a, b) -> {
            int byX = Double.compare(a.x, b.x);
            return byX != 0 ? byX : Double.compare(a.z, b.z);
        });

        List<Vec3> hull = new ArrayList<>();

        for (Vec3 point : sorted) {
            while (hull.size() >= 2 && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), point) <= 0.0D) {
                hull.remove(hull.size() - 1);
            }

            hull.add(point);
        }

        int lowerSize = hull.size() + 1;

        for (int i = sorted.size() - 2; i >= 0; i--) {
            Vec3 point = sorted.get(i);

            while (hull.size() >= lowerSize && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), point) <= 0.0D) {
                hull.remove(hull.size() - 1);
            }

            hull.add(point);
        }

        hull.remove(hull.size() - 1);

        return hull.size() >= 3 ? hull : sorted;
    }
    /** 三点叉积（只看水平面），用来做凸包 */
    private static double cross(Vec3 origin, Vec3 a, Vec3 b) {
        return (a.x - origin.x) * (b.z - origin.z) - (a.z - origin.z) * (b.x - origin.x);
    }

    private static void renderJunctionBorder(
            VertexConsumer consumer,
            Matrix4f matrix,
            JunctionShape shape
    ) {
        renderBorderPolygon(consumer, matrix, junctionPolygon(shape));
    }

    /** 拐角补缝：连接两条路在节点处“外侧”边线端点的一条细线（角缝的斜接） */
    private static List<JunctionBorder> bendBorders(List<LineSegment> lines) {
        if (lines != cachedBendLines) {
            cachedBendLines = lines;
            List<JunctionBorder> borders = new ArrayList<>();

            for (RoadJunctions.Junction bend : RoadJunctions.bends(lines)) {
                if (bend.arms().size() != 2) {
                    continue;
                }

                RoadJunctions.Arm first = bend.arms().get(0);
                RoadJunctions.Arm second = bend.arms().get(1);

                Vec3 from = outerCorner(bend.position(), first, second);
                Vec3 to = outerCorner(bend.position(), second, first);

                if (from.distanceTo(to) < 0.05D || from.distanceTo(to) > 12.0D) {
                    continue;
                }

                Vec3 side = perpendicular(horizontalUnit(to.subtract(from)))
                        .scale(JUNCTION_BORDER_WIDTH / 2.0D);

                List<Vec3> polygon = List.of(
                        from.add(side), to.add(side), to.subtract(side), from.subtract(side)
                );

                borders.add(new JunctionBorder(bend.position(), polygon));
            }

            cachedBendBorders = List.copyOf(borders);
        }

        return cachedBendBorders;
    }

    /** 一个来向在节点处的“外侧”边线端点：朝背离另一条路的那一侧偏半个路宽 */
    private static Vec3 outerCorner(Vec3 center, RoadJunctions.Arm arm, RoadJunctions.Arm other) {
        Vec3 side = perpendicular(arm.outward());
        double sign = side.dot(other.outward()) > 0.0D ? -1.0D : 1.0D;

        return center.add(side.scale(sign * arm.width() / 2.0D));
    }

    /** 画一圈连接各顶点的白色细边 */
    private static void renderBorderPolygon(
            VertexConsumer consumer,
            Matrix4f matrix,
            List<Vec3> polygon
    ) {
        if (polygon.size() < 3) {
            return;
        }

        for (int i = 0; i < polygon.size(); i++) {
            Vec3 from = polygon.get(i);
            Vec3 to = polygon.get((i + 1) % polygon.size());
            Vec3 direction = horizontalUnit(to.subtract(from));
            double length = Math.sqrt(
                    (to.x - from.x) * (to.x - from.x) + (to.z - from.z) * (to.z - from.z)
            );

            if (direction.lengthSqr() < 1.0E-7D || length < 0.05D) {
                continue;
            }

            Vec3 side = perpendicular(direction);
            double half = length / 2.0D;
            double inset = JUNCTION_BORDER_WIDTH / 2.0D;
            Vec3 middle = from.add(to).scale(0.5D);
            Vec3 along = direction.scale(half);

            addQuadBothWays(
                    consumer, matrix,
                    middle.subtract(along).subtract(side.scale(inset)),
                    middle.add(along).subtract(side.scale(inset)),
                    middle.add(along).add(side.scale(inset)),
                    middle.subtract(along).add(side.scale(inset)),
                    JUNCTION_BORDER_COLOR
            );
        }
    }

    private static Vec3 startDirection(LineSegment line) {
        Vec3 direction = horizontalUnit(
                line.pointAt(1.0D / CURVE_SEGMENTS).subtract(line.start())
        );

        return direction.lengthSqr() < 1.0E-7D
                ? horizontalUnit(line.end().subtract(line.start()))
                : direction;
    }

    /** 从路内指向终点的水平单位向量，同样和末端平口的方向对齐 */
    private static Vec3 endDirection(LineSegment line) {
        Vec3 direction = horizontalUnit(
                line.end().subtract(line.pointAt(1.0D - 1.0D / CURVE_SEGMENTS))
        );

        return direction.lengthSqr() < 1.0E-7D
                ? horizontalUnit(line.end().subtract(line.start()))
                : direction;
    }

    /** 水平方向归一化；竖直（没有水平分量）时返回零向量 */
    private static Vec3 horizontalUnit(Vec3 direction) {
        double horizontal = Math.sqrt(
                direction.x * direction.x + direction.z * direction.z
        );

        return horizontal < 1.0E-6D
                ? Vec3.ZERO
                : new Vec3(direction.x / horizontal, 0.0D, direction.z / horizontal);
    }

    /** 水平右手法向：(-z, 0, x) */
    private static Vec3 perpendicular(Vec3 direction) {
        return new Vec3(-direction.z, 0.0D, direction.x);
    }

    // -------------------- 线段主体 --------------------

    /** 道路标线统一用白色，跟路面颜色无关 */
    private static final int ROAD_INK = 0xFFFFFFFF;

    /** 道路边线的一半粗细（比车道中心虚线粗） */
    private static final double EDGE_LINE_HALF_WIDTH = 0.032D;

    /** 边线内侧小三角：沿路间隔、长度、底边半宽（格） */
    private static final double TRIANGLE_SPACING = 1.0D;
    private static final double TRIANGLE_LENGTH = 0.28D;
    private static final double TRIANGLE_HALF_BASE = 0.10D;

    /** 三角底边离边线中心往里收多少，避免和边线糊在一起 */
    private static final double TRIANGLE_BASE_INSET = 0.02D;

    /** 车道中心虚线：虚线长度、间隔、一半粗细（比边线细） */
    private static final double LANE_CENTER_DASH_LENGTH = 0.35D;
    private static final double LANE_CENTER_DASH_GAP = 0.45D;
    private static final double LANE_CENTER_HALF_WIDTH = 0.018D;

    /** 双向路中线的粗细（实线，用来和单向路区分） */
    private static final double TWO_WAY_CENTER_HALF_WIDTH = 0.03D;

    /** 实线按多长一段拆成小四边形，弯道才贴得住曲线 */
    private static final double SOLID_LINE_STEP = 0.75D;

    /**
     * 一条路只画标线，不填充道面：
     * - 两侧各一条实线边线；
     * - 边线内侧每约 1 格一个指向车道中心的小三角；
     * - 每条车道一条很细的中心虚线；
     * - 双向路正中再加一条细实线，单向路没有，一眼就能区分。
     *
     * 路口框内不画标线：标线到白框为止，路口中间留空，看起来才像个路口。
     */
    private static void renderSegment(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            int color
    ) {
        renderSegment(consumer, matrix, line, color, List.of());
    }

    private static void renderSegment(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            int color,
            List<JunctionShape> keepOut
    ) {
        double length = line.length();

        if (length < 0.5D) {
            return;
        }

        int ink = ROAD_INK;
        double halfWidth = line.width() / 2.0D;
        double edgeOffset = Math.max(0.0D, halfWidth - EDGE_LINE_HALF_WIDTH);
        double laneWidth = line.laneWidth();
        int perDirection = line.lanesPerDirection();

        // 两条边线
        renderOffsetLine(
                consumer, matrix, line,
                edgeOffset, EDGE_LINE_HALF_WIDTH, 0.0D, 0.0D, ink, keepOut
        );
        renderOffsetLine(
                consumer, matrix, line,
                -edgeOffset, EDGE_LINE_HALF_WIDTH, 0.0D, 0.0D, ink, keepOut
        );

        // 边线内侧的小三角：右边线朝 -法线（向路中心），左边线反过来
        renderEdgeTriangles(consumer, matrix, line, edgeOffset, -1.0D, ink, keepOut);
        renderEdgeTriangles(consumer, matrix, line, -edgeOffset, 1.0D, ink, keepOut);

        // 车道中心虚线
        if (line.isOneWay()) {
            for (int i = 0; i < perDirection; i++) {
                renderOffsetLine(
                        consumer, matrix, line,
                        (i + 0.5D) * laneWidth - halfWidth,
                        LANE_CENTER_HALF_WIDTH,
                        LANE_CENTER_DASH_LENGTH,
                        LANE_CENTER_DASH_GAP,
                        ink, keepOut
                );
            }
        } else {
            for (int i = 0; i < perDirection; i++) {
                double offset = (i + 0.5D) * laneWidth;

                for (int sign = 1; sign >= -1; sign -= 2) {
                    renderOffsetLine(
                            consumer, matrix, line,
                            offset * sign,
                            LANE_CENTER_HALF_WIDTH,
                            LANE_CENTER_DASH_LENGTH,
                            LANE_CENTER_DASH_GAP,
                            ink, keepOut
                    );
                }
            }

            // 双向路中线：细实线
            renderOffsetLine(
                    consumer, matrix, line,
                    0.0D, TWO_WAY_CENTER_HALF_WIDTH, 0.0D, 0.0D, ink, keepOut
            );
        }
    }

    /** 某个点是不是落在路口白框里面（框是沿来向摆正的正方形） */
    /**
     * 点是不是落在某个路口里。
     *
     * 判据和白色边框一致：对每条来向，点都在“停止线以内”
     * （点 - 中心 在来向上的投影 <= 停止线距离），所有来向都满足才算在路口内。
     * 所以标线会精确地停在每条路自己的停止线上，弯道也一样。
     */
    private static boolean insideJunction(List<JunctionShape> shapes, Vec3 point) {
        for (JunctionShape shape : shapes) {
            boolean inside = true;

            for (ArmMark arm : shape.arms()) {
                if (point.subtract(shape.center()).dot(arm.direction()) > arm.stopDistance()) {
                    inside = false;
                    break;
                }
            }

            if (inside) {
                return true;
            }
        }

        return false;
    }
    /**
     * 沿曲线画一条带横向偏移的线。
     *
     * @param dashLength 大于 0 时画虚线（长度 + 间隔），否则画实线
     */
    private static void renderOffsetLine(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            double lateralOffset,
            double halfWidth,
            double dashLength,
            double dashGap,
            int color
    ) {
        renderOffsetLine(
                consumer, matrix, line, lateralOffset, halfWidth,
                dashLength, dashGap, color, List.of()
        );
    }

    private static void renderOffsetLine(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            double lateralOffset,
            double halfWidth,
            double dashLength,
            double dashGap,
            int color,
            List<JunctionShape> keepOut
    ) {
        double length = line.length();

        if (length < 1.0E-4D) {
            return;
        }

        if (dashLength > 0.0D) {
            double span = dashLength + dashGap;

            for (double start = dashGap * 0.5D; start + dashLength <= length; start += span) {
                drawOffsetStrip(
                        consumer, matrix, line, lateralOffset, halfWidth,
                        start / length, (start + dashLength) / length, color, keepOut
                );
            }

            return;
        }

        int steps = Math.max(1, (int) Math.ceil(length / SOLID_LINE_STEP));

        for (int i = 0; i < steps; i++) {
            drawOffsetStrip(
                    consumer, matrix, line, lateralOffset, halfWidth,
                    (double) i / steps, (double) (i + 1) / steps, color, keepOut
            );
        }
    }

    /** 曲线参数 [t0, t1] 之间的一小段线：横向偏移 + 自己的一半粗细 */
    private static void drawOffsetStrip(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            double lateralOffset,
            double halfWidth,
            double t0,
            double t1,
            int color,
            List<JunctionShape> keepOut
    ) {
        Vec3 normal0 = arrowNormal(line, t0);
        Vec3 normal1 = arrowNormal(line, t1);

        if (normal0 == null || normal1 == null) {
            return;
        }

        Vec3 p0 = arrowPoint(line, t0).add(normal0.scale(lateralOffset));
        Vec3 p1 = arrowPoint(line, t1).add(normal1.scale(lateralOffset));

        if (!keepOut.isEmpty() && insideJunction(keepOut, p0.add(p1).scale(0.5D))) {
            return;
        }

        addQuadBothWays(
                consumer, matrix,
                p0.add(normal0.scale(halfWidth)),
                p0.subtract(normal0.scale(halfWidth)),
                p1.subtract(normal1.scale(halfWidth)),
                p1.add(normal1.scale(halfWidth)),
                color
        );
    }

    /**
     * 边线内侧的小三角，尖端指向车道中心。
     *
     * @param lateralOffset 边线的横向偏移
     * @param inwardSign    指向路中心的法线符号（右边线 -1，左边线 +1）
     */
    private static void renderEdgeTriangles(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            double lateralOffset,
            double inwardSign,
            int color
    ) {
        renderEdgeTriangles(consumer, matrix, line, lateralOffset, inwardSign, color, List.of());
    }

    private static void renderEdgeTriangles(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            double lateralOffset,
            double inwardSign,
            int color,
            List<JunctionShape> keepOut
    ) {
        double length = line.length();

        if (length < TRIANGLE_SPACING) {
            return;
        }

        int count = Math.max(1, (int) Math.floor(length / TRIANGLE_SPACING));
        double tangentHalf = 0.005D;

        for (int i = 0; i < count; i++) {
            double t = (i + 0.5D) * TRIANGLE_SPACING / length;
            Vec3 normal = arrowNormal(line, t);

            if (normal == null) {
                continue;
            }

            Vec3 tangent = horizontalUnit(
                    line.pointAt(Math.min(1.0D, t + tangentHalf))
                            .subtract(line.pointAt(Math.max(0.0D, t - tangentHalf)))
            );

            if (tangent.lengthSqr() < 1.0E-7D) {
                continue;
            }

            Vec3 center = arrowPoint(line, t)
                    .add(normal.scale(lateralOffset + inwardSign * TRIANGLE_BASE_INSET));

            if (!keepOut.isEmpty() && insideJunction(keepOut, center)) {
                continue;
            }

            Vec3 base0 = center.add(tangent.scale(TRIANGLE_HALF_BASE));
            Vec3 base1 = center.subtract(tangent.scale(TRIANGLE_HALF_BASE));
            Vec3 tip = arrowPoint(line, t)
                    .add(normal.scale(lateralOffset + inwardSign * TRIANGLE_LENGTH));

            addQuad(consumer, matrix, base0, base1, tip, tip, color);
        }
    }

    /**
     * 一整条路画成一条连续的带子（导航路线这类“实心条”用）。
     *
     * 不能 “一段一个四边形” 各自算法线：弯道上相邻两段的横截面方向不同，
     * 各画各的会在外弯侧留下一个个三角形缝隙。
     *
     * 这里每个采样点只算一次横截面（左右两个顶点），相邻采样点共用这两个顶点，
     * 所以接缝处严丝合缝、不会露出地面。拐角处用 miter（沿角平分线把顶点往外推
     * 半宽 / cos(夹角/2)），两段的外侧边缘正好在同一点相交。
     */
    private static void renderRibbon(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3[] points,
            float width,
            int color
    ) {
        int count = points.length;

        if (count < 2) {
            return;
        }

        double halfWidth = width / 2.0D;

        // 逐段按“这一段自己的方向”画四边形，不做跨段斜接。
        //
        // 斜接遇到接近 180° 的折返（导航线在路口可能先冲后回）会把顶点推到很远，
        // 画出来就是一个大三角；逐段画最坏也只是接缝有个小缺口，不会出现尖刺。
        for (int i = 0; i + 1 < count; i++) {
            Vec3 a = points[i];
            Vec3 b = points[i + 1];
            Vec3 tangent = b.subtract(a);

            double horizontal = Math.sqrt(tangent.x * tangent.x + tangent.z * tangent.z);

            if (horizontal < 1.0E-6D) {
                continue;
            }

            Vec3 across = new Vec3(-tangent.z / horizontal, 0.0D, tangent.x / horizontal)
                    .scale(halfWidth);
            Vec3 middleA = a.add(0.0D, SURFACE_OFFSET, 0.0D);
            Vec3 middleB = b.add(0.0D, SURFACE_OFFSET, 0.0D);

            addQuad(
                    consumer,
                    matrix,
                    middleA.add(across),
                    middleA.subtract(across),
                    middleB.subtract(across),
                    middleB.add(across),
                    color
            );
        }
    }

    // -------------------- 标线工具 --------------------

    /** 曲线上的点，再抬高到路面上方 */
    private static Vec3 arrowPoint(LineSegment line, double t) {
        return line.pointAt(t).add(0.0D, SURFACE_OFFSET + MARKING_LIFT, 0.0D);
    }

    /** 曲线的水平法线；竖直段没有水平宽度，返回 null */
    private static Vec3 arrowNormal(LineSegment line, double t) {
        double delta = 0.01D;
        Vec3 before = line.pointAt(Math.max(0.0D, t - delta));
        Vec3 after = line.pointAt(Math.min(1.0D, t + delta));
        Vec3 tangent = horizontalUnit(after.subtract(before));

        return tangent.lengthSqr() < 1.0E-7D ? null : perpendicular(tangent);
    }

    /**
     * 按路面颜色亮度选箭头颜色：深色路面白箭头，浅色路面黑箭头。
     *
     * 包内可见是为了让 {@code ArrowStyleTest} 能在不启动游戏的情况下
     * 直接验证 “深色 → 白 / 浅色 → 黑” 这条规则。
     */
    static int arrowColor(int roadColor) {
        double luminance = (
                0.299D * ((roadColor >>> 16) & 0xFF)
                        + 0.587D * ((roadColor >>> 8) & 0xFF)
                        + 0.114D * (roadColor & 0xFF)
        ) / 255.0D;

        return luminance < ARROW_DARK_LUMINANCE ? 0xFFFFFFFF : 0xFF000000;
    }

    // -------------------- 交通车辆 --------------------

    /**
     * 画服务端模拟出来的车辆。
     *
     * 服务端每 4 tick（200ms）才发一次位置，直接画会“一顿一顿”。这里给每辆车做
     * **两点插值**：收到新位置时记下“当前显示位置 → 新位置”，在下一个更新周期内
     * 匀速走过去，所以看上去是连续移动而不是跳一下停一下。
     */
    /** 车辆调试标签：车型 + 当前停车原因 */
    record VehicleDebugLabel(Vec3 position, String text) {
    }

    private static final List<VehicleDebugLabel> vehicleDebugLabels = new ArrayList<>();

    private static void renderVehicles(
            PoseStack poseStack,
            VertexConsumer consumer,
            Matrix4f matrix,
            List<TrafficVehicle> vehicles,
            Vec3 camera,
            MultiBufferSource.BufferSource buffers,
            float partialTick
    ) {
        long now = System.nanoTime();
        // GeckoLib 会自己 endBatch 传进去的 buffer source；这里用独立的缓冲区，
        // 避免把正在写的 DEBUG_QUADS 一起刷掉，之后 addVertex 就报 "Not building!"。
        MultiBufferSource.BufferSource vehicleBuffers =
                MultiBufferSource.immediate(new ByteBufferBuilder(8192));
        vehicleDebugLabels.clear();
        Map<UUID, VehicleInterp> previous = new HashMap<>(vehicleInterps);

        vehicleInterps.clear();

        for (TrafficVehicle vehicle : vehicles) {
            VehicleInterp interp = previous.get(vehicle.id());

            if (interp == null) {
                // 新出现的车直接落在目标点
                interp = new VehicleInterp(vehicle.position(), vehicle.position(), vehicle.heading(), vehicle.heading(), now);
            } else if (!interp.toPos.equals(vehicle.position())
                    || interp.toHeading != vehicle.heading()) {
                // 新的一帧到了：从“当前显示位置”重新起一段插值，避免回跳
                double progress = Math.min(1.0D, (now - interp.startNanos) / (double) VEHICLE_UPDATE_NANOS);
                Vec3 shown = interp.fromPos.add(
                        interp.toPos.subtract(interp.fromPos).scale(progress)
                );
                double shownHeading = interp.fromHeading
                        + wrapAngle(interp.toHeading - interp.fromHeading) * progress;

                interp.fromPos = shown;
                interp.fromHeading = shownHeading;
                interp.toPos = vehicle.position();
                interp.toHeading = vehicle.heading();
                interp.startNanos = now;
            }

            vehicleInterps.put(vehicle.id(), interp);

            double progress = Math.min(1.0D, (now - interp.startNanos) / (double) VEHICLE_UPDATE_NANOS);
            Vec3 shown = interp.fromPos.add(interp.toPos.subtract(interp.fromPos).scale(progress));
            double shownHeading = interp.fromHeading
                    + wrapAngle(interp.toHeading - interp.fromHeading) * progress;

            if (ClientDisplaySettings.showVehiclePaths()) {
                recordVehicleTrail(vehicle.id(), shown, now);
            }

            if (!isWithinRenderDistance(camera, shown, 2.0D)) {
                continue;
            }

            // 车体跟随光照（道路和标线不受光照影响，始终按原色画）
            Vec3 shadeForward = new Vec3(Math.sin(shownHeading), 0.0D, Math.cos(shownHeading));
            vertexShade = smoothShade(
                    vehicle.id(), shown, shadeForward, perpendicular(shadeForward)
            );
            // GeckoLib 车辆模型（几何体 + 贴图 + 按车漆染色）
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null) {
                int kind = TrafficVehicle.typeOf(vehicle.id());
                VehicleGeoRenderer.of(kind).renderVehicle(
                        poseStack,
                        vehicleBuffers,
                        new VehicleRenderState(
                                shown.add(0.0D, VEHICLE_LIFT + VEHICLE_MODEL_DROP, 0.0D),
                                (float) Math.toDegrees(shownHeading),
                                vehicleColor(vehicle.id()),
                                kind
                        ),
                        vehicleLight(minecraft.level, shown),
                        partialTick
                );
            }
            vertexShade = 1.0F;

            if (ClientDisplaySettings.showVehicleDebug()) {
                String reason = TrafficVehicle.reasonLabel(vehicle.reason());
                String links = vehicle.linkCount() >= -4 ? " L=" + vehicle.linkCount() : "";
                String text = String.format("v=%.1f %s%s", vehicle.speed(), reason, links);

                vehicleDebugLabels.add(new VehicleDebugLabel(
                        shown.add(0.0D, 2.0D, 0.0D),
                        text
                ));
            }

            if (ClientDisplaySettings.showVehiclePaths()) {
                // 前车探测线：沿“预计路径”采样，所以转弯时是弯的，不再是一根直线
                renderProbeLine(consumer, matrix, vehicle, shown, shownHeading);
            }

            if (ClientDisplaySettings.showVehiclePaths() && !vehicle.path().isEmpty()) {
                // 前方预计路径：从车身当前位置沿后续车道画一条绿线
                Vec3 previousPoint = shown;

                for (Vec3 point : vehicle.path()) {
                    addFlatSegment(
                            consumer,
                            matrix,
                            previousPoint.add(0.0D, TRAIL_OFFSET + 0.005D, 0.0D),
                            point.add(0.0D, TRAIL_OFFSET + 0.005D, 0.0D),
                            TRAIL_HALF_WIDTH * 0.85D,
                            TRAIL_PATH_COLOR
                    );

                    previousPoint = point;
                }
            }
        }

        if (ClientDisplaySettings.showVehiclePaths()) {
            renderVehicleTrails(consumer, matrix);

            vehicleTrails.keySet().removeIf(id -> !vehicleInterps.containsKey(id));
        } else if (!vehicleTrails.isEmpty()) {
            vehicleTrails.clear();
        }

        // GeckoLib 车队批次：只刷自己这条 buffer source
        vehicleBuffers.endBatch();
    }

    /** 前车探测线：从车头沿预计路径取前几格，路径没有时退回车头朝向的短线 */
    /**
     * 车模光照：天空光固定按最亮算（车在室外路面，别因为采样点落进方块内部整台车变黑），
     * 方块光仍按实际位置取，这样夜里/阴影里还有一点层次。
     */
    private static int vehicleLight(net.minecraft.world.level.Level level, Vec3 position) {
        BlockPos pos = BlockPos.containing(position);
        int block = level.getBrightness(LightLayer.BLOCK, pos);
        return LightTexture.pack(15, Math.max(block, 0));
    }

    private static void renderProbeLine(
            VertexConsumer consumer,
            Matrix4f matrix,
            TrafficVehicle vehicle,
            Vec3 position,
            double heading
    ) {
        Vec3 base = position.add(0.0D, TRAIL_OFFSET + 0.01D, 0.0D);
        Vec3 previous = base;
        double walked = 0.0D;

        // 服务端路径的第一个点是它自己算出来的位置，和客户端插值出来的车位置会差一截；
        // 直接用会把线画到车后面。这里从“离车最近的那个路径点”往后走。
        List<Vec3> path = vehicle.path();
        int startIndex = 0;
        double nearest = Double.MAX_VALUE;

        for (int i = 0; i < path.size(); i++) {
            double distance = path.get(i).distanceToSqr(position);

            if (distance < nearest) {
                nearest = distance;
                startIndex = i;
            }
        }

        for (int i = startIndex; i < path.size(); i++) {
            Vec3 point = path.get(i);
            Vec3 next = point.add(0.0D, TRAIL_OFFSET + 0.01D, 0.0D);

            addFlatSegment(consumer, matrix, previous, next, TRAIL_HALF_WIDTH, TRAIL_HEADING_COLOR);
            walked += previous.distanceTo(next);
            previous = next;

            if (walked >= PROBE_LENGTH) {
                return;
            }
        }

        if (walked < 1.0D) {
            Vec3 forward = new Vec3(Math.sin(heading), 0.0D, Math.cos(heading));

            addFlatSegment(
                    consumer,
                    matrix,
                    base.add(forward.scale(0.9D)),
                    base.add(forward.scale(2.6D)),
                    TRAIL_HALF_WIDTH,
                    TRAIL_HEADING_COLOR
            );
        }
    }
    /** 车实际在往哪走：这一帧相对上一帧的位移方向；位移太小时退回车头朝向 */
    private static Vec3 motionDirection(VehicleInterp interp, Vec3 shown, double heading) {
        Vec3 motion = interp.lastShown == null ? null : shown.subtract(interp.lastShown);
        interp.lastShown = shown;

        if (motion != null) {
            Vec3 flat = new Vec3(motion.x, 0.0D, motion.z);

            if (flat.lengthSqr() > 1.0E-8D) {
                return flat.normalize();
            }
        }

        return new Vec3(Math.sin(heading), 0.0D, Math.cos(heading));
    }
    /** 调试轨迹上的一个点：位置 + 记录时间（只保留最近 3 秒） */
    private record TrailPoint(Vec3 position, long nanos) {
    }

    /** 调试轨迹：每辆车最近走过的一串位置，用来判断漂移 / 抽搐发生在哪一段 */
    private static void recordVehicleTrail(UUID id, Vec3 position, long now) {
        Deque<TrailPoint> trail = vehicleTrails.computeIfAbsent(id, key -> new ArrayDeque<>());
        TrailPoint last = trail.peekLast();

        double step = ClientDisplaySettings.pathStep();

        if (last != null && last.position().distanceToSqr(position) < step * step) {
            return;
        }

        trail.addLast(new TrailPoint(position, now));

        // 只保留最近 pathSeconds 秒（G 面板里可调）
        long cutoff = now - (long) (ClientDisplaySettings.pathSeconds() * 1.0E9D);

        while (!trail.isEmpty() && trail.peekFirst().nanos() < cutoff) {
            trail.removeFirst();
        }
    }

    private static void renderVehicleTrails(VertexConsumer consumer, Matrix4f matrix) {
        for (Deque<TrailPoint> trail : vehicleTrails.values()) {
            if (trail.size() < 2) {
                continue;
            }

            Vec3 previous = null;

            for (TrailPoint sample : trail) {
                Vec3 point = sample.position();

                if (previous != null) {
                    addFlatSegment(
                            consumer,
                            matrix,
                            previous.add(0.0D, TRAIL_OFFSET, 0.0D),
                            point.add(0.0D, TRAIL_OFFSET, 0.0D),
                            TRAIL_HALF_WIDTH,
                            TRAIL_COLOR
                    );
                }

                previous = point;
            }

            // 末端画个小十字，看得出车现在在哪
            if (previous != null) {
                Vec3 end = previous.add(0.0D, TRAIL_OFFSET, 0.0D);
                Vec3 acrossX = new Vec3(TRAIL_HALF_WIDTH * 2.4D, 0.0D, 0.0D);
                Vec3 acrossZ = new Vec3(0.0D, 0.0D, TRAIL_HALF_WIDTH * 2.4D);

                addFlatSegment(consumer, matrix, end.subtract(acrossX), end.add(acrossX), TRAIL_HALF_WIDTH, TRAIL_END_COLOR);
                addFlatSegment(consumer, matrix, end.subtract(acrossZ), end.add(acrossZ), TRAIL_HALF_WIDTH, TRAIL_END_COLOR);
            }
        }
    }

    /** 一辆车的插值状态：从 from 匀速走到 to，时长一个更新周期 */
    private static final class VehicleInterp {

        private Vec3 fromPos;
        private Vec3 lastShown;
        private Vec3 toPos;
        private double fromHeading;
        private double toHeading;
        private long startNanos;

        private VehicleInterp(
                Vec3 fromPos,
                Vec3 toPos,
                double fromHeading,
                double toHeading,
                long startNanos
        ) {
            this.fromPos = fromPos;
            this.toPos = toPos;
            this.fromHeading = fromHeading;
            this.toHeading = toHeading;
            this.startNanos = startNanos;
        }
    }

    /** 把角度差折算到 [-π, π]，让转向走最短的一边 */
    private static double wrapAngle(double angle) {
        double twoPi = Math.PI * 2.0D;
        double wrapped = angle % twoPi;

        if (wrapped >= Math.PI) {
            wrapped -= twoPi;
        } else if (wrapped < -Math.PI) {
            wrapped += twoPi;
        }

        return wrapped;
    }

    private static void renderVehicle(
            VertexConsumer consumer,
            Matrix4f matrix,
            TrafficVehicle vehicle,
            Vec3 position,
            double heading
    ) {
        Vec3 forward = new Vec3(
                Math.sin(heading),
                0.0D,
                Math.cos(heading)
        );

        if (forward.lengthSqr() < 1.0E-6D) {
            forward = new Vec3(0.0D, 0.0D, 1.0D);
        }

        Vec3 side = new Vec3(-forward.z, 0.0D, forward.x);
        Vec3 up = new Vec3(0.0D, 1.0D, 0.0D);
        Vec3 base = position.add(0.0D, VEHICLE_LIFT, 0.0D);

        int body = vehicleColor(vehicle.id());
        int roof = brighten(body);
        int type = TrafficVehicle.typeOf(vehicle.id());

        // 车型尺寸：轿车 / 面包车 / 货车
        // vehicle size: sedan / van / truck
        double halfLength = switch (type) {
            case TrafficVehicle.TYPE_TRUCK -> 1.45D;
            case TrafficVehicle.TYPE_VAN -> 1.12D;
            default -> 0.90D;
        };
        double halfWidth = switch (type) {
            case TrafficVehicle.TYPE_TRUCK -> 0.56D;
            case TrafficVehicle.TYPE_VAN -> 0.50D;
            default -> 0.44D;
        };
        double floor = switch (type) {
            case TrafficVehicle.TYPE_TRUCK -> 0.20D;
            case TrafficVehicle.TYPE_VAN -> 0.16D;
            default -> 0.14D;
        };
        double bodyHalfHeight = switch (type) {
            case TrafficVehicle.TYPE_TRUCK -> 0.16D;
            case TrafficVehicle.TYPE_VAN -> 0.15D;
            default -> 0.12D;
        };

        double bodyCenterY = floor + bodyHalfHeight;
        double bodyTop = floor + 2.0D * bodyHalfHeight;

        // under body plate
        addOrientedBox(
                consumer, matrix,
                base.add(0.0D, floor - 0.02D, 0.0D),
                forward, side, up,
                halfLength * 0.96D, halfWidth * 0.92D, 0.03D,
                UNDERBODY_COLOR
        );

        // main body
        addOrientedBox(
                consumer, matrix,
                base.add(0.0D, bodyCenterY, 0.0D),
                forward, side, up,
                halfLength, halfWidth, bodyHalfHeight,
                body
        );

        // front / rear bumpers
        for (int endSign = -1; endSign <= 1; endSign += 2) {
            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, floor + 0.06D, 0.0D)
                            .add(forward.scale((halfLength + 0.02D) * endSign)),
                    forward, side, up,
                    0.06D, halfWidth * 0.94D, 0.07D,
                    BUMPER_COLOR
            );
        }

        // hood plate
        addOrientedBox(
                consumer, matrix,
                base.add(0.0D, bodyTop + 0.02D, 0.0D)
                        .add(forward.scale(halfLength - 0.26D)),
                forward, side, up,
                0.26D, halfWidth - 0.04D, 0.02D,
                body
        );
        if (type == TrafficVehicle.TYPE_TRUCK) {
            // truck: cab + cargo box + roof + bottom edge
            double cabHalfLength = 0.44D;

            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, bodyTop + 0.28D, 0.0D)
                            .add(forward.scale(halfLength - cabHalfLength)),
                    forward, side, up,
                    cabHalfLength, halfWidth - 0.03D, 0.28D,
                    roof
            );

            addSlantedBox(
                    consumer, matrix,
                    base.add(0.0D, bodyTop + 0.32D, 0.0D)
                            .add(forward.scale(halfLength - 0.04D)),
                    forward, side, up,
                    0.06D, halfWidth - 0.08D, 0.22D,
                    26.0D, GLASS_COLOR
            );

            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, bodyTop + 0.46D, 0.0D)
                            .subtract(forward.scale(halfLength * 0.34D)),
                    forward, side, up,
                    halfLength * 0.64D, halfWidth + 0.02D, 0.46D,
                    body
            );

            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, bodyTop + 0.94D, 0.0D)
                            .subtract(forward.scale(halfLength * 0.34D)),
                    forward, side, up,
                    halfLength * 0.66D, halfWidth + 0.04D, 0.03D,
                    roof
            );

            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, bodyTop + 0.04D, 0.0D)
                            .subtract(forward.scale(halfLength * 0.34D)),
                    forward, side, up,
                    halfLength * 0.64D, halfWidth + 0.03D, 0.03D,
                    BUMPER_COLOR
            );
        } else {
            // car / van: glass cabin + slanted windshields + roof
            double cabinHalfLength = type == TrafficVehicle.TYPE_VAN ? 0.68D : 0.48D;
            double cabinHalfHeight = type == TrafficVehicle.TYPE_VAN ? 0.20D : 0.15D;
            double cabinY = bodyTop + cabinHalfHeight;

            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, cabinY, 0.0D).subtract(forward.scale(0.04D)),
                    forward, side, up,
                    cabinHalfLength, halfWidth - 0.05D, cabinHalfHeight,
                    GLASS_COLOR
            );

            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, bodyTop + 2.0D * cabinHalfHeight + 0.02D, 0.0D)
                            .subtract(forward.scale(0.08D)),
                    forward, side, up,
                    cabinHalfLength * 0.86D, halfWidth - 0.09D, 0.035D,
                    roof
            );

            addSlantedBox(
                    consumer, matrix,
                    base.add(0.0D, cabinY + 0.01D, 0.0D)
                            .add(forward.scale(cabinHalfLength + 0.02D)),
                    forward, side, up,
                    0.05D, halfWidth - 0.09D, cabinHalfHeight + 0.02D,
                    32.0D, GLASS_COLOR
            );

            addSlantedBox(
                    consumer, matrix,
                    base.add(0.0D, cabinY + 0.01D, 0.0D)
                            .subtract(forward.scale(cabinHalfLength + 0.02D)),
                    forward, side, up,
                    0.05D, halfWidth - 0.09D, cabinHalfHeight,
                    -28.0D, GLASS_COLOR
            );

            if (type != TrafficVehicle.TYPE_VAN) {
                addOrientedBox(
                        consumer, matrix,
                        base.add(0.0D, bodyTop + 0.03D, 0.0D)
                                .subtract(forward.scale(halfLength - 0.20D)),
                        forward, side, up,
                        0.20D, halfWidth - 0.03D, 0.04D,
                        body
                );
            }
        }
        // wheels + hubs
        for (int front = -1; front <= 1; front += 2) {
            for (int left = -1; left <= 1; left += 2) {
                Vec3 wheel = base.add(0.0D, 0.17D, 0.0D)
                        .add(forward.scale(halfLength * 0.60D * front))
                        .add(side.scale((halfWidth - 0.01D) * left));

                addOrientedBox(
                        consumer, matrix,
                        wheel,
                        forward, side, up,
                        0.15D, 0.075D, 0.14D,
                        WHEEL_COLOR
                );

                addSmallFace(
                        consumer, matrix,
                        wheel.add(side.scale(0.078D * left)),
                        forward.scale(0.07D), up.scale(0.07D),
                        HUB_COLOR
                );
            }
        }

        // side mirrors
        for (int sideSign = -1; sideSign <= 1; sideSign += 2) {
            addOrientedBox(
                    consumer, matrix,
                    base.add(0.0D, bodyTop + 0.10D, 0.0D)
                            .add(forward.scale(halfLength * 0.40D))
                            .add(side.scale((halfWidth + 0.05D) * sideSign)),
                    forward, side, up,
                    0.05D, 0.06D, 0.04D,
                    MIRROR_COLOR
            );
        }

        // lights: headlights always on, tail lights red when braking
        Vec3 lightHalfSide = side.scale(0.07D);
        Vec3 lightHalfUp = new Vec3(0.0D, 0.05D, 0.0D);

        Vec3 frontFace = base.add(forward.scale(halfLength + 0.03D))
                .add(0.0D, bodyCenterY, 0.0D);
        Vec3 rearFace = base.subtract(forward.scale(halfLength + 0.03D))
                .add(0.0D, bodyCenterY, 0.0D);
        int rearColor = vehicle.speed() < 0.8D ? BRAKE_LIGHT_COLOR : 0xFF7A1E1E;

        for (int sideSign = -1; sideSign <= 1; sideSign += 2) {
            Vec3 offset = side.scale(halfWidth * 0.60D * sideSign);

            addSmallFace(
                    consumer, matrix,
                    frontFace.add(offset), lightHalfSide, lightHalfUp,
                    HEADLIGHT_COLOR
            );

            addSmallFace(
                    consumer, matrix,
                    rearFace.add(offset), lightHalfSide, lightHalfUp,
                    rearColor
            );
        }
    }

    /**
     * Tilted box around the side axis, used for front and rear windshields.
     * Positive tilt leans the top toward the rear of the vehicle.
     */
    private static void addSlantedBox(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            Vec3 forward,
            Vec3 side,
            Vec3 up,
            double halfLength,
            double halfWidth,
            double halfHeight,
            double tiltDegrees,
            int color
    ) {
        double radians = Math.toRadians(tiltDegrees);
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        Vec3 tiltedForward = forward.scale(cos).add(up.scale(sin));
        Vec3 tiltedUp = up.scale(cos).subtract(forward.scale(sin));

        addOrientedBox(
                consumer, matrix,
                center,
                tiltedForward, side, tiltedUp,
                halfLength, halfWidth, halfHeight,
                color
        );
    }
    /** 有朝向的长方体：车身、驾驶舱、轮子都用它拼 */
    private static void addOrientedBox(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            Vec3 forward,
            Vec3 side,
            Vec3 up,
            double halfLength,
            double halfWidth,
            double halfHeight,
            int color
    ) {
        Vec3 l = forward.scale(halfLength);
        Vec3 w = side.scale(halfWidth);
        Vec3 h = up.scale(halfHeight);

        Vec3 p000 = center.subtract(l).subtract(w).subtract(h);
        Vec3 p100 = center.add(l).subtract(w).subtract(h);
        Vec3 p110 = center.add(l).add(w).subtract(h);
        Vec3 p010 = center.subtract(l).add(w).subtract(h);
        Vec3 p001 = center.subtract(l).subtract(w).add(h);
        Vec3 p101 = center.add(l).subtract(w).add(h);
        Vec3 p111 = center.add(l).add(w).add(h);
        Vec3 p011 = center.subtract(l).add(w).add(h);

        // 前 / 后
        addQuadBothWays(consumer, matrix, p000, p010, p011, p001, color);
        addQuadBothWays(consumer, matrix, p100, p110, p111, p101, color);
        // 左 / 右
        addQuadBothWays(consumer, matrix, p000, p100, p101, p001, color);
        addQuadBothWays(consumer, matrix, p010, p110, p111, p011, color);
        // 下 / 上
        addQuadBothWays(consumer, matrix, p000, p100, p110, p010, color);
        addQuadBothWays(consumer, matrix, p001, p101, p111, p011, color);
    }

    /** 车灯：一个很小的矩形面 */
    private static void addSmallFace(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            Vec3 halfA,
            Vec3 halfB,
            int color
    ) {
        addQuadBothWays(
                consumer, matrix,
                center.subtract(halfA).subtract(halfB),
                center.add(halfA).subtract(halfB),
                center.add(halfA).add(halfB),
                center.subtract(halfA).add(halfB),
                color
        );
    }

    /** 按车辆 UUID 选一个固定颜色 */
    private static int vehicleColor(UUID id) {
        return VEHICLE_COLORS[Math.floorMod(id.hashCode(), VEHICLE_COLORS.length)];
    }

    /** 颜色提亮一点，用来画车顶，让车身有上下层次 */
    private static int brighten(int color) {
        int alpha = color & 0xFF000000;
        int red = Math.min(255, (int) (((color >>> 16) & 0xFF) * 1.3D));
        int green = Math.min(255, (int) (((color >>> 8) & 0xFF) * 1.3D));
        int blue = Math.min(255, (int) ((color & 0xFF) * 1.3D));

        return alpha | (red << 16) | (green << 8) | blue;
    }

    /** 正反两面都提交一次，DEBUG_QUADS 剔不剔背面都能看见 */
    private static void addQuadBothWays(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 a,
            Vec3 b,
            Vec3 c,
            Vec3 d,
            int color
    ) {
        addQuad(consumer, matrix, a, b, c, d, color);
        addQuad(consumer, matrix, d, c, b, a, color);
    }

    /** 一个轴对齐的小方块（六个面都画），用来画信号灯 */
    private static void addCube(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            double half,
            int color
    ) {
        addOrientedBox(
                consumer, matrix,
                center,
                new Vec3(1.0D, 0.0D, 0.0D),
                new Vec3(0.0D, 0.0D, 1.0D),
                new Vec3(0.0D, 1.0D, 0.0D),
                half, half, half,
                color
        );
    }

    // -------------------- 路口信号灯 --------------------

    /** 灯头尺寸、离路口中心多远（灯杆高度 / 位置来自 SignalConfig） */
    private static final double SIGNAL_HEAD_OFFSET = 0.25D;
    private static final double SIGNAL_HEAD_HALF_WIDTH = 0.20D;
    private static final double SIGNAL_HEAD_HALF_HEIGHT = 0.42D;
    private static final double SIGNAL_HEAD_HALF_DEPTH = 0.12D;
    private static final double SIGNAL_LAMP_HALF = 0.085D;
    private static final double SIGNAL_LAMP_SPACING = 0.26D;
    private static final double SIGNAL_LAMP_SIDE_OFFSET = 1.6D;

    private static final int SIGNAL_POLE_COLOR = 0xFF2E2E2E;
    private static final int SIGNAL_HEAD_COLOR = 0xFF1A1A1A;

    private static final int SIGNAL_RED_COLOR = 0xFFFF3B30;
    private static final int SIGNAL_YELLOW_COLOR = 0xFFFFCC00;
    private static final int SIGNAL_GREEN_COLOR = 0xFF34C759;

    /** 没亮的时候灯是暗的 */
    private static final int SIGNAL_RED_OFF_COLOR = 0xFF4A1410;
    private static final int SIGNAL_YELLOW_OFF_COLOR = 0xFF4A3C10;
    private static final int SIGNAL_GREEN_OFF_COLOR = 0xFF12401C;

    /** 一条来向在停止线处的定位：direction 指向路口外。 */
    record ArmMark(
            int index,
            Vec3 direction,
            Vec3 stopPoint,
            Vec3 stopTangent,
            double halfWidth,
            int lanes,
            boolean oneWay,
            boolean inlet,
            boolean outlet,
            double stopDistance,
            List<LineSegment> sources
    ) {
        /** 车道中心相对路中心的横向偏移：单行道横跨整幅，双行道只在半幅里排 */
        double laneOffset(int lane) {
            double width = oneWay ? halfWidth * 2.0D : halfWidth;
            double laneWidth = width / Math.max(1, lanes);

            return oneWay
                    ? -halfWidth + (lane + 0.5D) * laneWidth
                    : (lane + 0.5D) * laneWidth;
        }

        /** 进 / 出两个方向的横向基准：沿该方向行车时的右侧 */
        Vec3 side(boolean entering) {
            Vec3 right = perpendicular(direction);

            if (oneWay) {
                return right;
            }

            return entering ? right.scale(-1.0D) : right;
        }

        /** 某条车道在停止线处的中心点；entering=true 是驶入路口的车道，false 是驶出路口的车道 */
        Vec3 lanePoint(int lane, boolean entering) {
            return stopPoint.add(side(entering).scale(laneOffset(lane)));
        }
    }
    /** 一个路口需要的全部几何 + 数据 */
    record JunctionShape(Vec3 center, List<ArmMark> arms, Junction data) {
    }

    /** 最近一帧算好的路口几何：世界内交互（划连接、调停止线）直接拿来用 */
    public static List<JunctionShape> junctionShapes() {
        return cachedJunctionShapes;
    }

    /**
     * 这个节点是不是真正的路口（至少三条来路交汇）。
     *
     * <p>两个来向的“路口”其实是拐角 / 接缝，没有灯头可立，配置器不该允许在上面加红绿灯。
     */
    public static boolean isRealJunction(Vec3 node) {
        for (JunctionShape shape : cachedJunctionShapes) {
            int inlets = 0;

            for (ArmMark arm : shape.arms()) {
                if (arm.inlet()) {
                    inlets++;
                }
            }

            if (inlets >= 3 && shape.center().distanceTo(node) < 1.5D) {
                return true;
            }
        }

        return false;
    }

    /** 一个车道口：来向 + 车道 + 进 / 出 */
    public record LaneMouth(JunctionShape shape, ArmMark arm, int lane, boolean entering) {
        public Vec3 point() {
            return arm.lanePoint(lane, entering);
        }
    }

    /** 射线附近最近的车道口；entering 为 null 表示进出口都要，true 只要进口，false 只要出口 */
    public static LaneMouth nearestLaneMouth(
            Vec3 eye,
            Vec3 look,
            double maxDistance,
            double rayRadius,
            Boolean entering
    ) {
        LaneMouth best = null;
        double bestScore = Double.MAX_VALUE;

        for (JunctionShape shape : cachedJunctionShapes) {
            for (ArmMark arm : shape.arms()) {
                for (int lane = 0; lane < arm.lanes(); lane++) {
                    for (int role = 0; role < 2; role++) {
                        boolean asInlet = role == 0;

                        if (entering != null && entering != asInlet) {
                            continue;
                        }

                        if (asInlet ? !arm.inlet() : !arm.outlet()) {
                            continue;
                        }

                        Vec3 point = arm.lanePoint(lane, asInlet);
                        Vec3 offset = point.subtract(eye);
                        double along = offset.dot(look);

                        if (along <= 0.0D || along > maxDistance) {
                            continue;
                        }

                        double lateral = offset.subtract(look.scale(along)).length();

                        if (lateral > rayRadius) {
                            continue;
                        }

                        double score = lateral * 4.0D + along * 0.05D;

                        if (score < bestScore) {
                            bestScore = score;
                            best = new LaneMouth(shape, arm, lane, asInlet);
                        }
                    }
                }
            }
        }

        return best;
    }
    record StopMark(Vec3 point, Vec3 tangent) {
    }

    private static List<JunctionShape> cachedJunctionShapes = List.of();
    private static long cachedJunctionShapeRoads = -1L;
    private static long cachedJunctionShapeData = -1L;

    /**
     * 把道路网络整理成“路口 + 每个来向的停止线位置”。
     *
     * 路口数据（停止线距离、人行道、箭头、红绿灯）只挂在路口上，跟随
     * {@link ClientJunctionCache} 的版本号刷新；新增 / 删除道路时道路签名会变，
     * 走向标和边框不会再留在旧位置。
     */
    private static List<JunctionShape> junctionShapes(
            List<LineSegment> lines,
            net.minecraft.resources.ResourceLocation dimension
    ) {
        long roads = roadSignature(lines);
        long data = ClientJunctionCache.version();

        if (roads == cachedJunctionShapeRoads && data == cachedJunctionShapeData) {
            return cachedJunctionShapes;
        }

        cachedJunctionShapeRoads = roads;
        cachedJunctionShapeData = data;

        List<JunctionShape> shapes = new ArrayList<>();

        for (com.gy.cines.data.RoadJunctions.Junction node : com.gy.cines.data.RoadJunctions.find(lines)) {
            Junction junction = ClientJunctionCache.get(dimension, node.position());

            if (junction == null) {
                junction = Junction.create(node.position());
            }

            List<ArmMark> arms = new ArrayList<>();

            for (int index = 0; index < node.arms().size(); index++) {
                com.gy.cines.data.RoadJunctions.Arm arm = node.arms().get(index);
                Vec3 direction = arm.outward();
                StopMark stop = stopMark(
                        node.position(), direction, arm.sources(), lines, arm.stopDistance()
                );

                boolean[] roles = laneRoles(node.position(), arm.sources(), arm.oneWay());
                boolean inlet = roles[0];
                boolean outlet = roles[1];
                arms.add(new ArmMark(
                        index,
                        direction,
                        stop.point(),
                        stop.tangent(),
                        arm.width() / 2.0D,
                        Math.max(1, arm.lanesPerDirection()),
                        arm.oneWay(),
                        inlet,
                        outlet,
                        arm.stopDistance(),
                        arm.sources()
                ));
            }

            shapes.add(new JunctionShape(
                    node.position().add(0.0D, SURFACE_OFFSET + 0.006D, 0.0D),
                    List.copyOf(arms),
                    junction
            ));
        }

        cachedJunctionShapes = List.copyOf(shapes);

        return cachedJunctionShapes;
    }

    /**
     * 一条来向在路口处会不会“驶入 / 驶出”。
     *
     * <p>双向路两半幅都有，所以同时是进口和出口；单行道看这条路的走向和路口端点的关系：
     * 终点在路口 = 车流开进路口（进口），起点在路口 = 车流开离路口（出口），
     * 端点都不在（路口在路中间）则两个方向都用这几条车道。</p>
     *
     * @return {@code {inlet, outlet}}
     */
    static boolean[] laneRoles(
            Vec3 node,
            List<LineSegment> sources,
            boolean oneWay
    ) {
        if (!oneWay) {
            return new boolean[]{true, true};
        }

        boolean inlet = false;
        boolean outlet = false;

        for (LineSegment source : sources) {
            double toStart = source.start().distanceToSqr(node);
            double toEnd = source.end().distanceToSqr(node);

            if (toEnd <= 0.25D) {
                inlet = true;
            }

            if (toStart <= 0.25D) {
                outlet = true;
            }

            // 路口落在这条路的中间（而不是某一端）时，两个方向都用这几条车道。
            // 批量铺出来的平行车道只有中心那条端点正好在节点上，其余靠“端点不在两端”判断，
            // 所以这里必须真的检查节点是否在线的中段。
            if (!inlet || !outlet) {
                double[] closest = closestFraction(source, node);

                if (closest[1] <= 0.25D && closest[0] > 0.05D && closest[0] < 0.95D) {
                    inlet = true;
                    outlet = true;
                }
            }
        }

        if (!inlet && !outlet) {
            inlet = true;
            outlet = true;
        }

        return new boolean[]{inlet, outlet};
    }

    /**
     * 节点在这条路上的最近点：返回 {@code {t, 距离平方}}，t 是 0..1 的曲线参数。
     */
    private static double[] closestFraction(LineSegment line, Vec3 node) {
        double bestT = 0.0D;
        double bestDistance = Double.MAX_VALUE;
        int samples = 32;

        for (int s = 0; s <= samples; s++) {
            double t = (double) s / samples;
            double distance = line.pointAt(t).distanceToSqr(node);

            if (distance < bestDistance) {
                bestDistance = distance;
                bestT = t;
            }
        }

        return new double[]{bestT, bestDistance};
    }
    /**
     * 道路签名：数量、id、宽度、车道数、起点 / 终点 / 曲线。
     *
     * 端点也算进去，才修得掉“占着已有路口再建一条新路，走向标不刷新”的问题：
     * 新路的端点一变，路口的多边形和走向标就会重算。
     */
    private static long roadSignature(List<LineSegment> lines) {
        long signature = lines.size() * 1_000_003L;

        for (LineSegment line : lines) {
            signature = signature * 31L + line.id().hashCode();
            signature = signature * 31L + Double.hashCode(line.width());
            signature = signature * 31L + line.lanesPerDirection();
            signature = signature * 31L + Double.hashCode(line.start().x);
            signature = signature * 31L + Double.hashCode(line.start().z);
            signature = signature * 31L + Double.hashCode(line.end().x);
            signature = signature * 31L + Double.hashCode(line.end().z);
            signature = signature * 31L + (line.curve() == null ? 0 : line.curve().hashCode());
            signature = signature * 31L + Double.hashCode(line.stopDistance());
            signature = signature * 31L + Double.hashCode(line.laneWidth());
            signature = signature * 31L + line.direction().ordinal();
            signature = signature * 31L + (line.laneChange() ? 1 : 0);
        }

        return signature;
    }

    /**
     * 停止线要贴着弯道：从路口中心沿这条路往回走指定距离，取那里的点和切向。
     *
     * 找不到合适的路时退化成“沿来向往回退”，保证停止线总能画出来。
     */
    static StopMark stopMark(
            Vec3 node,
            Vec3 outward,
            List<LineSegment> primary,
            List<LineSegment> fallback,
            double distance
    ) {
        StopMark mark = searchStopMark(node, outward, primary, distance);

        if (mark == null && fallback != primary) {
            mark = searchStopMark(node, outward, fallback, distance);
        }

        if (mark != null && mark.point().distanceToSqr(node) > 0.01D) {
            return mark;
        }

        // 连一条贴合的路都找不到时，只能沿来向直接退：退到路口外侧（+），不是内侧
        return new StopMark(
                node.add(outward.scale(distance)).add(0.0D, SURFACE_OFFSET + 0.006D, 0.0D),
                perpendicular(outward)
        );
    }

    /**
     * 在给定的道路里找“离节点最近、方向贴合来向”的那一条，然后沿它退 distance。
     *
     * <p>退的方向先看节点落在路的哪一端（起点端只能朝路内 +，终点端只能朝路内 −），
     * 只有节点落在路中间时才用切向与来向的点乘判断；这样 pass-through 的来向不会被退到对面。</p>
     */
    private static StopMark searchStopMark(
            Vec3 node,
            Vec3 outward,
            List<LineSegment> candidates,
            double distance
    ) {
        LineSegment bestLine = null;
        double bestT = 0.0D;
        int bestSign = 1;
        double bestCost = Double.MAX_VALUE;

        for (LineSegment line : candidates) {
            double length = line.length();

            if (length < 0.2D) {
                continue;
            }

            int samples = Math.max(8, (int) Math.ceil(length / 0.25D));

            for (int s = 0; s <= samples; s++) {
                double t = (double) s / samples;
                double cost = line.pointAt(t).distanceToSqr(node);

                // 只认 0.5 格以内的采样点，且这条路在这一点上确实朝着来向
                if (cost > 0.25D || cost >= bestCost) {
                    continue;
                }

                Vec3 tangent = tangentAt(line, t);
                double dot = tangent.dot(outward);

                if (Math.abs(dot) < 0.5D) {
                    continue;
                }

                // 节点落在路的端点上时只能朝路内退；落在路中间时朝来向退。
                // 不能看“离节点更远”：两头都会更远，pass-through 的来向会被退到对面去。
                int sign;

                if (t <= 1.0E-6D) {
                    sign = 1;
                } else if (t >= 1.0D - 1.0E-6D) {
                    sign = -1;
                } else {
                    sign = dot > 0.0D ? 1 : -1;
                }

                bestCost = cost;
                bestLine = line;
                bestT = t;
                bestSign = sign;
            }
        }

        if (bestLine == null) {
            return null;
        }

        // 采样点只在 0.25 格一个，最近点要再细分一下，否则停止线会整体偏移十几厘米
        double step = 1.0D / Math.max(8, (int) Math.ceil(bestLine.length() / 0.25D));
        double refined = refineT(bestLine, node, bestT, step);
        Vec3 refinedTangent = tangentAt(bestLine, refined);
        int refinedSign;

        if (refined <= 1.0E-6D) {
            refinedSign = 1;
        } else if (refined >= 1.0D - 1.0E-6D) {
            refinedSign = -1;
        } else {
            refinedSign = refinedTangent.dot(outward) > 0.0D ? 1 : -1;
        }

        return walkBack(bestLine, refined, refinedSign, distance);
    }

    /** 在 t 附近做三分搜索，找离节点最近的精确参数 */
    private static double refineT(LineSegment line, Vec3 node, double t, double step) {
        double low = Math.max(0.0D, t - step);
        double high = Math.min(1.0D, t + step);

        for (int i = 0; i < 24; i++) {
            double a = low + (high - low) / 3.0D;
            double b = high - (high - low) / 3.0D;

            if (line.pointAt(a).distanceToSqr(node) < line.pointAt(b).distanceToSqr(node)) {
                high = b;
            } else {
                low = a;
            }
        }

        return (low + high) * 0.5D;
    }

    private static StopMark walkBack(LineSegment line, double startT, int sign, double distance) {
        double length = line.length();
        double travelled = 0.0D;
        double t = startT;
        Vec3 previous = line.pointAt(t);
        Vec3 tangent = tangentAt(line, t);

        while (travelled < distance) {
            double next = t + sign * 0.25D / length;

            if (next < 0.0D || next > 1.0D) {
                break;
            }

            Vec3 point = line.pointAt(next);
            double segment = previous.distanceTo(point);
            Vec3 segmentTangent = point.subtract(previous).normalize();

            if (travelled + segment >= distance) {
                double fraction = segment < 1.0E-6D ? 0.0D : (distance - travelled) / segment;
                Vec3 stop = previous.add(point.subtract(previous).scale(fraction));

                return new StopMark(
                        stop.add(0.0D, SURFACE_OFFSET + 0.006D, 0.0D),
                        segmentTangent
                );
            }

            travelled += segment;
            previous = point;
            tangent = segmentTangent;
            t = next;
        }

        return new StopMark(
                previous.add(0.0D, SURFACE_OFFSET + 0.006D, 0.0D),
                tangent
        );
    }

    /** 曲线在 t 处的水平切向 */
    private static Vec3 tangentAt(LineSegment line, double t) {
        double delta = 0.01D;
        Vec3 before = line.pointAt(Math.max(0.0D, t - delta));
        Vec3 after = line.pointAt(Math.min(1.0D, t + delta));
        Vec3 tangent = horizontalUnit(after.subtract(before));

        return tangent.lengthSqr() < 1.0E-7D ? Vec3.ZERO : tangent;
    }

    /**
     * 路口附属物 + 红绿灯（跟随“显示红绿灯”开关）：
     * - 每个来向一条沿弯道走的停止线，位置取路口数据里的 stopDistance；
     * - 数据里开了人行道就画斑马线，宽度取 crosswalkWidth；
     * - 数据里带了红绿灯才画灯杆、灯头和三个灯面。
     */
    private static void renderSignals(
            VertexConsumer consumer,
            Matrix4f matrix,
            List<LineSegment> lines,
            Vec3 camera,
            double timeSeconds,
            double greenSeconds,
            double yellowSeconds,
            net.minecraft.resources.ResourceLocation dimension
    ) {
        Vec3 up = new Vec3(0.0D, 1.0D, 0.0D);

        for (JunctionShape shape : junctionShapes(lines, dimension)) {
            if (!isWithinRenderDistance(camera, shape.center(), 4.0D)) {
                continue;
            }

            Junction data = shape.data();

            for (ArmMark arm : shape.arms()) {
                if (data.crosswalk()) {
                    renderCrosswalk(consumer, matrix, arm, data.crosswalkWidth());
                }
            }

            SignalConfig signal = data.signal();

            if (signal == null) {
                continue;
            }

            // 没单独配过时长就用服务端下发的全局绿灯 / 黄灯
            SignalConfig effective = signal.isDefault()
                    ? new SignalConfig(
                            greenSeconds,
                            yellowSeconds,
                            signal.offsetSeconds(),
                            signal.lateralOffset(),
                            signal.alongOffset(),
                            signal.poleHeight(),
                            signal.flipPhases()
                    )
                    : signal;

            for (ArmMark arm : shape.arms()) {
                renderSignal(consumer, matrix, shape.center(), arm, effective, timeSeconds, up);
            }
        }
    }

    /**
     * 停止线：按车道分别画一小段，位置都在各自车道的中心。
     *
     * 这样每条车道的线都落在自己的车道里，和路口内的车道走向弧线从同一个点出发。
     */
    private static void renderStopLine(VertexConsumer consumer, Matrix4f matrix, ArmMark arm) {
        if (!arm.inlet()) {
            return;
        }

        Vec3 travel = arm.direction().scale(-1.0D);
        Vec3 across = perpendicular(travel).normalize();
        Vec3 along = travel.scale(0.09D);
        double laneWidth = laneSpan(arm) / Math.max(1, arm.lanes());
        double halfLane = Math.max(0.16D, laneWidth * 0.42D);

        for (int lane = 0; lane < arm.lanes(); lane++) {
            Vec3 center = arm.lanePoint(lane, true);
            Vec3 span = across.scale(halfLane);

            addQuadBothWays(
                    consumer, matrix,
                    center.subtract(span).subtract(along),
                    center.add(span).subtract(along),
                    center.add(span).add(along),
                    center.subtract(span).add(along),
                    ROAD_INK
            );
        }
    }
    /** 一根信号灯：灯杆 + 灯头 + 红黄绿三灯，灯头正对着来车方向 */
    private static void renderSignal(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            ArmMark arm,
            SignalConfig config,
            double timeSeconds,
            Vec3 up
    ) {
        Vec3 approach = arm.direction();
        Vec3 right = perpendicular(approach);

        // 灯杆立在路肩外、停止线后面（不在车道里），否则车会直接穿过灯杆
        double lateral = Math.max(SIGNAL_LAMP_SIDE_OFFSET, arm.halfWidth() + 0.85D)
                + config.lateralOffset();
        double back = arm.stopDistance() + 0.8D + config.alongOffset();
        Vec3 base = center
                .add(right.scale(lateral))
                .add(approach.scale(back));

        double poleHeight = config.poleHeight();
        double headHeight = poleHeight + SIGNAL_HEAD_OFFSET;

        addOrientedBox(
                consumer, matrix,
                base.add(up.scale(poleHeight / 2.0D)),
                approach, right, up,
                0.06D, 0.06D, poleHeight / 2.0D,
                SIGNAL_POLE_COLOR
        );

        Vec3 headCenter = base.add(up.scale(headHeight));

        addOrientedBox(
                consumer, matrix,
                headCenter,
                approach, right, up,
                SIGNAL_HEAD_HALF_DEPTH, SIGNAL_HEAD_HALF_WIDTH, SIGNAL_HEAD_HALF_HEIGHT,
                SIGNAL_HEAD_COLOR
        );

        int state = TrafficSignals.state(
                center.subtract(0.0D, SURFACE_OFFSET + 0.006D, 0.0D),
                approach,
                timeSeconds,
                config
        );

        // 三个灯面贴在灯头朝向车流的那一面
        Vec3 face = headCenter.subtract(approach.scale(SIGNAL_HEAD_HALF_DEPTH + 0.01D));
        Vec3 halfAcross = right.scale(SIGNAL_LAMP_HALF);
        Vec3 halfUp = up.scale(SIGNAL_LAMP_HALF);

        addSmallFace(
                consumer, matrix,
                face.add(up.scale(SIGNAL_LAMP_SPACING)),
                halfAcross, halfUp,
                state == TrafficSignals.RED ? SIGNAL_RED_COLOR : SIGNAL_RED_OFF_COLOR
        );

        addSmallFace(
                consumer, matrix,
                face,
                halfAcross, halfUp,
                state == TrafficSignals.YELLOW ? SIGNAL_YELLOW_COLOR : SIGNAL_YELLOW_OFF_COLOR
        );

        addSmallFace(
                consumer, matrix,
                face.subtract(up.scale(SIGNAL_LAMP_SPACING)),
                halfAcross, halfUp,
                state == TrafficSignals.GREEN ? SIGNAL_GREEN_COLOR : SIGNAL_GREEN_OFF_COLOR
        );
    }

    /**
     * 斑马线：横跨来向车道的若干条白条，条带沿行驶方向，条纹沿横向铺开。
     *
     * 位置沿曲线往路口外退：停止线外侧半个斑马线宽 + 0.35 格。
     */
    private static void renderCrosswalk(
            VertexConsumer consumer,
            Matrix4f matrix,
            ArmMark arm,
            double width
    ) {
        if (width <= 0.0D) {
            return;
        }

        // stopTangent 是停止线的横向；斑马线横跨整条路，长边沿行车方向，
        // 放在停止线和路口之间（从停止线往路口中心退 width/2）。
        // direction / stopTangent 不保证是单位向量（曲线采样出来会带长度），
        // 不归一化的话斑马线条会被拉成顺着路跑的长条——看起来就像路上多了几根乱七八糟的线。
        Vec3 along = horizontalUnit(arm.direction());

        if (along.lengthSqr() < 1.0E-7D) {
            return;
        }

        Vec3 across = horizontalUnit(arm.stopTangent());

        // 停止线横向必须和行车方向垂直；弯道上的采样偶尔会让两者接近平行，
        // 那时斑马线会退化成“顺着路跑的长条”，直接按垂直方向重建。
        if (across.lengthSqr() < 1.0E-7D || Math.abs(across.dot(along)) > 0.35D) {
            across = perpendicular(along);
        }

        // 斑马线放在停止线外侧，和停止线留 0.25 格的缝，避免和车道虚线糊在一起
        Vec3 base = arm.stopPoint().add(along.scale(width + 0.25D - width / 2.0D));

        double stripe = 0.42D;
        double gap = 0.42D;
        double acrossHalf = arm.halfWidth() * 0.98D;
        int count = Math.max(1, (int) Math.floor(acrossHalf * 2.0D / (stripe + gap)));

        for (int i = 0; i < count; i++) {
            double offset = -acrossHalf + (i + 0.5D) * (stripe + gap);
            Vec3 center = base.add(across.scale(offset));
            Vec3 halfAlong = along.scale(width / 2.0D);
            Vec3 halfAcross = across.scale(stripe / 2.0D);

            addQuadBothWays(
                    consumer, matrix,
                    center.subtract(halfAlong).subtract(halfAcross),
                    center.subtract(halfAlong).add(halfAcross),
                    center.add(halfAlong).add(halfAcross),
                    center.add(halfAlong).subtract(halfAcross),
                    ROAD_INK
            );
        }
    }
    /**
     * 路口走向标（TMPE 风格）：每条进口车道一条弧，连到它允许到达的出口车道。
     *
     * 允许哪些“车道 → 车道”由路口数据的 laneLinks 决定（空表 = 全部允许），
     * 所以同一个路口可以做成“只有左转车道能左转”这种渠化。
     */
    private static void renderJunctionArrows(
            VertexConsumer consumer,
            Matrix4f matrix,
            List<JunctionShape> shapes,
            Vec3 camera
    ) {
        for (JunctionShape shape : shapes) {
            if (!isWithinRenderDistance(camera, shape.center(), 4.0D)) {
                continue;
            }

            Junction data = shape.data();

            if (!data.junctionArrows() || shape.arms().size() < 3) {
                continue;
            }

            List<ArmMark> arms = shape.arms();

            for (int from = 0; from < arms.size(); from++) {
                for (int to = 0; to < arms.size(); to++) {
                    if (from == to) {
                        continue;
                    }

                    ArmMark incoming = arms.get(from);
                    ArmMark outgoing = arms.get(to);

                    if (!incoming.inlet() || !outgoing.outlet()) {
                        continue;
                    }

                    for (int fromLane = 0; fromLane < incoming.lanes(); fromLane++) {
                        for (int toLane = 0; toLane < outgoing.lanes(); toLane++) {
                            if (!data.isLinkAllowed(from, fromLane, to, toLane)) {
                                continue;
                            }

                            renderLaneArrow(consumer, matrix, incoming, fromLane, outgoing, toLane);
                        }
                    }
                }
            }
        }
    }

    /** 这条来向在路面上的横向总宽度（单行道是整条路，双行道是半边） */
    private static double laneSpan(ArmMark arm) {
        return arm.oneWay() ? arm.halfWidth() * 2.0D : arm.halfWidth();
    }
    /** 划线式编辑的预览：选中点 + 准星指着的候选点 + 两者之间的弧线 */
    private static void renderLinkPreview(VertexConsumer consumer, Matrix4f matrix) {
        LaneMouth from = JunctionLinkEditor.selected();

        if (from == null) {
            return;
        }

        addMouthMarker(consumer, matrix, from.point(), 0xFFFFC24A);

        LaneMouth to = JunctionLinkEditor.hovered();

        if (to == null || to.shape() != from.shape() || to.arm() == from.arm() || to.entering()) {
            return;
        }

        addMouthMarker(consumer, matrix, to.point(), 0xFF7FD4FF);

        Vec3 start = from.point();
        Vec3 end = to.point();
        Vec3 control = start.add(end).scale(0.5D);
        Vec3 previous = start;

        for (int i = 1; i <= 12; i++) {
            Vec3 point = bezier(start, control, end, i / 12.0D);

            addFlatSegment(consumer, matrix, previous, point, 0.07D, 0xFFFFC24A);
            previous = point;
        }
    }

    /** 一个车道口的小方框，标记“选中 / 目标” */
    private static void addMouthMarker(VertexConsumer consumer, Matrix4f matrix, Vec3 point, int color) {
        Vec3 a = new Vec3(0.28D, 0.0D, 0.0D);
        Vec3 b = new Vec3(0.0D, 0.0D, 0.28D);

        addQuadBothWays(
                consumer, matrix,
                point.subtract(a).subtract(b),
                point.add(a).subtract(b),
                point.add(a).add(b),
                point.subtract(a).add(b),
                color
        );
    }

    /** 地面上的一条粗线（预览用） */
    private static void addFlatSegment(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 from,
            Vec3 to,
            double halfWidth,
            int color
    ) {
        Vec3 direction = to.subtract(from);

        if (direction.lengthSqr() < 1.0E-7D) {
            return;
        }

        Vec3 side = perpendicular(horizontalUnit(direction)).scale(halfWidth);

        addQuadBothWays(
                consumer, matrix,
                from.subtract(side), to.subtract(side),
                to.add(side), from.add(side),
                color
        );
    }

    /** 一条“进口车道 → 出口车道”的弧线 + 箭尖 */
    private static void renderLaneArrow(
            VertexConsumer consumer,
            Matrix4f matrix,
            ArmMark incoming,
            int fromLane,
            ArmMark outgoing,
            int toLane
    ) {
        if (!incoming.inlet() || !outgoing.outlet()) {
            return;
        }

        Vec3 inTravel = incoming.direction().scale(-1.0D);
        Vec3 outTravel = outgoing.direction();
        Vec3 start = incoming.lanePoint(fromLane, true);
        Vec3 end = outgoing.lanePoint(toLane, false);

        // 三次贝塞尔：两端切线分别沿“驶入方向 / 驶出方向”，
        // 把手长度按两点距离取，避免控制点落到很远的地方把弧线拉出折角。
        double handle = Math.max(0.5D, Math.min(4.0D, start.distanceTo(end) * 0.55D));
        Vec3 control1 = start.add(inTravel.scale(handle));
        Vec3 control2 = end.subtract(outTravel.scale(handle));

        int steps = 10;
        Vec3 previous = start;
        Vec3 previousTangent = inTravel;

        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps;
            Vec3 point = cubic(start, control1, control2, end, t);
            Vec3 tangent = horizontalUnit(
                    cubic(start, control1, control2, end, Math.min(1.0D, t + 0.02D))
                            .subtract(cubic(start, control1, control2, end, Math.max(0.0D, t - 0.02D)))
            );

            if (tangent.lengthSqr() < 1.0E-7D) {
                tangent = previousTangent;
            }

            drawArrowSegment(consumer, matrix, previous, point, tangent);

            previous = point;
            previousTangent = tangent;
        }

        // 箭尖：沿最后一段的方向画一个小三角
        Vec3 direction = previousTangent;
        Vec3 side = perpendicular(direction).scale(0.16D);
        Vec3 headBase = end.subtract(direction.scale(0.4D));

        addQuad(
                consumer, matrix,
                headBase.add(side),
                headBase.subtract(side),
                end, end,
                ROAD_INK
        );
    }

    private static void drawArrowSegment(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 from,
            Vec3 to,
            Vec3 tangent
    ) {
        Vec3 side = perpendicular(tangent).scale(0.045D);

        addQuadBothWays(
                consumer, matrix,
                from.subtract(side),
                from.add(side),
                to.add(side),
                to.subtract(side),
                ROAD_INK
        );
    }

    /** 三次贝塞尔，转弯弧线用（两端切线可控，不会出现折角） */
    private static Vec3 cubic(Vec3 p0, Vec3 c1, Vec3 c2, Vec3 p1, double t) {
        double u = 1.0D - t;

        return p0.scale(u * u * u)
                .add(c1.scale(3.0D * u * u * t))
                .add(c2.scale(3.0D * u * t * t))
                .add(p1.scale(t * t * t));
    }
    private static Vec3 bezier(Vec3 start, Vec3 control, Vec3 end, double t) {
        double u = 1.0D - t;

        return start.scale(u * u)
                .add(control.scale(2.0D * u * t))
                .add(end.scale(t * t));
    }

    /** 两条 2D 直线（XZ 平面）的交点；平行时返回 null */
    private static Vec3 intersectLines(Vec3 a, Vec3 aDirection, Vec3 b, Vec3 bDirection) {
        double ax = aDirection.x;
        double az = aDirection.z;
        double bx = bDirection.x;
        double bz = bDirection.z;
        double denominator = ax * bz - az * bx;

        if (Math.abs(denominator) < 1.0E-6D) {
            return null;
        }

        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double t = (dx * bz - dz * bx) / denominator;
        Vec3 point = a.add(aDirection.scale(t));

        return new Vec3(point.x, a.y, point.z);
    }
    // -------------------- 两端节点 --------------------

    /**
     * @param lineWidth 这条道路的宽度，圆点按它计算大小
     */
    private static void renderDot(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            float lineWidth,
            int color
    ) {
        Vec3 middle = center.add(0.0D, SURFACE_OFFSET, 0.0D);

        double dotRadius = Math.max(lineWidth / 2.0D * DOT_SCALE, MIN_DOT_RADIUS);
        double ringRadius = dotRadius + RING_OFFSET;

        // 实心圆点
        addDisc(consumer, matrix, middle, dotRadius, color);

        // 外围细圆环
        addRing(
                consumer,
                matrix,
                middle,
                ringRadius - RING_THICKNESS / 2.0D,
                ringRadius + RING_THICKNESS / 2.0D,
                color
        );
    }

    private static void addDisc(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            double radius,
            int color
    ) {
        for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
            Vec3 p0 = onCircle(center, radius, i);
            Vec3 p1 = onCircle(center, radius, i + 1);

            // 一个三角形 = 两个顶点重合的四边形
            addQuad(consumer, matrix, center, p0, p1, center, color);
        }
    }

    private static void addRing(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            double innerRadius,
            double outerRadius,
            int color
    ) {
        for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
            Vec3 inner0 = onCircle(center, innerRadius, i);
            Vec3 inner1 = onCircle(center, innerRadius, i + 1);
            Vec3 outer0 = onCircle(center, outerRadius, i);
            Vec3 outer1 = onCircle(center, outerRadius, i + 1);

            addQuad(consumer, matrix, inner0, outer0, outer1, inner1, color);
        }
    }

    private static Vec3 onCircle(Vec3 center, double radius, int segment) {
        double angle = 2.0D * Math.PI * segment / CIRCLE_SEGMENTS;

        return center.add(
                Math.cos(angle) * radius,
                0.0D,
                Math.sin(angle) * radius
        );
    }

    // -------------------- POI 图标 --------------------

    /**
     * 一个 POI 画成一个悬在节点上方、始终面向相机的圆形徽标：
     * 圆底 + 描边 + 一个按类型画的小图案（房子 / 写字楼 / 工厂 / 兴趣点 / 定位），
     * 这样不看名字也能一眼分出是什么 POI。
     */
    private static void renderPoi(
            VertexConsumer consumer,
            Matrix4f matrix,
            Poi poi,
            Vec3 right,
            Vec3 up,
            Vec3 look
    ) {
        Vec3 center = poi.position().add(
                0.0D,
                POI_ICON_HEIGHT + SURFACE_OFFSET,
                0.0D
        );

        int color = poi.color();
        int edge = dim(color);

        double innerRadius = POI_ICON_RADIUS - POI_ICON_RING;

        for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
            Vec3 inner0 = onBillboard(center, right, up, innerRadius, i);
            Vec3 inner1 = onBillboard(center, right, up, innerRadius, i + 1);
            Vec3 outer0 = onBillboard(center, right, up, POI_ICON_RADIUS, i);
            Vec3 outer1 = onBillboard(center, right, up, POI_ICON_RADIUS, i + 1);

            // 外圈描边
            addQuad(consumer, matrix, inner0, outer0, outer1, inner1, edge);

            // 内部实心圆（中心两个顶点重合的四边形 = 三角形）
            addQuad(consumer, matrix, center, inner0, inner1, center, color);
        }

        // 图案稍微往相机方向挪一点，避免和圆底 z-fighting
        Vec3 glyphCenter = center.subtract(look.scale(0.02D));
        int glyph = arrowColor(color);

        switch (poi.type()) {
            case HOUSE -> {
                addBillboardRect(consumer, matrix, glyphCenter, right, up, -0.12, -0.15, 0.12, 0.01, glyph);
                addBillboardTriangle(consumer, matrix, glyphCenter, right, up, -0.17, 0.01, 0.17, 0.01, 0.0, 0.17, glyph);
            }

            case OFFICE -> {
                addBillboardRect(consumer, matrix, glyphCenter, right, up, -0.10, -0.17, 0.10, 0.17, glyph);

                // 两层窗带，用底色“挖”出来
                addBillboardRect(consumer, matrix, glyphCenter, right, up, -0.07, -0.09, 0.07, -0.04, color);
                addBillboardRect(consumer, matrix, glyphCenter, right, up, -0.07, 0.03, 0.07, 0.08, color);
            }

            case FACTORY -> {
                addBillboardRect(consumer, matrix, glyphCenter, right, up, -0.17, -0.15, 0.10, 0.02, glyph);
                addBillboardRect(consumer, matrix, glyphCenter, right, up, 0.02, 0.02, 0.09, 0.18, glyph);
            }

            case LOCATION -> {
                addBillboardDisc(consumer, matrix, glyphCenter, right, up, 0.0D, 0.05D, 0.10D, glyph);
                addBillboardTriangle(consumer, matrix, glyphCenter, right, up, -0.10, 0.02, 0.10, 0.02, 0.0, -0.19, glyph);
            }

            default -> addBillboardQuad(
                    consumer, matrix, glyphCenter, right, up,
                    0.0D, 0.17D, 0.17D, 0.0D, 0.0D, -0.17D, -0.17D, 0.0D,
                    glyph
            );
        }
    }

    /** 屏幕平面上的一个点：以 right / up 为横纵轴 */
    private static Vec3 billboardPoint(
            Vec3 center,
            Vec3 right,
            Vec3 up,
            double x,
            double y
    ) {
        return center.add(right.scale(x)).add(up.scale(y));
    }

    private static void addBillboardRect(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            Vec3 right,
            Vec3 up,
            double x0,
            double y0,
            double x1,
            double y1,
            int color
    ) {
        addQuad(
                consumer, matrix,
                billboardPoint(center, right, up, x0, y0),
                billboardPoint(center, right, up, x1, y0),
                billboardPoint(center, right, up, x1, y1),
                billboardPoint(center, right, up, x0, y1),
                color
        );
    }

    private static void addBillboardTriangle(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            Vec3 right,
            Vec3 up,
            double x0,
            double y0,
            double x1,
            double y1,
            double x2,
            double y2,
            int color
    ) {
        Vec3 a = billboardPoint(center, right, up, x0, y0);
        Vec3 b = billboardPoint(center, right, up, x1, y1);
        Vec3 c = billboardPoint(center, right, up, x2, y2);

        addQuad(consumer, matrix, a, b, c, c, color);
    }

    private static void addBillboardQuad(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            Vec3 right,
            Vec3 up,
            double x0,
            double y0,
            double x1,
            double y1,
            double x2,
            double y2,
            double x3,
            double y3,
            int color
    ) {
        addQuad(
                consumer, matrix,
                billboardPoint(center, right, up, x0, y0),
                billboardPoint(center, right, up, x1, y1),
                billboardPoint(center, right, up, x2, y2),
                billboardPoint(center, right, up, x3, y3),
                color
        );
    }

    private static void addBillboardDisc(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            Vec3 right,
            Vec3 up,
            double offsetX,
            double offsetY,
            double radius,
            int color
    ) {
        Vec3 middle = billboardPoint(center, right, up, offsetX, offsetY);

        for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
            double a0 = 2.0D * Math.PI * i / CIRCLE_SEGMENTS;
            double a1 = 2.0D * Math.PI * (i + 1) / CIRCLE_SEGMENTS;

            Vec3 p0 = billboardPoint(
                    center, right, up,
                    offsetX + Math.cos(a0) * radius,
                    offsetY + Math.sin(a0) * radius
            );
            Vec3 p1 = billboardPoint(
                    center, right, up,
                    offsetX + Math.cos(a1) * radius,
                    offsetY + Math.sin(a1) * radius
            );

            addQuad(consumer, matrix, middle, p0, p1, middle, color);
        }
    }

    private static Vec3 onBillboard(
            Vec3 center,
            Vec3 right,
            Vec3 up,
            double radius,
            int segment
    ) {
        double angle = 2.0D * Math.PI * segment / CIRCLE_SEGMENTS;

        return center
                .add(right.scale(Math.cos(angle) * radius))
                .add(up.scale(Math.sin(angle) * radius));
    }

    /** 相机朝向算出的屏幕 “右” 方向；竖直看天看地时退回到世界 X 轴 */
    private static Vec3 billboardRight(Vec3 look) {
        Vec3 right = look.cross(new Vec3(0.0D, 1.0D, 0.0D));
        double length = right.length();

        return length < 1.0E-6D
                ? new Vec3(1.0D, 0.0D, 0.0D)
                : right.scale(1.0D / length);
    }

    /** 颜色调暗一半，保留透明度，用来给图标描边 */
    private static int dim(int color) {
        int alpha = color & 0xFF000000;
        int rgb = (color & 0x00FFFFFF) >> 1;

        return alpha | (rgb & 0x007F7F7F);
    }

    // -------------------- 顶点工具 --------------------

    private static void addQuad(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 a,
            Vec3 b,
            Vec3 c,
            Vec3 d,
            int color
    ) {
        addVertex(consumer, matrix, a, color);
        addVertex(consumer, matrix, b, color);
        addVertex(consumer, matrix, c, color);
        addVertex(consumer, matrix, d, color);
    }

    private static void addVertex(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 position,
            int color
    ) {
        consumer.addVertex(
                matrix,
                (float) position.x,
                (float) position.y,
                (float) position.z
        ).setColor(shade(color, vertexShade));
    }

    /** 当前这一批顶点要乘的明暗系数（道路 = 1，车辆按所在位置的光照） */
    private static float vertexShade = 1.0F;

    /** 把 ARGB 颜色的 RGB 乘上一个 0..1 的系数，保留 alpha */
    private static int shade(int color, float factor) {
        if (factor >= 0.999F) {
            return color;
        }

        int alpha = color >>> 24;
        int red = (int) (((color >> 16) & 0xFF) * factor);
        int green = (int) (((color >> 8) & 0xFF) * factor);
        int blue = (int) ((color & 0xFF) * factor);

        return (alpha << 24) | (red << 16) | (green << 8) | blue;
    }

    /**
     * 车辆所在位置的明暗：路面 / 标线不受光照影响（始终可见），车体跟着天光与方块光走。
     *
     * <p>DEBUG_QUADS 这条渲染管线不吃 lightmap，所以这里直接把亮度折算成颜色系数。
     * 纯客户端计算，服务端只负责发车辆位置。</p>
     *
     * <p>采样点是车身中心和四个角，取最亮的那个：否则车轮压在阴影边界上时，
     * 整车会跟着一个采样点的明暗忽明忽暗。</p>
     */
    private static float lightShade(Vec3 position, Vec3 forward, Vec3 side) {
        Level level = Minecraft.getInstance().level;

        if (level == null) {
            return 1.0F;
        }

        double reach = 0.9D;
        float sky = 0.0F;
        float block = 0.0F;

        // 采样点抬到车顶高度：车身中心常常正好落在路面方块里，
        // 那里天光是 0，会整辆车忽明忽暗（跟车停在哪个方块上有关）
        Vec3 top = position.add(0.0D, 1.2D, 0.0D);

        for (int i = 0; i < 5; i++) {
            Vec3 sample = top;

            if (i == 1) {
                sample = top.add(forward.scale(reach));
            } else if (i == 2) {
                sample = top.add(forward.scale(-reach));
            } else if (i == 3) {
                sample = top.add(side.scale(reach));
            } else if (i == 4) {
                sample = top.add(side.scale(-reach));
            }

            BlockPos pos = BlockPos.containing(sample);
            sky = Math.max(sky, level.getBrightness(LightLayer.SKY, pos) / 15.0F);
            block = Math.max(block, level.getBrightness(LightLayer.BLOCK, pos) / 15.0F);
        }

        float darkness = level.getSkyDarken() / 11.0F;
        float lit = Math.max(block, sky * (1.0F - darkness * 0.85F));

        return 0.22F + 0.78F * Math.max(0.0F, Math.min(1.0F, lit));
    }

    /** 每辆车的明暗缓存：向目标平滑靠近，避免跨明暗交界时一格一格地跳 */
    private static final Map<UUID, Float> vehicleShades = new HashMap<>();

    private static float smoothShade(UUID id, Vec3 position, Vec3 forward, Vec3 side) {
        float target = Math.round(lightShade(position, forward, side) * 15.0F) / 15.0F;
        Float previous = vehicleShades.get(id);

        float current = previous == null
                ? target
                : previous + (target - previous) * 0.2F;

        if (vehicleShades.size() > 512 && previous == null) {
            vehicleShades.clear();
        }

        vehicleShades.put(id, current);

        return current;
    }

    // -------------------- 剔除 --------------------

    private static boolean isVisible(Vec3 camera, LineSegment line) {
        // 用 “中点到相机的距离 - 线长的一半” 粗略判断，长线不会被误剔除。
        // 这里用端点距离而不是 length()：只是剔除，不值得每帧为每条路采样 32 次。
        Vec3 middle = line.start().add(line.end()).scale(0.5D);

        return isWithinRenderDistance(
                camera,
                middle,
                line.start().distanceTo(line.end()) / 2.0D
        );
    }

    private static boolean isWithinRenderDistance(Vec3 camera, Vec3 center, double radius) {
        return center.distanceTo(camera) - radius <= MAX_RENDER_DISTANCE;
    }
}
