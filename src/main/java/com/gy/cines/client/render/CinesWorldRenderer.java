package com.gy.cines.client.render;

import com.gy.cines.Cines;
import com.gy.cines.client.Navigation;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.item.ModItems;
import com.gy.cines.util.RoadNetwork;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.util.List;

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
    private static final double POI_ICON_RADIUS = 0.32D;

    /** 外圈描边的厚度 */
    private static final double POI_ICON_RING = 0.06D;

    // ----- 导航路线 -----

    /** 导航路线比道路宽一点，好认 */
    private static final float NAVIGATION_WIDTH = 0.35F;

    /** 导航路线颜色（亮青色） */
    private static final int NAVIGATION_COLOR = 0xFF32D2FF;

    /** 导航路线再抬高一点，压住道路不闪 (z-fighting) */
    private static final double NAVIGATION_LIFT = 0.05D;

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

        if (lines.isEmpty() && pois.isEmpty() && preview.isEmpty()
                && editing.isEmpty() && navigation.isEmpty()) {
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

        for (LineSegment line : lines) {
            if (!isVisible(camera, line)) {
                continue;
            }

            renderSegment(consumer, matrix, line, line.color());
        }

        // 节点单独画：同一个路口只画一个圆点。
        // 不拿任何编辑物品时节点全部隐藏，避免平时画面里飘着一堆圆点。
        if (minecraft.player != null && ModItems.isHoldingTool(minecraft.player)) {
            for (RoadNetwork.Node node : nodesOf(lines)) {
                if (isWithinRenderDistance(camera, node.position(), 2.0D)) {
                    renderDot(consumer, matrix, node.position(), node.width(), node.color());
                }
            }
        }

        for (Poi poi : pois) {
            if (isWithinRenderDistance(camera, poi.position(), POI_ICON_HEIGHT)) {
                renderPoi(consumer, matrix, poi, billboardRight, billboardUp);
            }
        }

        // 导航路线：沿节点画一条亮色带子，比道路高一点，不会被路面盖住
        for (int i = 0; i + 1 < navigation.size(); i++) {
            Vec3 from = navigation.get(i).add(0.0D, NAVIGATION_LIFT, 0.0D);
            Vec3 to = navigation.get(i + 1).add(0.0D, NAVIGATION_LIFT, 0.0D);

            renderRibbon(
                    consumer, matrix,
                    new Vec3[]{from, to},
                    NAVIGATION_WIDTH,
                    NAVIGATION_COLOR
            );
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

        // 把这一批顶点真正提交给显卡
        buffers.endBatch(RenderType.DEBUG_QUADS);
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

    // -------------------- 线段主体 --------------------

    private static void renderSegment(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            int color
    ) {
        // 直线只有两个采样点，弯道按 CURVE_SEGMENTS 采样
        int steps = line.isStraight() ? 1 : CURVE_SEGMENTS;
        Vec3[] points = new Vec3[steps + 1];

        for (int i = 0; i <= steps; i++) {
            points[i] = steps == 1
                    ? (i == 0 ? line.start() : line.end())
                    : line.pointAt((double) i / steps);
        }

        renderRibbon(consumer, matrix, points, line.width(), color);
    }

    /**
     * 一整条路画成一条连续的带子。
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

        // 每个采样点的水平单位法向量；竖直段没有水平宽度，记为 null
        Vec3[] normals = new Vec3[count];

        for (int i = 0; i < count; i++) {
            Vec3 tangent = i == 0
                    ? points[1].subtract(points[0])
                    : i == count - 1
                    ? points[count - 1].subtract(points[count - 2])
                    : points[i + 1].subtract(points[i - 1]);

            double horizontal = Math.sqrt(
                    tangent.x * tangent.x + tangent.z * tangent.z
            );

            normals[i] = horizontal < 1.0E-6D
                    ? null
                    : new Vec3(-tangent.z / horizontal, 0.0D, tangent.x / horizontal);
        }

        Vec3[] left = new Vec3[count];
        Vec3[] right = new Vec3[count];
        double halfWidth = width / 2.0D;

        for (int i = 0; i < count; i++) {
            if (normals[i] == null) {
                continue;
            }

            Vec3 normal = normals[i];
            double reach = halfWidth;

            // 中间的点：取前后两段法线的角平分线，并按夹角把顶点往外推
            if (i > 0 && i < count - 1
                    && normals[i - 1] != null && normals[i + 1] != null) {
                Vec3 sum = normals[i - 1].add(normals[i + 1]);
                double sumLength = Math.sqrt(sum.x * sum.x + sum.z * sum.z);

                if (sumLength > 1.0E-6D) {
                    Vec3 miter = new Vec3(sum.x / sumLength, 0.0D, sum.z / sumLength);
                    double cos = miter.dot(normal);

                    if (cos > MIN_MITER_COS) {
                        normal = miter;
                        reach = Math.min(halfWidth / cos, halfWidth * MAX_MITER);
                    }
                }
            }

            Vec3 side = normal.scale(reach);
            Vec3 middle = points[i].add(0.0D, SURFACE_OFFSET, 0.0D);

            left[i] = middle.add(side);
            right[i] = middle.subtract(side);
        }

        // 相邻两个横截面之间连一个四边形：接缝处顶点完全重合
        for (int i = 0; i + 1 < count; i++) {
            if (left[i] == null || left[i + 1] == null) {
                continue;
            }

            addQuad(consumer, matrix, left[i], right[i], right[i + 1], left[i + 1], color);
        }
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
     * 一个 POI 画成一个悬在节点上方、始终面向相机的圆形图标。
     *
     * 圆盘顶点落在相机平面的 right / up 两个方向上，所以无论玩家从哪个角度看，
     * 它都是一个正圆而不是被压扁的椭圆。外圈用一半亮度描边，深色背景下也看得清。
     */
    private static void renderPoi(
            VertexConsumer consumer,
            Matrix4f matrix,
            Poi poi,
            Vec3 right,
            Vec3 up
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
        ).setColor(color);
    }

    // -------------------- 剔除 --------------------

    private static boolean isVisible(Vec3 camera, LineSegment line) {
        // 用 “中点到相机的距离 - 线长的一半” 粗略判断，长线不会被误剔除
        Vec3 middle = line.start().add(line.end()).scale(0.5D);

        return isWithinRenderDistance(camera, middle, line.start().distanceTo(line.end()) / 2.0D);
    }

    private static boolean isWithinRenderDistance(Vec3 camera, Vec3 center, double radius) {
        return center.distanceTo(camera) - radius <= MAX_RENDER_DISTANCE;
    }
}
