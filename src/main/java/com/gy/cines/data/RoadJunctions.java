package com.gy.cines.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.world.phys.Vec3;

/**
 * 从道路线段推导路口。
 *
 * <p>判据：一个节点上至少有 3 个互不相同的来向才算路口。来向有两个来源：
 * 端点正好落在节点上的路，以及从节点中间穿过去的路（画路时不一定会在路口断开），
 * 后者贡献来、回两个方向。同一条路两侧的末端本来就是相反方向，各算一个来向。</p>
 *
 * <p>“来向”统一约定成“从节点沿着这条路指向外”的水平单位向量，
 * 这样路口的方框、停止线、人行道都能直接用它定位。</p>
 */
public final class RoadJunctions {

    /** 端点重合的容差：0.01 格 */
    private static final double QUANTIZE = 100.0D;

    /** 端点相距小于这个距离就当同一个路口节点（米）。 */
    private static final double NODE_MERGE_DISTANCE = 0.25D;

    private static final double MIN_DIRECTION_SQR = 1.0E-7D;

    /**
     * 两个来向夹角小于约 12° 才合并成同一条来向。
     *
     * <p>合并只应该发生在 “批量铺出来的平行车道” 上（方向完全一致）；
     * 以前用 25° 会把以 20° 左右斜着汇入的两条路并成一条来向，
     * 路口因此不算路口、不画边框和停止线，看起来就是一道接缝。</p>
     */
    private static final double MERGE_COS = 0.978D;

    /** 路的采样密度：每 0.5 格一个采样点，弯曲的路也能判断“有没有经过这个节点” */
    private static final double PASS_THROUGH_STEP = 0.5D;

    /** 一个来向最多合并多少条并行车道（和道路面板的上限保持一致） */
    private static final int MAX_ARM_LANES = 16;

    /**
     * 一条来向：从节点指向路外的方向，以及这条路在该节点处的宽度 / 车道信息。
     *
     * <p>车道数和单双向是画路口内“车道到车道”的走向标要用的：
     * 每个来向有几条车道、每条车道在路面上的横向偏移都能从这条路推出来。
     * 停止线距离跟着道路走（每条路可以单独调），所以也带在这里。</p>
     */
    public record Arm(
            Vec3 outward,
            double width,
            int lanesPerDirection,
            boolean oneWay,
            double stopDistance,
            List<LineSegment> sources
    ) {
        public Arm(Vec3 outward, double width, int lanesPerDirection, boolean oneWay, double stopDistance) {
            this(outward, width, lanesPerDirection, oneWay, stopDistance, List.of());
        }
    }

    /** 一个路口：节点位置 + 所有互不相同的来向（按 90° 分箱去重） */
    public record Junction(Vec3 position, List<Arm> arms) {
    }

    private RoadJunctions() {
    }

    /** 两条路互相交叉的点（各自内部相交，采样后做线段求交，去重）。 */
    public static List<Vec3> crossingsBetween(LineSegment a, LineSegment b) {
        List<Vec3> hits = new ArrayList<>();
        int samples = 32;
        for (int i = 0; i < samples; i++) {
            Vec3 p0 = a.pointAt((double) i / samples);
            Vec3 p1 = a.pointAt((double) (i + 1) / samples);
            for (int j = 0; j < samples; j++) {
                Vec3 q0 = b.pointAt((double) j / samples);
                Vec3 q1 = b.pointAt((double) (j + 1) / samples);
                Vec3 hit = segmentCrossing(p0, p1, q0, q1);
                if (hit == null) {
                    continue;
                }
                boolean duplicate = false;
                for (Vec3 existing : hits) {
                    if (existing.distanceToSqr(hit) < 0.25D) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) {
                    hits.add(hit);
                }
            }
        }
        return hits;
    }

    private static Vec3 segmentCrossing(Vec3 p0, Vec3 p1, Vec3 q0, Vec3 q1) {
        double rx = p1.x - p0.x;
        double rz = p1.z - p0.z;
        double sx = q1.x - q0.x;
        double sz = q1.z - q0.z;
        double denom = rx * sz - rz * sx;
        if (Math.abs(denom) < 1.0E-9D) {
            return null;
        }
        double qpx = q0.x - p0.x;
        double qpz = q0.z - p0.z;
        double t = (qpx * sz - qpz * sx) / denom;
        double u = (qpx * rz - qpz * rx) / denom;
        if (t < 0.02D || t > 0.98D || u < 0.02D || u > 0.98D) {
            return null;
        }
        return new Vec3(p0.x + rx * t, p0.y + (p1.y - p0.y) * t, p0.z + rz * t);
    }

    public static List<Junction> find(List<LineSegment> lines) {
        Map<NodeKey, List<RoadEnd>> ends = new LinkedHashMap<>();

        for (LineSegment line : lines) {
            collectEnd(ends, line, line.start(), startOutward(line));
            collectEnd(ends, line, line.end(), endOutward(line));
        }

        List<Junction> junctions = new ArrayList<>();

        // 候选节点：所有道路端点，加上两条路互相交叉的点（画十字路口时经常是两条长线交叉）
        Map<NodeKey, Vec3> candidates = new LinkedHashMap<>();

        for (List<RoadEnd> group : ends.values()) {
            Vec3 position = group.get(0).position();
            candidates.putIfAbsent(NodeKey.of(position), position);
        }

        for (Vec3 crossing : crossings(lines)) {
            candidates.putIfAbsent(NodeKey.of(crossing), crossing);
        }

        for (Map.Entry<NodeKey, Vec3> candidate : candidates.entrySet()) {
            Vec3 position = candidate.getValue();
            Map<Integer, Arm> arms = new LinkedHashMap<>();

            for (RoadEnd end : ends.getOrDefault(candidate.getKey(), List.of())) {
                addArm(arms, end.outward(), end.line());
            }

            for (LineSegment line : lines) {
                Vec3 tangent = passingTangent(line, position);

                if (tangent == null) {
                    continue;
                }

                addArm(arms, tangent, line);
                addArm(arms, tangent.scale(-1.0D), line);
            }

            if (arms.size() >= 3) {
                junctions.add(new Junction(position, List.copyOf(arms.values())));
            }
        }

        return List.copyOf(junctions);
    }

    /** 拐角判定：两条路几乎顺着（偏差 5° 以内）时不需要补缝 */
    private static final double BEND_MIN_TURN_COS = Math.cos(Math.toRadians(5.0D));

    /**
     * 拐角：只有两个来向的节点。
     *
     * <p>两条角度不同的路在端点相接时不是路口（不画停止线 / 红绿灯），
     * 但两条路的边线各按自己的垂直方向收尾，会在拐角外侧留一个 V 形缺口，
     * 看起来就是一道接缝。渲染器用这块多边形把缺口补上。</p>
     *
     * <p>只有“真的拐了”的节点才算：两条路几乎一条直线（偏差 5° 以内）时不需要补。</p>
     */
    public static List<Junction> bends(List<LineSegment> lines) {
        Map<NodeKey, List<RoadEnd>> ends = new LinkedHashMap<>();

        for (LineSegment line : lines) {
            collectEnd(ends, line, line.start(), startOutward(line));
            collectEnd(ends, line, line.end(), endOutward(line));
        }

        List<Junction> bends = new ArrayList<>();

        for (Map.Entry<NodeKey, List<RoadEnd>> entry : ends.entrySet()) {
            Map<Integer, Arm> arms = new LinkedHashMap<>();

            for (RoadEnd end : entry.getValue()) {
                addArm(arms, end.outward(), end.line());
            }

            if (arms.size() != 2) {
                continue;
            }

            List<Arm> pair = new ArrayList<>(arms.values());
            double turn = pair.get(0).outward().dot(pair.get(1).outward());

            // 几乎一条直线时不需要补缝
            if (turn <= -BEND_MIN_TURN_COS) {
                continue;
            }

            bends.add(new Junction(entry.getValue().get(0).position(), List.copyOf(pair)));
        }

        return List.copyOf(bends);
    }
    /**
     * 两条路互相交叉的点。
     *
     * 用采样折线近似曲线，只对包围盒相交的线段做求交，路多了也不会太慢。
     */
    private static List<Vec3> crossings(List<LineSegment> lines) {
        List<Vec3> points = new ArrayList<>();
        Map<NodeKey, Boolean> seen = new LinkedHashMap<>();
        List<List<Vec3>> paths = new ArrayList<>();

        for (LineSegment line : lines) {
            int samples = Math.max(4, (int) Math.ceil(line.length() / PASS_THROUGH_STEP));
            List<Vec3> path = new ArrayList<>(samples + 1);

            for (int i = 0; i <= samples; i++) {
                path.add(line.pointAt(i / (double) samples));
            }

            paths.add(path);
        }

        for (int a = 0; a < paths.size(); a++) {
            for (int b = a + 1; b < paths.size(); b++) {
                List<Vec3> first = paths.get(a);
                List<Vec3> second = paths.get(b);

                for (int i = 0; i + 1 < first.size(); i++) {
                    for (int j = 0; j + 1 < second.size(); j++) {
                        Vec3 point = intersectXZ(first.get(i), first.get(i + 1), second.get(j), second.get(j + 1));

                        if (point != null && seen.putIfAbsent(
                                new NodeKey((int) Math.round(point.x * 2.0D), 0, (int) Math.round(point.z * 2.0D)),
                                Boolean.TRUE
                        ) == null) {
                            points.add(point);
                        }
                    }
                }
            }
        }

        return points;
    }

    private static Vec3 intersectXZ(Vec3 a1, Vec3 a2, Vec3 b1, Vec3 b2) {
        double rx = a2.x - a1.x;
        double rz = a2.z - a1.z;
        double sx = b2.x - b1.x;
        double sz = b2.z - b1.z;
        double denominator = rx * sz - rz * sx;

        if (Math.abs(denominator) < 1.0E-9D) {
            return null;
        }

        double qx = b1.x - a1.x;
        double qz = b1.z - a1.z;
        double t = (qx * sz - qz * sx) / denominator;
        double u = (qx * rz - qz * rx) / denominator;

        if (t < 0.0D || t > 1.0D || u < 0.0D || u > 1.0D) {
            return null;
        }

        return new Vec3(
                a1.x + t * rx,
                (a1.y + a2.y + b1.y + b2.y) / 4.0D,
                a1.z + t * rz
        );
    }

    /** 一条路的某个末端 */
    private record RoadEnd(Vec3 position, Vec3 outward, LineSegment line) {
    }

    private record NodeKey(int x, int y, int z) {

        static NodeKey of(Vec3 position) {
            return new NodeKey(
                    (int) Math.round(position.x * QUANTIZE),
                    (int) Math.round(position.y * QUANTIZE),
                    (int) Math.round(position.z * QUANTIZE)
            );
        }
    }

    private static void collectEnd(
            Map<NodeKey, List<RoadEnd>> ends,
            LineSegment line,
            Vec3 position,
            Vec3 outward
    ) {
        // 浮点误差会让“同一个路口”的几个端点差几毫米，量化键一落到边界上就成了两个节点，
        // 结果路口不生成、车也过不去。这里先按距离把这个端点并到已有的最近节点上。
        for (Map.Entry<NodeKey, List<RoadEnd>> entry : ends.entrySet()) {
            Vec3 existing = entry.getValue().get(0).position();

            if (existing.distanceToSqr(position) <= NODE_MERGE_DISTANCE * NODE_MERGE_DISTANCE) {
                entry.getValue().add(new RoadEnd(position, outward, line));
                return;
            }
        }

        ends.computeIfAbsent(NodeKey.of(position), key -> new ArrayList<>())
                .add(new RoadEnd(position, outward, line));
    }

    /**
     * 合并来向时，把新进来的路记到 sources 里。
     *
     * <p>客户端要根据“这条来向由哪几条 LineSegment 组成”来一次性调这些路的停止线距离
     * （批量铺出来的平行车道是多条独立的线，只改一条看起来就是“停止线不动”）。</p>
     */
    private static List<LineSegment> sourcesWith(Arm arm, LineSegment line) {
        List<LineSegment> sources = new ArrayList<>(arm.sources());

        if (!sources.contains(line)) {
            sources.add(line);
        }

        return List.copyOf(sources);
    }

    private static void addArm(Map<Integer, Arm> arms, Vec3 outward, LineSegment line) {
        Vec3 direction = horizontalUnit(outward);

        if (direction.lengthSqr() < MIN_DIRECTION_SQR) {
            return;
        }

        // 按夹角合并：同一条路的两个末端方向相反，各自成一条来向；
        // 斜着接进来的路和正交的路夹角够大，也会单独成为一条来向。
        Integer mergeInto = null;

        for (Map.Entry<Integer, Arm> entry : arms.entrySet()) {
            if (entry.getValue().outward().dot(direction) >= MERGE_COS) {
                mergeInto = entry.getKey();
                break;
            }
        }

        if (mergeInto == null) {
            arms.put(arms.size() + 1000, new Arm(
                    direction,
                    line.width(),
                    line.lanesPerDirection(),
                    line.isOneWay(),
                    line.stopDistance(),
                    List.of(line)
            ));
            return;
        }

        Arm existing = arms.get(mergeInto);

        // 同一来向上的并行车道是各自独立的 LineSegment：宽度要相加，
        // 路口白框边才会等于“车道宽 × 车道数”，而不是只取最宽的那一条。
        arms.put(mergeInto, new Arm(
                existing.outward(),
                existing.width() + line.width(),
                Math.min(MAX_ARM_LANES, existing.lanesPerDirection() + line.lanesPerDirection()),
                existing.oneWay() && line.isOneWay(),
                Math.max(existing.stopDistance(), line.stopDistance()),
                sourcesWith(existing, line)
        ));
    }

    /** 从路的起点指向路内的水平单位向量 */
    private static Vec3 startOutward(LineSegment line) {
        Vec3 direction = horizontalUnit(line.pointAt(0.02D).subtract(line.start()));

        return direction.lengthSqr() < MIN_DIRECTION_SQR
                ? horizontalUnit(line.end().subtract(line.start()))
                : direction;
    }

    /** 从路的终点指向路内的水平单位向量（即该节点朝路外的方向） */
    private static Vec3 endOutward(LineSegment line) {
        Vec3 direction = horizontalUnit(line.pointAt(0.98D).subtract(line.end()));

        return direction.lengthSqr() < MIN_DIRECTION_SQR
                ? horizontalUnit(line.start().subtract(line.end()))
                : direction;
    }

    /**
     * 如果 position 落在某条路的中间（不在它的两个端点附近），返回该处顺着路的水平切向，否则 null。
     */
    private static Vec3 passingTangent(LineSegment line, Vec3 position) {
        if (position.distanceToSqr(line.start()) < 0.4D * 0.4D
                || position.distanceToSqr(line.end()) < 0.4D * 0.4D) {
            return null;
        }

        int samples = Math.max(8, (int) Math.ceil(line.length() / PASS_THROUGH_STEP));
        double best = Double.MAX_VALUE;
        double bestT = -1.0D;

        for (int i = 0; i <= samples; i++) {
            double t = i / (double) samples;
            double distance = line.pointAt(t).distanceToSqr(position);

            if (distance < best) {
                best = distance;
                bestT = t;
            }
        }

        double reach = line.width() / 2.0D + 0.05D;

        if (best > reach * reach || bestT <= 0.0D || bestT >= 1.0D) {
            return null;
        }

        Vec3 before = line.pointAt(Math.max(0.0D, bestT - 0.02D));
        Vec3 after = line.pointAt(Math.min(1.0D, bestT + 0.02D));

        return horizontalUnit(after.subtract(before));
    }

    private static Vec3 horizontalUnit(Vec3 direction) {
        double horizontal = Math.sqrt(
                direction.x * direction.x + direction.z * direction.z
        );

        return horizontal < 1.0E-6D
                ? Vec3.ZERO
                : new Vec3(direction.x / horizontal, 0.0D, direction.z / horizontal);
    }
}
