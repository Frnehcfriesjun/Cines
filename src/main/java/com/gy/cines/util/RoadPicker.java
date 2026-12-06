package com.gy.cines.util;

import com.gy.cines.data.LineSegment;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 道路的几何查询：视线拾取、点到道路的最近点。
 *
 * 道路是二次贝塞尔曲线，没有解析解算最近点，所以统一用 “采样成折线” 的方式：
 * 把 0~1 切成 SAMPLES 段，在每一小段上做精确的线性计算，取最小的那个结果。
 * SAMPLES = 16 时，一条 20 格长的弯道误差在 0.1 格左右，对拾取和吸附完全够用。
 *
 * 客户端用它判断 “左键点了哪条路”，服务端用它决定是否拆分旧路段，
 * 两边共用同一份代码，结果才一致。
 */
public final class RoadPicker {

    /** 额外容差（方块），让细道路也容易点中 */
    private static final double TOLERANCE = 0.35D;

    /** 曲线采样段数，越大越精确也越费性能 */
    private static final int SAMPLES = 16;

    /** 点到道路上最近的点：位置 + 曲线参数 t + 距离 */
    public record ClosestPoint(Vec3 point, double t, double distance) {
    }

    private RoadPicker() {
    }

    /**
     * 视线拾取：返回最近的一条 “被点中” 的道路。
     *
     * 判定标准是视线到道路中线的距离 <= 宽度的一半 + 容差。
     *
     * @param origin      视线起点（通常是玩家眼睛位置）
     * @param direction   视线方向（不需要归一化）
     * @param maxDistance 最远拾取距离
     */
    public static LineSegment pick(
            Vec3 origin,
            Vec3 direction,
            double maxDistance,
            List<LineSegment> lines
    ) {
        Vec3 ray = direction.normalize();
        LineSegment best = null;
        double bestDistance = Double.MAX_VALUE;

        for (LineSegment line : lines) {
            double distance = distanceToLine(origin, ray, maxDistance, line);

            if (distance <= line.width() / 2.0D + TOLERANCE && distance < bestDistance) {
                best = line;
                bestDistance = distance;
            }
        }

        return best;
    }

    /**
     * 点到某条道路的最近点（用于吸附和拆分）。
     */
    public static ClosestPoint closestPoint(Vec3 point, LineSegment line) {
        double step = 1.0D / SAMPLES;
        ClosestPoint best = null;

        for (int i = 0; i < SAMPLES; i++) {
            Vec3 a = line.pointAt(i * step);
            Vec3 b = line.pointAt((i + 1) * step);

            Vec3 ab = b.subtract(a);
            double lengthSqr = ab.lengthSqr();

            double localT = lengthSqr < 1.0E-7D
                    ? 0.0D
                    : Mth.clamp(point.subtract(a).dot(ab) / lengthSqr, 0.0D, 1.0D);

            Vec3 onSegment = a.add(ab.scale(localT));
            double distance = onSegment.distanceTo(point);

            if (best == null || distance < best.distance()) {
                best = new ClosestPoint(onSegment, (i + localT) * step, distance);
            }
        }

        return best == null
                ? new ClosestPoint(line.start(), 0.0D, point.distanceTo(line.start()))
                : best;
    }

    /** 视线到整条曲线的最近距离（对每个采样小段分别算，取最小） */
    private static double distanceToLine(
            Vec3 origin,
            Vec3 ray,
            double maxDistance,
            LineSegment line
    ) {
        double step = 1.0D / SAMPLES;
        double best = Double.MAX_VALUE;

        for (int i = 0; i < SAMPLES; i++) {
            Vec3 a = line.pointAt(i * step);
            Vec3 b = line.pointAt((i + 1) * step);

            best = Math.min(best, rayToSegmentDistance(origin, ray, maxDistance, a, b));
        }

        return best;
    }

    /**
     * 射线（origin + t * ray, t ∈ [0, maxDistance]）与线段 a -> b 的最近距离。
     */
    private static double rayToSegmentDistance(
            Vec3 origin,
            Vec3 ray,
            double maxDistance,
            Vec3 a,
            Vec3 b
    ) {
        Vec3 segment = b.subtract(a);
        Vec3 toStart = origin.subtract(a);

        double rayDotRay = ray.dot(ray);
        double rayDotSegment = ray.dot(segment);
        double segmentDotSegment = segment.dot(segment);
        double rayDotToStart = ray.dot(toStart);
        double segmentDotToStart = segment.dot(toStart);

        double denominator = rayDotRay * segmentDotSegment
                - rayDotSegment * rayDotSegment;

        double rayT;
        double segmentT;

        if (denominator < 1.0E-7D) {
            // 射线和线段几乎平行：从线段起点开始算
            rayT = 0.0D;
            segmentT = segmentDotSegment > 1.0E-7D
                    ? segmentDotToStart / segmentDotSegment
                    : 0.0D;
        } else {
            rayT = (rayDotSegment * segmentDotToStart
                    - segmentDotSegment * rayDotToStart) / denominator;
            segmentT = (rayDotRay * segmentDotToStart
                    - rayDotSegment * rayDotToStart) / denominator;
        }

        // 先夹住线段参数，再用它重新算射线参数
        segmentT = Mth.clamp(segmentT, 0.0D, 1.0D);

        Vec3 pointOnSegment = a.add(segment.scale(segmentT));

        rayT = Mth.clamp(ray.dot(pointOnSegment.subtract(origin)), 0.0D, maxDistance);

        Vec3 pointOnRay = origin.add(ray.scale(rayT));

        return pointOnRay.distanceTo(pointOnSegment);
    }
}
