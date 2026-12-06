package com.gy.cines.util;

import com.gy.cines.data.LineSegment;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 建路的几何计算。
 *
 * 客户端预览和服务端真正落库用的是同一份代码（这个类不依赖客户端类），
 * 所以“看到什么”和“存下什么”不会出现偏差。
 *
 * 道路本身仍然是 LineSegment（二次贝塞尔），这里只负责把一条折线
 * 拆成若干条首尾相接的直线，或者把整条折线沿法线平移出多条车道。
 */
public final class RoadUtil {

    /** 单条 LineSegment 的最大长度（格）。长路切段，短的一步到位 */
    public static final double MAX_SEGMENT_LENGTH = 8.0D;

    /** 两点距离小到这个值就当作同一个点，避免生成零长度的线段 */
    private static final double POINT_EPSILON = 1.0E-6D;

    private RoadUtil() {
    }

    /**
     * from -> to 的折线：起点 -> 折点 -> 终点，坐标取整数格角。
     *
     * 为什么折点要落在整数格角上？
     * 车道是整条折线沿法线平移出来的，只有折点在格角上，
     * 平移后各车道的拐角才对得齐，不会出现“拐角漂了半格”。
     *
     * 只折一次：先走差值更大的那个轴。
     * 两个点在同一格时返回空列表（没有可画的东西）。
     */
    public static List<Vec3> corners(Vec3 from, Vec3 to) {
        double x0 = Mth.floor(from.x);
        double x1 = Mth.floor(to.x);
        double z0 = Mth.floor(from.z);
        double z1 = Mth.floor(to.z);

        double dx = x1 - x0;
        double dz = z1 - z0;

        if (dx == 0 && dz == 0) {
            return List.of();
        }

        List<Vec3> points = new ArrayList<>(3);
        points.add(new Vec3(x0, from.y, z0));

        // 两个轴都要走时才需要折点，单轴直线只有起点和终点
        if (dx != 0 && dz != 0) {
            boolean xFirst = Math.abs(dx) >= Math.abs(dz);
            points.add(xFirst
                    ? new Vec3(x1, from.y, z0)
                    : new Vec3(x0, from.y, z1));
        }

        points.add(new Vec3(x1, from.y, z1));
        return points;
    }

    /**
     * 一条折线道路：从 from 到 to，按 {@link #MAX_SEGMENT_LENGTH} 切成多段。
     *
     * @return 首尾相接的线段；两点在同一格时返回空列表
     */
    public static List<LineSegment> route(
            Vec3 from,
            Vec3 to,
            float width,
            int color
    ) {
        List<Vec3> points = corners(from, to);
        List<LineSegment> lines = new ArrayList<>(Math.max(1, points.size() - 1));

        for (int i = 0; i + 1 < points.size(); i++) {
            lines.addAll(split(points.get(i), points.get(i + 1), width, color));
        }

        return lines;
    }

    /**
     * 批量 / 车道：以 from -> to 的折线为骨架，在两侧各生成 laneCount 条平行道路，
     * 每档间距 offset 格，加上中间那条一共 laneCount * 2 + 1 条。
     *
     * 例如 laneCount = 1、offset = 2 时得到 -2、0、+2 三条。
     * 所有车道共用同一组折点，只是整体平移，因此形状完全一致。
     *
     * @return 按偏移量从小到大排列的线段（最负的一侧 → 中心 → 最正的一侧）
     */
    public static List<LineSegment> lanes(
            Vec3 from,
            Vec3 to,
            float width,
            int color,
            int laneCount,
            double offset
    ) {
        List<Vec3> path = corners(from, to);

        if (path.size() < 2) {
            return List.of();
        }

        Vec3 side = perpendicular(from, to);
        List<LineSegment> result = new ArrayList<>();

        for (int i = -laneCount; i <= laneCount; i++) {
            Vec3 delta = side.scale(i * offset);

            for (int j = 0; j + 1 < path.size(); j++) {
                result.addAll(split(
                        path.get(j).add(delta),
                        path.get(j + 1).add(delta),
                        width,
                        color
                ));
            }
        }

        return result;
    }

    /**
     * 两点之间切成若干条首尾相接的直线，每段不超过 {@link #MAX_SEGMENT_LENGTH}。
     */
    private static List<LineSegment> split(
            Vec3 from,
            Vec3 to,
            float width,
            int color
    ) {
        double length = from.distanceTo(to);

        if (length < POINT_EPSILON) {
            return List.of();
        }

        int count = (int) Math.ceil(length / MAX_SEGMENT_LENGTH);
        List<LineSegment> lines = new ArrayList<>(count);

        // 用 i / count 的比例插值：所有段的端点严格重合，不会因为累加产生缝隙
        for (int i = 0; i < count; i++) {
            Vec3 a = from.add(to.subtract(from).scale((double) i / count));
            Vec3 b = from.add(to.subtract(from).scale((double) (i + 1) / count));

            lines.add(LineSegment.straight(
                    a,
                    b,
                    width,
                    color,
                    UUID.randomUUID()
            ));
        }

        return lines;
    }

    /**
     * XZ 平面里垂直于 from -> to 的单位向量；两点重合时返回零向量。
     * 和 RoadNetwork 里的方向定义一致（+1 = 站在起点朝终点看的右手边）。
     */
    public static Vec3 perpendicular(Vec3 from, Vec3 to) {
        Vec3 direction = to.subtract(from);
        double horizontal = Math.sqrt(
                direction.x * direction.x + direction.z * direction.z
        );

        if (horizontal < POINT_EPSILON) {
            return Vec3.ZERO;
        }

        return new Vec3(-direction.z / horizontal, 0.0D, direction.x / horizontal);
    }
}
