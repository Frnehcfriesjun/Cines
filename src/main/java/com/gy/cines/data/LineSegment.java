package com.gy.cines.data;

import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.UUID;

/**
 * 一条道路。
 *
 * 形状是二次贝塞尔曲线：start -> curve -> end。
 * curve 就是 “控制点”，决定路往哪边弯、弯多少：
 * - curve 在中点上 = 直线；
 * - 偏离中点越远 = 弯得越厉害。
 *
 * 为什么不直接存 “弯曲程度” 这个数字？
 * 因为控制点在世界坐标里，渲染、拾取、拆分都直接用它算，
 * 不用在每处都重新推导方向；而 “弯曲程度” 是相对值，
 * 一旦端点移动就得跟着换算，容易出错。
 *
 * direction 是行驶方向：双向（默认）两端都能走，单向只能从 start 走向 end。
 * laneChange 表示这条车道是否允许变道；寻路时只有两边都允许、且走向接近
 * （夹角小于 20°）的相邻车道之间才会连出变道的边（见 PathGraph）。
 *
 * 老存档里没有 curveX/Y/Z 时，读档会把它当成中点，也就是直线，向后兼容；
 * 没有方向 / 可变道字段时按默认值（双向、可变道）读入。
 */
public record LineSegment(
        Vec3 start,
        Vec3 end,
        Vec3 curve,
        float width,
        int color,
        Direction direction,
        boolean laneChange,
        UUID id,
        float speedLimit,
        int lanesPerDirection,
        double stopDistance
) {

    /** 控制点离中点小于这个距离就算直线（平方值） */
    private static final double STRAIGHT_EPSILON_SQR = 1.0E-4D;

    /** 估算弯道长度时切多少段；直线只取首尾两个点 */
    private static final int LENGTH_SAMPLES = 32;

    /** 没有方向字段的老数据按双向读入 */
    public static final Direction DEFAULT_DIRECTION = Direction.TWO_WAY;

    /** 没有可变道字段的老数据，以及新建道路的默认值 */
    public static final boolean DEFAULT_LANE_CHANGE = true;

    /** 0 = 不限速，车辆按自己的速度开；正数 = 这条路的限速（格 / 秒） */
    public static final float DEFAULT_SPEED_LIMIT = 0.0F;

    /** 限速上限（格 / 秒） */
    public static final float MAX_SPEED_LIMIT = 64.0F;

    /** 每个方向默认几条车道 */
    public static final int DEFAULT_LANES_PER_DIRECTION = 1;

    /** 每个方向最多几条车道 */
    public static final int MAX_LANES_PER_DIRECTION = 8;

    /** 停止线离路口中心的默认距离（格）：每条路可以单独调 */
    public static final double DEFAULT_STOP_DISTANCE = 2.0D;

    public static final double MIN_STOP_DISTANCE = 0.5D;
    public static final double MAX_STOP_DISTANCE = 12.0D;

    /**
     * 行驶方向。
     *
     * 方向看的是线段的 start（起点）和 end（终点）：单向道路只能从起点走向终点。
     * 用名字序列化，和 POI 类型一样，新增枚举值时老存档也能安全读入。
     */
    public enum Direction {
        TWO_WAY,
        ONE_WAY;

        /** 按名字找方向；读不出来时退成双向 */
        public static Direction byName(String name) {
            for (Direction direction : values()) {
                if (direction.name().equals(name)) {
                    return direction;
                }
            }

            return TWO_WAY;
        }
    }

    public LineSegment {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(curve, "curve");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(id, "id");

        if (!Float.isFinite(width) || width <= 0) {
            throw new IllegalArgumentException("Width must be positive and finite");
        }

        if (!Float.isFinite(speedLimit) || speedLimit < 0) {
            throw new IllegalArgumentException("Speed limit must be non negative and finite");
        }

        if (lanesPerDirection < 1 || lanesPerDirection > MAX_LANES_PER_DIRECTION) {
            throw new IllegalArgumentException("Lanes per direction must be 1.." + MAX_LANES_PER_DIRECTION);
        }

        if (!Double.isFinite(stopDistance)
                || stopDistance < MIN_STOP_DISTANCE
                || stopDistance > MAX_STOP_DISTANCE) {
            throw new IllegalArgumentException("Stop distance out of range");
        }
    }

    /** 带限速 / 车道数的老构造：停止线用默认值 */
    public LineSegment(
            Vec3 start,
            Vec3 end,
            Vec3 curve,
            float width,
            int color,
            Direction direction,
            boolean laneChange,
            UUID id,
            float speedLimit,
            int lanesPerDirection
    ) {
        this(
                start, end, curve, width, color, direction, laneChange, id,
                speedLimit, lanesPerDirection, DEFAULT_STOP_DISTANCE
        );
    }

    /** 不带车道数的老构造：每个方向 1 条车道 */
    public LineSegment(
            Vec3 start,
            Vec3 end,
            Vec3 curve,
            float width,
            int color,
            Direction direction,
            boolean laneChange,
            UUID id,
            float speedLimit
    ) {
        this(
                start, end, curve, width, color, direction, laneChange, id,
                speedLimit, DEFAULT_LANES_PER_DIRECTION, DEFAULT_STOP_DISTANCE
        );
    }

    /** 不带限速 / 车道数的老构造：默认不限速、每方向 1 条车道 */
    public LineSegment(
            Vec3 start,
            Vec3 end,
            Vec3 curve,
            float width,
            int color,
            Direction direction,
            boolean laneChange,
            UUID id
    ) {
        this(
                start, end, curve, width, color, direction, laneChange, id,
                DEFAULT_SPEED_LIMIT, DEFAULT_LANES_PER_DIRECTION, DEFAULT_STOP_DISTANCE
        );
    }

    /** 不带方向 / 可变道 / 限速 / 车道数的道路：按默认值创建 */
    public LineSegment(
            Vec3 start,
            Vec3 end,
            Vec3 curve,
            float width,
            int color,
            UUID id
    ) {
        this(
                start, end, curve, width, color,
                DEFAULT_DIRECTION, DEFAULT_LANE_CHANGE, id,
                DEFAULT_SPEED_LIMIT, DEFAULT_LANES_PER_DIRECTION, DEFAULT_STOP_DISTANCE
        );
    }

    /** 直线道路：控制点放在中点 */
    public static LineSegment straight(
            Vec3 start,
            Vec3 end,
            float width,
            int color,
            UUID id
    ) {
        return new LineSegment(
                start,
                end,
                start.add(end).scale(0.5D),
                width,
                color,
                DEFAULT_DIRECTION,
                DEFAULT_LANE_CHANGE,
                id,
                DEFAULT_SPEED_LIMIT,
                DEFAULT_LANES_PER_DIRECTION,
                DEFAULT_STOP_DISTANCE
        );
    }

    /** 这条路的限速（格 / 秒）；0 表示不限速 */
    public boolean hasSpeedLimit() {
        return speedLimit > 0.0F;
    }

    /** 每个方向实际分到的半幅宽度：双向路要除以 2，单向路整条都是一侧 */
    public float halfRoadWidth() {
        return isOneWay() ? width : width / 2.0F;
    }

    /** 一条车道有多宽：总宽 /（每方向车道数 × 方向数） */
    public float laneWidth() {
        int sides = isOneWay() ? 1 : 2;

        return width / (lanesPerDirection * sides);
    }

    public Vec3 midpoint() {
        return start.add(end).scale(0.5D);
    }

    /** 是不是一条直线（控制点基本没离开中点） */
    public boolean isStraight() {
        return curve.distanceToSqr(midpoint()) <= STRAIGHT_EPSILON_SQR;
    }

    /** 单向道路只能从起点走向终点 */
    public boolean isOneWay() {
        return direction == Direction.ONE_WAY;
    }

    /**
     * 曲线上的点：t = 0 是起点，t = 1 是终点，中间按二次贝塞尔插值。
     */
    public Vec3 pointAt(double t) {
        double u = 1.0D - t;

        return start.scale(u * u)
                .add(curve.scale(2.0D * u * t))
                .add(end.scale(t * t));
    }

    /**
     * 这条道路的真实长度。
     *
     * 弯道不能拿两端直线距离代替：同样的两个端点，弯得越厉害实际要走的路越长。
     * 寻路代价用它，玩家才会被带到真正近的那条路上，而不是看起来近的弯道。
     *
     * 用采样折线累加，32 段对 8 格以内的线段来说误差远小于 1%。
     */
    public double length() {
        if (isStraight()) {
            return start.distanceTo(end);
        }

        double total = 0.0D;
        Vec3 previous = start;

        for (int i = 1; i <= LENGTH_SAMPLES; i++) {
            Vec3 next = pointAt((double) i / LENGTH_SAMPLES);

            total += previous.distanceTo(next);
            previous = next;
        }

        return total;
    }
}
