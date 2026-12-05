package com.gy.cines.util;

import com.gy.cines.data.LineSegment;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 道路拾取：判断一条视线（射线）离哪条道路最近。
 *
 * 客户端用它决定 “左键点了哪条路”，
 * 服务端用它决定 “这次左键要不要拦下来保护方块”，
 * 两边用同一份代码，判断结果才会一致。
 *
 * 道路在渲染上有宽度，所以拾取时把它看成一根 “圆柱”：
 * 视线和道路中心线的最近距离 <= 宽度的一半 + 容差，就算点中了。
 */
public final class RoadPicker {

    /** 额外容差（方块），让细道路也容易点中 */
    private static final double TOLERANCE = 0.35D;

    private RoadPicker() {
    }

    /**
     * @param origin      视线起点（通常是玩家眼睛位置）
     * @param direction   视线方向（不需要归一化）
     * @param maxDistance 最远拾取距离
     * @param lines       候选道路
     * @return 最近的一条被点中的道路，没有则返回 null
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
     * 射线（origin + t * ray, t ∈ [0, maxDistance]）与线段（start -> end）的最近距离。
     */
    private static double distanceToLine(
            Vec3 origin,
            Vec3 ray,
            double maxDistance,
            LineSegment line
    ) {
        Vec3 segment = line.end().subtract(line.start());
        Vec3 toStart = origin.subtract(line.start());

        double rayDotRay = ray.dot(ray);            // 射线方向的平方长度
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

        Vec3 pointOnSegment = line.start().add(segment.scale(segmentT));

        rayT = Mth.clamp(ray.dot(pointOnSegment.subtract(origin)), 0.0D, maxDistance);

        Vec3 pointOnRay = origin.add(ray.scale(rayT));

        return pointOnRay.distanceTo(pointOnSegment);
    }
}
