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
 * 老存档里没有 curveX/Y/Z 时，读档会把它当成中点，也就是直线，向后兼容。
 */
public record LineSegment(
        Vec3 start,
        Vec3 end,
        Vec3 curve,
        float width,
        int color,
        UUID id
) {

    /** 控制点离中点小于这个距离就算直线（平方值） */
    private static final double STRAIGHT_EPSILON_SQR = 1.0E-4D;

    /** 估算弯道长度时切多少段；直线只取首尾两个点 */
    private static final int LENGTH_SAMPLES = 32;

    public LineSegment {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(curve, "curve");
        Objects.requireNonNull(id, "id");

        if (!Float.isFinite(width) || width <= 0) {
            throw new IllegalArgumentException("Width must be positive and finite");
        }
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
                id
        );
    }

    public Vec3 midpoint() {
        return start.add(end).scale(0.5D);
    }

    /** 是不是一条直线（控制点基本没离开中点） */
    public boolean isStraight() {
        return curve.distanceToSqr(midpoint()) <= STRAIGHT_EPSILON_SQR;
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
