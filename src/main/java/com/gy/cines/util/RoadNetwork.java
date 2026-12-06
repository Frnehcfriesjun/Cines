package com.gy.cines.util;

import com.gy.cines.data.LineSegment;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 道路网络：从线段推导出 “节点”，以及把放置点吸附到节点的计算。
 *
 * 这里没有单独存节点表：节点就是 “多条道路共用的那个端点位置”。
 * 两条道路的端点坐标相同（误差小于 0.01 格），它们就是同一个节点，
 * 也就自然形成了一个可以分叉的路口。
 *
 * 这样做的原因：
 * - 不用改 LineSegment 的数据结构，也不用加新的存档字段；
 * - 判定 “是不是同一个节点” 只看坐标，和哪条路先建、谁后建无关；
 * - 客户端 / 服务端、单人 / 多人用同一套代码，结果一致。
 */
public final class RoadNetwork {

    /** 放置时吸附到节点的半径（格） */
    public static final double SNAP_RADIUS = 2.0D;

    /** 坐标量化：×100 后取整，也就是坐标差 0.01 以内算同一个节点 */
    private static final double QUANTIZE = 100.0D;

    /** 节点：位置 + 这处最宽的道路宽度和它的颜色 */
    public record Node(Vec3 position, float width, int color) {
    }

    /** 量化后的坐标，用来当哈希表的 key */
    private record PositionKey(int x, int y, int z) {

        static PositionKey of(Vec3 position) {
            return new PositionKey(
                    (int) Math.round(position.x * QUANTIZE),
                    (int) Math.round(position.y * QUANTIZE),
                    (int) Math.round(position.z * QUANTIZE)
            );
        }
    }

    private RoadNetwork() {
    }

    /**
     * 把所有道路的端点聚合成节点列表。
     *
     * 复杂度 O(n)：用哈希表按量化后的坐标去重。
     * 不能两两比较 —— 几千条路时那是几千万次运算，每帧都做会卡死。
     */
    public static List<Node> nodes(List<LineSegment> lines) {
        Map<PositionKey, Node> nodes = new HashMap<>();

        for (LineSegment line : lines) {
            merge(nodes, line.start(), line);
            merge(nodes, line.end(), line);
        }

        return new ArrayList<>(nodes.values());
    }

    /**
     * 把放置点吸附到最近的节点；如果附近没有节点，就吸附到最近的已有道路中线上。
     *
     * 第二种情况对应 “在一条路的中间接一条岔路”（T 字路口）：
     * 新路的端点正好落在旧路中线上，视觉上就是分叉。
     *
     * @param radius 吸附半径（格）；小于等于 0 表示不吸附，直接用原始点
     * @return 吸附后的位置；没有东西可吸附时原样返回
     */
    public static Vec3 snap(Vec3 point, List<LineSegment> lines, double radius) {
        if (radius <= 0.0D) {
            return point;
        }

        double radiusSqr = radius * radius;

        // 1. 优先吸附到端点（节点）：新建的道路会从已存在的路口出发
        Vec3 bestNode = null;
        double bestNodeDistanceSqr = radiusSqr;

        for (LineSegment line : lines) {
            for (int i = 0; i < 2; i++) {
                Vec3 endpoint = i == 0 ? line.start() : line.end();
                double distanceSqr = endpoint.distanceToSqr(point);

                if (distanceSqr <= bestNodeDistanceSqr) {
                    bestNodeDistanceSqr = distanceSqr;
                    bestNode = endpoint;
                }
            }
        }

        if (bestNode != null) {
            return bestNode;
        }

        // 2. 没有节点，就看是不是落在已有道路中线上（T 字分叉）
        Vec3 bestOnLine = null;
        double bestDistance = radius;

        for (LineSegment line : lines) {
            RoadPicker.ClosestPoint closest = RoadPicker.closestPoint(point, line);

            if (closest.distance() <= bestDistance) {
                bestDistance = closest.distance();
                bestOnLine = closest.point();
            }
        }

        return bestOnLine != null ? bestOnLine : point;
    }

    // -------------------- 曲线辅助 --------------------

    /**
     * 控制点相对中点的 “横向偏移”：直线是 0，正负表示往哪一边弯。
     * 属性面板里显示和编辑的就是这个值。
     */
    public static double curveOffset(LineSegment line) {
        return line.curve()
                .subtract(line.midpoint())
                .dot(perpendicular(line.start(), line.end()));
    }

    /** 由起终点和横向偏移算出控制点 */
    public static Vec3 curveFor(Vec3 start, Vec3 end, double offset) {
        Vec3 middle = start.add(end).scale(0.5D);
        Vec3 side = perpendicular(start, end);

        // 竖直的道路没有 “横向”，弯不了
        return side.lengthSqr() < 1.0E-7D
                ? middle
                : middle.add(side.scale(offset));
    }

    /** XZ 平面里垂直于 start -> end 的单位向量；线段竖直时返回零向量 */
    private static Vec3 perpendicular(Vec3 start, Vec3 end) {
        Vec3 direction = end.subtract(start);
        double horizontal = Math.sqrt(
                direction.x * direction.x + direction.z * direction.z
        );

        if (horizontal < 1.0E-6D) {
            return Vec3.ZERO;
        }

        return new Vec3(-direction.z / horizontal, 0.0D, direction.x / horizontal);
    }

    private static void merge(
            Map<PositionKey, Node> nodes,
            Vec3 position,
            LineSegment line
    ) {
        PositionKey key = PositionKey.of(position);
        Node existing = nodes.get(key);

        if (existing == null) {
            nodes.put(key, new Node(position, line.width(), line.color()));
            return;
        }

        // 同一个节点上连了多条道路时，用最宽的那条决定节点画多大、什么颜色
        if (line.width() > existing.width()) {
            nodes.put(key, new Node(existing.position(), line.width(), line.color()));
        }
    }
}
