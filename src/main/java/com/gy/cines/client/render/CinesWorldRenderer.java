package com.gy.cines.client.render;

import com.gy.cines.Cines;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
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

    // ----- POI 标记的尺寸（方块） -----

    /** POI 地面圆盘半径 */
    private static final double POI_DISC_RADIUS = 0.35D;

    /** POI 立杆高度（从地面到顶部小圆盘） */
    private static final double POI_HEIGHT = 1.5D;

    /** POI 立杆半宽 */
    private static final double POI_POLE_HALF_WIDTH = 0.06D;

    /** POI 顶部小圆盘半径 */
    private static final double POI_TOP_RADIUS = 0.25D;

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

        if (lines.isEmpty() && pois.isEmpty() && preview.isEmpty()) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();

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

        // 节点单独画：同一个路口只画一个圆点
        for (RoadNetwork.Node node : nodesOf(lines)) {
            if (isWithinRenderDistance(camera, node.position(), 2.0D)) {
                renderDot(consumer, matrix, node.position(), node.width(), node.color());
            }
        }

        for (Poi poi : pois) {
            if (isWithinRenderDistance(camera, poi.position(), POI_HEIGHT)) {
                renderPoi(consumer, matrix, poi);
            }
        }

        // 拖拽预览：和正式道路一样的形状，但用白色
        for (LineSegment line : preview) {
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
        // 直线只画一个四边形，弯道拆成 CURVE_SEGMENTS 段折线
        if (line.isStraight()) {
            renderSubSegment(consumer, matrix, line.start(), line.end(), line.width(), color);
            return;
        }

        double step = 1.0D / CURVE_SEGMENTS;

        for (int i = 0; i < CURVE_SEGMENTS; i++) {
            renderSubSegment(
                    consumer, matrix,
                    line.pointAt(i * step),
                    line.pointAt((i + 1) * step),
                    line.width(),
                    color
            );
        }
    }

    /** 两个点之间的一小段带子 */
    private static void renderSubSegment(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 startPoint,
            Vec3 endPoint,
            float width,
            int color
    ) {
        Vec3 start = startPoint.add(0.0D, SURFACE_OFFSET, 0.0D);
        Vec3 end = endPoint.add(0.0D, SURFACE_OFFSET, 0.0D);

        Vec3 direction = end.subtract(start);
        double horizontalLength = Math.sqrt(
                direction.x * direction.x + direction.z * direction.z
        );

        // 垂直向下的一条线没有 “水平宽度”，跳过主体，只留两端圆点
        if (horizontalLength < 1.0E-6D) {
            return;
        }

        // 水平方向的法向量：把道路方向在 XZ 平面里旋转 90°
        Vec3 side = new Vec3(
                -direction.z / horizontalLength,
                0.0D,
                direction.x / horizontalLength
        ).scale(width / 2.0D);

        Vec3 a = start.add(side);
        Vec3 b = start.subtract(side);
        Vec3 c = end.subtract(side);
        Vec3 d = end.add(side);

        addQuad(consumer, matrix, a, b, c, d, color);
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

    // -------------------- POI 标记 --------------------

    /**
     * 一个 POI 画成：地面圆盘 + 两根交叉的竖直立杆 + 顶部小圆盘。
     *
     * 立杆画成两个互相垂直的四边形（十字），这样从任何角度看都有东西可看；
     * 只画一个面的话，从侧面看会变成一条看不见的细线。
     */
    private static void renderPoi(
            VertexConsumer consumer,
            Matrix4f matrix,
            Poi poi
    ) {
        int color = poi.color();
        Vec3 base = poi.position().add(0.0D, SURFACE_OFFSET, 0.0D);
        Vec3 top = base.add(0.0D, POI_HEIGHT, 0.0D);

        addDisc(consumer, matrix, base, POI_DISC_RADIUS, color);

        double halfWidth = POI_POLE_HALF_WIDTH;

        // 沿 X 方向的立杆
        addQuad(
                consumer, matrix,
                base.add(-halfWidth, 0.0D, 0.0D),
                base.add(halfWidth, 0.0D, 0.0D),
                top.add(halfWidth, 0.0D, 0.0D),
                top.add(-halfWidth, 0.0D, 0.0D),
                color
        );

        // 沿 Z 方向的立杆
        addQuad(
                consumer, matrix,
                base.add(0.0D, 0.0D, -halfWidth),
                base.add(0.0D, 0.0D, halfWidth),
                top.add(0.0D, 0.0D, halfWidth),
                top.add(0.0D, 0.0D, -halfWidth),
                color
        );

        addDisc(consumer, matrix, top, POI_TOP_RADIUS, color);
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
