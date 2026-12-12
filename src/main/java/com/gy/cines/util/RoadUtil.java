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
 * 拖动出来的路是一条二次贝塞尔曲线：起点 -> 控制点 -> 终点。
 * - 单轴拖动（只走 x 或只走 z）时控制点放在中点，也就是直线；
 * - 斜着拖动时控制点放在折角上，得到一条平滑的弯，而不是两个 90° 直角。
 *   折角有两个（路线左右各一个），以前按哪个轴拖得多自动挑，
 *   现在由调用处传进来的 bendRight 决定，玩家按键就能换边。
 *
 * 长路会按 {@link #MAX_SEGMENT_LENGTH} 切成多段，切分用 de Casteljau 的
 * 子曲线公式，切完之后每一段的首尾和形状加起来仍然等于原来那条曲线。
 */
public final class RoadUtil {

    /**
     * 单条 LineSegment 的最大长度（格）。
     *
     * 现在一次拖拽只生成一条线段：节点越多，路口判定、寻路和渲染缓存都越碎，
     * 而渲染本来就是按弧长采样的，长曲线一样圆滑。只有极端长（上千格）的
     * 路才会被切开，避免单条曲线的数值精度变差。
     */
    public static final double MAX_SEGMENT_LENGTH = 256.0D;

    /** 每侧默认车道数（1 = 中间一条 + 两侧各一条，共 3 条） */
    public static final int DEFAULT_LANES_PER_SIDE = 1;

    /** 每侧车道数上限：再多了车道会宽得离谱，一次请求的线段数也容易超限 */
    public static final int MAX_LANES_PER_SIDE = 8;

    /**
     * 默认是否带中间那条车道。
     *
     * 带中间线时总数是 2n + 1（奇数）；关掉之后整组偏移半档，总数是 2n（偶数）。
     */
    public static final boolean DEFAULT_INCLUDE_CENTER_LINE = true;

    /** 两点距离小到这个值就当作同一个点，避免生成零长度的线段 */
    private static final double POINT_EPSILON = 1.0E-6D;

    /** 估算曲线长度时切多少段 */
    private static final int LENGTH_SAMPLES = 32;

    /** 拐点处 miter 最多伸到几倍间距，防止很尖的拐角把车道拉飞 */
    private static final double MAX_MITER = 3.0D;

    /** miter 的最小 cos 值，太尖就不再做延伸 */
    private static final double MIN_MITER_COS = 0.34D;

    private RoadUtil() {
    }

    /**
     * 一条二次贝塞尔的骨架。
     *
     * 单独拿出来是因为 “切段” 和 “平移出车道” 都要对同一组控制点做运算，
     * 直接存三个点是唯一不会产生歧义的表示。
     */
    public record Curve(Vec3 start, Vec3 control, Vec3 end) {

        /** 曲线上的点：t = 0 是起点，t = 1 是终点 */
        public Vec3 pointAt(double t) {
            double u = 1.0D - t;

            return start.scale(u * u)
                    .add(control.scale(2.0D * u * t))
                    .add(end.scale(t * t));
        }

        public LineSegment toSegment(float width, int color) {
            return new LineSegment(
                    start,
                    end,
                    control,
                    width,
                    color,
                    UUID.randomUUID()
            );
        }
    }

    /**
     * from -> to 的曲线骨架，端点取方块中心。
     *
     * @param bendRight true = 往行进方向的右手边弯，false = 往左手边弯
     *
     * 为什么端点要落在方块中心上？
     * 车道中线和玩家脚下的方块中心对齐时，3 格宽的路正好压在一排方块中间；
     * 落在格角上会横跨两排方块，看起来整体偏半格。
     * 另外车道是整条曲线沿法线平移出来的，端点对齐同一个网格，
     * 平移后各车道的起点 / 终点才对得齐，不会出现“车道漂了半格”。
     *
     * 两个点在同一格时返回 null（没有可画的东西）。
     */
    public static Curve curve(Vec3 from, Vec3 to, boolean bendRight) {
        return curveBetween(blockCenter(from), blockCenter(to), bendRight);
    }

    /**
     * 由两个已经确定的端点算控制点，不再吸附到整格角。
     *
     * 单条拖拽用这个：端点可能已经吸到路口节点或者已有道路的中线上，
     * 再吸附一次会把接缝推开，于是路口就断开了。
     *
     * 两个点重合时返回 null。
     *
     * 斜拖时有两个 “折角” 可以放控制点：先沿 x 走到终点再拐向 z，或者先沿 z 再拐向 x。
     * 这两个折角正好分在路线的两侧，所以 bendRight 直接决定用哪一个：
     * 以前按 |dx| / |dz| 谁大自动挑，玩家没法选；现在由按键决定。
     */
    public static Curve curveBetween(Vec3 start, Vec3 end, boolean bendRight) {
        return curveBetween(start, end, bendRight, null);
    }

    /**
     * 带 “起始切线” 的版本：从上一条路接出来的弯道，出发方向要顺着上一条路，
     * 而不是按两个端点的折角重新选边，否则路口会出现一个硬折角。
     *
     * @param startTangent 起点处想要的行进方向（水平分量有效）；null = 按折角规则选
     */
    public static Curve curveBetween(
            Vec3 start,
            Vec3 end,
            boolean bendRight,
            Vec3 startTangent
    ) {
        if (start.distanceTo(end) < POINT_EPSILON) {
            return null;
        }

        if (startTangent != null) {
            Vec3 direction = horizontalUnit(startTangent);

            if (direction != null) {
                double reach = Math.min(start.distanceTo(end) * 0.5D, 128.0D);

                return new Curve(start, start.add(direction.scale(reach)), end);
            }
        }

        Vec3 middle = start.add(end).scale(0.5D);

        double dx = end.x - start.x;
        double dz = end.z - start.z;

        // 单轴直线：控制点在中点上，画出来就是一条直路
        if (dx == 0.0D || dz == 0.0D) {
            return new Curve(start, middle, end);
        }

        Vec3 alongX = new Vec3(end.x, start.y, start.z);
        Vec3 alongZ = new Vec3(start.x, start.y, end.z);

        // 先看两个折角哪个在行进方向的右手边，再按 bendRight 选
        boolean alongXIsRight = alongX.subtract(middle).dot(perpendicular(start, end)) > 0.0D;
        Vec3 elbow = alongXIsRight == bendRight ? alongX : alongZ;

        return new Curve(start, elbow, end);
    }

    /**
     * 把点吸到方块中心（x / z 向下取整后 + 0.5，y 不变）。
     *
     * 道路中线压在方块中心上，而不是压在方块边上，否则整条路看起来偏半格。
     */
    public static Vec3 blockCenter(Vec3 point) {
        return new Vec3(
                Mth.floor(point.x) + 0.5D,
                point.y,
                Mth.floor(point.z) + 0.5D
        );
    }

    /**
     * 一条曲线道路：从 from 到 to，按 {@link #MAX_SEGMENT_LENGTH} 切成多段。
     *
     * 端点原样使用（不取整），这样单条拖拽吸到的路口节点不会因为取整而错开。
     *
     * @param bendRight true = 往右手边弯，false = 往左手边弯
     * @return 首尾相接的曲线段；两点重合时返回空列表
     */
    public static List<LineSegment> route(
            Vec3 from,
            Vec3 to,
            float width,
            int color,
            boolean bendRight
    ) {
        return route(from, to, width, color, bendRight, null);
    }

    /** 带起始切线的路线，用于 “从已有一条路顺着方向接弯道” */
    public static List<LineSegment> route(
            Vec3 from,
            Vec3 to,
            float width,
            int color,
            boolean bendRight,
            Vec3 startTangent
    ) {
        Curve base = curveBetween(from, to, bendRight, startTangent);

        if (base == null) {
            return List.of();
        }

        return segments(base, width, color);
    }

    /**
     * 直线模式：不管往哪个方向拖，都是一条直路（控制点放在中点）。
     * 曲线模式在斜拖时会拐弯，想画斜的直线就用这个。
     */
    public static List<LineSegment> straightRoute(
            Vec3 from,
            Vec3 to,
            float width,
            int color
    ) {
        if (from.distanceTo(to) < POINT_EPSILON) {
            return List.of();
        }

        return segments(new Curve(from, from.add(to).scale(0.5D), to), width, color);
    }

    private static List<LineSegment> segments(Curve base, float width, int color) {
        List<Curve> pieces = pieces(base);
        List<LineSegment> lines = new ArrayList<>(pieces.size());

        for (Curve piece : pieces) {
            lines.add(piece.toSegment(width, color));
        }

        return lines;
    }

    /**
     * 批量 / 车道：以 from -> to 的曲线为骨架，在两侧各生成 laneCount 条平行道路，
     * 每档间距 offset 格。
     *
     * includeCenterLine = true：加上中间那条，一共 laneCount * 2 + 1 条（奇数）。
     * 例如 laneCount = 1、offset = 2 时得到 -2、0、+2 三条。
     *
     * includeCenterLine = false：不放中间那条，整组偏移半档，一共 laneCount * 2 条（偶数）。
     * 例如 laneCount = 1、offset = 2 时得到 -1、+1 两条；laneCount = 2 时得到 -3、-1、+1、+3。
     *
     * 平移是以 “关节” 为单位做的：同一个拐点只算一次法线，左右两条车道共用同一个
     * 平移后的点，所以同一条车道相邻两段严丝合缝。如果每一小段各算各的法线，
     * 弯道处前后两段的偏移方向不同，车道就会断开。
     *
     * 关节处的法线取前后两段法线的角平分线，并按夹角往外推（miter），
     * 这样外弯侧的车道间距也能保持 offset 格。
     *
     * @param laneCount       每侧车道数，会被夹到 0 ~ {@link #MAX_LANES_PER_SIDE}
     * @param includeCenterLine 是否放中间那条；关掉就是偶数车道
     * @param bendRight       整组车道往行进方向的哪边弯
     * @return 按偏移量从小到大排列的线段（最负的一侧 → 最正的一侧）
     */
    public static List<LineSegment> lanes(
            Vec3 from,
            Vec3 to,
            float width,
            int color,
            int laneCount,
            double offset,
            boolean includeCenterLine,
            boolean bendRight
    ) {
        Curve base = curve(from, to, bendRight);

        if (base == null) {
            return List.of();
        }

        List<Curve> pieces = pieces(base);
        int count = pieces.size();
        int lanesPerSide = Mth.clamp(laneCount, 0, MAX_LANES_PER_SIDE);

        if (count == 0) {
            return List.of();
        }

        // 关节 = 第 0 段的起点，以及每一段的终点（= 下一段的起点）
        Vec3[] joints = new Vec3[count + 1];
        joints[0] = pieces.get(0).start();

        for (int i = 0; i < count; i++) {
            joints[i + 1] = pieces.get(i).end();
        }

        // 每一小段自己的水平法线
        Vec3[] pieceNormals = new Vec3[count];

        for (int i = 0; i < count; i++) {
            pieceNormals[i] = perpendicular(pieces.get(i).start(), pieces.get(i).end());
        }

        Vec3[] jointNormals = new Vec3[count + 1];
        double[] jointReach = new double[count + 1];

        for (int j = 0; j <= count; j++) {
            Vec3 previous = j > 0 ? pieceNormals[j - 1] : null;
            Vec3 next = j < count ? pieceNormals[j] : null;

            if (previous == null || next == null) {
                jointNormals[j] = previous == null ? next : previous;
                jointReach[j] = 1.0D;
                continue;
            }

            Vec3 bisector = bisect(previous, next);
            jointNormals[j] = bisector;

            double cos = bisector.dot(next);
            jointReach[j] = cos > MIN_MITER_COS
                    ? Math.min(1.0D / cos, MAX_MITER)
                    : 1.0D;
        }

        List<LineSegment> result = new ArrayList<>(
                count * (lanesPerSide * 2 + 1)
        );

        for (double distance : laneDistances(lanesPerSide, offset, includeCenterLine)) {
            for (int j = 0; j < count; j++) {
                Vec3 startDelta = jointNormals[j].scale(distance * jointReach[j]);
                Vec3 endDelta = jointNormals[j + 1].scale(distance * jointReach[j + 1]);

                // 控制点跟着两个端点的平均偏移走，弯道形状才不会和端点脱节
                Vec3 control = pieces.get(j).control()
                        .add(startDelta.add(endDelta).scale(0.5D));

                result.add(new LineSegment(
                        joints[j].add(startDelta),
                        joints[j + 1].add(endDelta),
                        control,
                        width,
                        color,
                        UUID.randomUUID()
                ));
            }
        }

        return result;
    }

    /**
     * 每条车道相对骨架的横向偏移量。
     *
     * 带中间线：-n·offset … 0 … +n·offset（2n + 1 条）；
     * 不带中间线：从 ±0.5·offset 开始，整组关于拖动线对称（2n 条）。
     */
    private static List<Double> laneDistances(
            int lanesPerSide,
            double offset,
            boolean includeCenterLine
    ) {
        List<Double> distances = new ArrayList<>(lanesPerSide * 2 + 1);

        if (includeCenterLine) {
            for (int i = -lanesPerSide; i <= lanesPerSide; i++) {
                distances.add(i * offset);
            }
        } else {
            for (int i = -lanesPerSide; i < lanesPerSide; i++) {
                distances.add((i + 0.5D) * offset);
            }
        }

        return distances;
    }

    /**
     * 按 {@link #MAX_SEGMENT_LENGTH} 把一条曲线切成首尾相接的子曲线。
     *
     * 切分点用 de Casteljau 的子曲线公式算，控制点一起跟着推，因此
     * 每一段都是真正的曲线段，而不是把弯道切成折线。
     */
    private static List<Curve> pieces(Curve base) {
        double length = length(base);

        if (length < POINT_EPSILON) {
            return List.of();
        }

        int count = Math.max(1, (int) Math.ceil(length / MAX_SEGMENT_LENGTH));
        List<Curve> pieces = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            // 用 i / count 的比例切：所有段的端点严格重合，不会因为累加产生缝隙
            pieces.add(subCurve(base, (double) i / count, (double) (i + 1) / count));
        }

        return pieces;
    }

    /**
     * 原曲线在 [t0, t1] 区间上的那一段，表示成一条新的二次贝塞尔。
     *
     * 端点直接取曲线上的点；控制点由导数推出来：
     * Q1 = Q0 + Δ * ((1 - t0) * (P1 - P0) + t0 * (P2 - P1))，
     * 其中 Δ = t1 - t0。t0 = 0、t1 = 1 时它正好退化回原来的控制点。
     */
    private static Curve subCurve(Curve base, double t0, double t1) {
        Vec3 p0 = base.start();
        Vec3 p1 = base.control();
        Vec3 p2 = base.end();

        Vec3 start = base.pointAt(t0);
        Vec3 end = base.pointAt(t1);

        double delta = t1 - t0;

        Vec3 control = start
                .add(p1.subtract(p0).scale((1.0D - t0) * delta))
                .add(p2.subtract(p1).scale(t0 * delta));

        return new Curve(start, control, end);
    }

    /** 曲线长度：采样成折线累加，用来决定切几段 */
    private static double length(Curve curve) {
        double total = 0.0D;
        Vec3 previous = curve.start();

        for (int i = 1; i <= LENGTH_SAMPLES; i++) {
            Vec3 next = curve.pointAt((double) i / LENGTH_SAMPLES);

            total += previous.distanceTo(next);
            previous = next;
        }

        return total;
    }

    /** 水平单位向量；长度太小时返回 null */
    private static Vec3 horizontalUnit(Vec3 vector) {
        double horizontal = Math.sqrt(vector.x * vector.x + vector.z * vector.z);

        if (horizontal < POINT_EPSILON) {
            return null;
        }

        return new Vec3(vector.x / horizontal, 0.0D, vector.z / horizontal);
    }

    /** 两个水平单位法线的角平分线；反向（180°）时退回第一个法线 */
    private static Vec3 bisect(Vec3 first, Vec3 second) {
        Vec3 sum = first.add(second);
        double length = Math.sqrt(sum.x * sum.x + sum.z * sum.z);

        return length < POINT_EPSILON
                ? first
                : new Vec3(sum.x / length, 0.0D, sum.z / length);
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
