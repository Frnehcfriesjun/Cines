package com.gy.cines.client.render;

import com.gy.cines.Cines;
import com.gy.cines.data.LineSegment;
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
 * 每条道路画成两部分：
 * - 中间：一条有宽度的 “带子”（四边形，不是 GL 线段，所以宽度是真实世界宽度）；
 * - 两端：两个水平圆点（用 16 个三角形拼出来，每个三角形用一个退化的四边形表示）。
 *
 * 为什么要用四边形而不是 GL_LINES？
 * 原版 RenderType.lines() 的线宽是显卡限制的，Windows 上基本只能是 1px，
 * 而且不会随距离变细。用四边形才能真正做到 “3 格宽的道路”。
 *
 * 数据来源只有一个：ClientDataCache。
 * 渲染器自己绝不保存道路列表，否则同步更新时两边状态会不一致。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class CinesWorldRenderer {

    /**
     * 道路颜色（ARGB）。
     *
     * 现在固定用绿色，渲染函数统一通过参数接收颜色：
     * 以后要按每条道路自己的颜色渲染，把调用处的 ROAD_COLOR 换成 line.color() 就行。
     */
    public static final int ROAD_COLOR = 0xFF00FF00;

    /** 圆点用多少段近似，越大越圆也越费性能 */
    private static final int CIRCLE_SEGMENTS = 16;

    /** 竖直方向抬高一点，避免和地面闪烁（z-fighting） */
    private static final double SURFACE_OFFSET = 0.03D;

    /** 超过这个距离的道路不渲染（方块），避免几千条线时掉帧 */
    private static final double MAX_RENDER_DISTANCE = 256.0D;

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

        if (lines.isEmpty()) {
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
            if (isVisible(camera, line)) {
                renderSegment(consumer, matrix, line, ROAD_COLOR);
                renderDot(consumer, matrix, line.start(), line.width() / 2.0D, ROAD_COLOR);
                renderDot(consumer, matrix, line.end(), line.width() / 2.0D, ROAD_COLOR);
            }
        }

        poseStack.popPose();

        // 把这一批顶点真正提交给显卡
        buffers.endBatch(RenderType.DEBUG_QUADS);
    }

    // -------------------- 线段主体 --------------------

    private static void renderSegment(
            VertexConsumer consumer,
            Matrix4f matrix,
            LineSegment line,
            int color
    ) {
        Vec3 start = line.start().add(0.0D, SURFACE_OFFSET, 0.0D);
        Vec3 end = line.end().add(0.0D, SURFACE_OFFSET, 0.0D);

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
        ).scale(line.width() / 2.0D);

        Vec3 a = start.add(side);
        Vec3 b = start.subtract(side);
        Vec3 c = end.subtract(side);
        Vec3 d = end.add(side);

        addQuad(consumer, matrix, a, b, c, d, color);
    }

    // -------------------- 两端圆点 --------------------

    private static void renderDot(
            VertexConsumer consumer,
            Matrix4f matrix,
            Vec3 center,
            double radius,
            int color
    ) {
        // 道路很细时圆点会小到看不见，给一个最小值
        double actualRadius = Math.max(radius, 0.25D);
        Vec3 middle = center.add(0.0D, SURFACE_OFFSET, 0.0D);

        for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
            double angle0 = 2.0D * Math.PI * i / CIRCLE_SEGMENTS;
            double angle1 = 2.0D * Math.PI * (i + 1) / CIRCLE_SEGMENTS;

            Vec3 p0 = middle.add(
                    Math.cos(angle0) * actualRadius,
                    0.0D,
                    Math.sin(angle0) * actualRadius
            );
            Vec3 p1 = middle.add(
                    Math.cos(angle1) * actualRadius,
                    0.0D,
                    Math.sin(angle1) * actualRadius
            );

            // 一个三角形 = 两个顶点重合的四边形
            addQuad(consumer, matrix, middle, p0, p1, middle, color);
        }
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
        double distance = middle.distanceTo(camera) - line.start().distanceTo(line.end()) / 2.0D;

        return distance <= MAX_RENDER_DISTANCE;
    }
}
