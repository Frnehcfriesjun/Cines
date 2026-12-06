package com.gy.cines.traffic;

import com.gy.cines.data.LineSegment;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 路口信号灯。
 *
 * 不单独存数据：只要一个节点连了 3 条以上不同的路，它就是一个路口，自动有信号灯。
 * 来向按 90° 分成 4 组，南北 / 东西成对放行：0、2 组一起绿，然后是黄灯，
 * 再换 1、3 组绿，周期 {@value #CYCLE_SECONDS} 秒。
 *
 * 服务端放行和客户端画灯用的是同一个公式、同一个时间（模拟时间随车辆快照下发），
 * 所以看到的灯和车停不停是一致的。相位偏移由路口坐标哈希出来，每个路口错开一点，
 * 不会整张地图同时变灯。
 */
public final class TrafficSignals {

    /** 绿灯、黄灯时长（秒） */
    public static final double GREEN_SECONDS = 10.0D;
    public static final double YELLOW_SECONDS = 2.0D;

    /** 一整轮：两组各一次绿 + 黄 */
    public static final double CYCLE_SECONDS = 2.0D * (GREEN_SECONDS + YELLOW_SECONDS);

    /** 灯色 */
    public static final int RED = 0;
    public static final int YELLOW = 1;
    public static final int GREEN = 2;

    /** 红灯时停在离路口多远的地方（格），客户端画停止线也用这个值 */
    public static final double STOP_DISTANCE = 2.0D;

    /** 坐标量化：和 RoadNetwork / TrafficNetwork 一致 */
    private static final double QUANTIZE = 100.0D;

    private TrafficSignals() {
    }

    /**
     * 一个来向的信号灯。
     *
     * @param node          路口位置（画灯的位置）
     * @param approach      车辆“朝路口开”的方向（单位向量）
     * @param halfWidth     这个来向的停止线半长（格）
     * @param lateralOffset 车道中心相对道路中线的横向偏移（沿来向右手边为正）
     * @param roadColor     路面颜色，客户端用它挑停止线的深浅
     */
    public record Lamp(
            Vec3 node,
            Vec3 approach,
            float halfWidth,
            double lateralOffset,
            int roadColor
    ) {
    }

    /** 某个路口、某个来向在 {@code timeSeconds} 时的灯色（用默认配置） */
    public static int state(Vec3 node, Vec3 approach, double timeSeconds) {
        return state(node, approach, timeSeconds, SignalConfig.DEFAULT);
    }

    /**
     * 某个路口、某个来向在 {@code timeSeconds} 时的灯色（指定绿灯 / 黄灯时长）。
     *
     * 保留这个重载是给只关心时长的调用方 / 测试用的。
     */
    public static int state(
            Vec3 node,
            Vec3 approach,
            double timeSeconds,
            double greenSeconds,
            double yellowSeconds
    ) {
        return compute(node, approach, timeSeconds, greenSeconds, yellowSeconds, 0.0D, false);
    }

    /**
     * 某个路口、某个来向在 {@code timeSeconds} 时的灯色（用这个路口自己的配置）。
     *
     * 服务端放行和客户端画灯都用这一份配置，灯色和车辆停走始终一致。
     */
    public static int state(Vec3 node, Vec3 approach, double timeSeconds, SignalConfig config) {
        return compute(
                node,
                approach,
                timeSeconds,
                config.greenSeconds(),
                config.yellowSeconds(),
                config.offsetSeconds(),
                config.flipPhases()
        );
    }

    private static int compute(
            Vec3 node,
            Vec3 approach,
            double timeSeconds,
            double greenSeconds,
            double yellowSeconds,
            double phaseOffsetSeconds,
            boolean flipPhases
    ) {
        if (approach.lengthSqr() < 1.0E-8D) {
            return RED;
        }

        double green = Math.max(1.0D, greenSeconds);
        double yellow = Math.max(0.5D, yellowSeconds);
        double halfCycle = green + yellow;
        double phase = wrap(
                timeSeconds + offset(node) + phaseOffsetSeconds,
                2.0D * halfCycle
        );
        boolean firstHalf = phase < halfCycle;
        double inHalf = firstHalf ? phase : phase - halfCycle;

        int group = group(approach);

        // 第一轮放行 0、2 组（可以理解成南北），第二轮放行 1、3 组（东西）
        boolean evenGroup = group % 2 == 0;

        if (flipPhases) {
            evenGroup = !evenGroup;
        }

        boolean greenNow = firstHalf ? evenGroup : !evenGroup;

        if (!greenNow) {
            return RED;
        }

        return inHalf < green ? GREEN : YELLOW;
    }

    /**
     * 所有路口的信号灯。
     *
     * 每个能开进路口的来向给一个灯：双向道路两端都能进，单向道路只有终点能进。
     * 客户端按这份列表画，和 {@link #state} 配合就能显示当前灯色。
     */
    public static List<Lamp> lamps(List<LineSegment> lines) {
        Map<Long, Set<Integer>> groupsByNode = approachGroupsByNode(lines);

        List<Lamp> result = new ArrayList<>();

        for (LineSegment line : lines) {
            // 终止总能开进来；双向道路一条路拆成两条半幅车道，所以停止线只占半幅
            if (isIntersection(groupsByNode, line.end())) {
                Vec3 approach = tangent(line, 1.0D);

                if (approach.lengthSqr() > 1.0E-8D) {
                    result.add(new Lamp(
                            line.end(),
                            approach,
                            line.isOneWay() ? line.width() / 2.0F : line.width() / 4.0F,
                            line.isOneWay() ? 0.0D : line.width() * 0.25D,
                            line.color()
                    ));
                }
            }

            // 起点只有双向道路才开得进来
            if (!line.isOneWay() && isIntersection(groupsByNode, line.start())) {
                Vec3 approach = tangent(line, 0.0D).scale(-1.0D);

                if (approach.lengthSqr() > 1.0E-8D) {
                    result.add(new Lamp(
                            line.start(),
                            approach,
                            line.width() / 4.0F,
                            -line.width() * 0.25D,
                            line.color()
                    ));
                }
            }
        }

        return List.copyOf(result);
    }

    /**
     * 每个节点上“开进路口”的方向分组（0 ~ 3）。
     *
     * 和 {@link TrafficNetwork} 判定路口用的是同一套规则：3 个以上不同来向才算路口。
     * 这样多车道道路交叉、或者两条双向路十字相交时也会有红绿灯。
     */
    private static Map<Long, Set<Integer>> approachGroupsByNode(List<LineSegment> lines) {
        Map<Long, Set<Integer>> groupsByNode = new HashMap<>();

        for (LineSegment line : lines) {
            Vec3 endApproach = tangent(line, 1.0D);

            if (endApproach.lengthSqr() > 1.0E-8D) {
                groupsByNode
                        .computeIfAbsent(key(line.end()), ignored -> new HashSet<>())
                        .add(group(endApproach));
            }

            if (!line.isOneWay()) {
                Vec3 startApproach = tangent(line, 0.0D).scale(-1.0D);

                if (startApproach.lengthSqr() > 1.0E-8D) {
                    groupsByNode
                            .computeIfAbsent(key(line.start()), ignored -> new HashSet<>())
                            .add(group(startApproach));
                }
            }
        }

        return groupsByNode;
    }

    private static boolean isIntersection(Map<Long, Set<Integer>> groupsByNode, Vec3 node) {
        Set<Integer> groups = groupsByNode.get(key(node));

        return groups != null && groups.size() >= 3;
    }

    /** 曲线在 t 处沿 start -> end 方向的水平切线 */
    private static Vec3 tangent(LineSegment line, double t) {
        double before = Math.max(0.0D, t - 0.01D);
        double after = Math.min(1.0D, t + 0.01D);

        return TrafficNetwork.horizontalUnit(
                line.pointAt(after).subtract(line.pointAt(before))
        );
    }

    /** 来向分组：每 90° 一组，对向相差 2（所以成对放行） */
    private static int group(Vec3 approach) {
        double yaw = Math.atan2(approach.x, approach.z);
        int group = (int) Math.floor((yaw + Math.PI / 4.0D) / (Math.PI / 2.0D));

        return Math.floorMod(group, 4);
    }

    /** 每个路口固定的相位偏移（秒），让相邻路口不会同时变灯 */
    private static double offset(Vec3 node) {
        int hash = 31 * Double.hashCode(node.x) + 17 * Double.hashCode(node.z);

        return Math.floorMod(hash, (int) CYCLE_SECONDS);
    }

    private static double wrap(double value, double period) {
        double mod = value % period;

        return mod < 0.0D ? mod + period : mod;
    }

    private static long key(Vec3 position) {
        long x = Math.round(position.x * QUANTIZE);
        long y = Math.round(position.y * QUANTIZE);
        long z = Math.round(position.z * QUANTIZE);

        return (x * 73856093L) ^ (y * 19349663L) ^ (z * 83492791L);
    }
}
