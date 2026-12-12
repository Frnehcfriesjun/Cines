package com.gy.cines.client;

import com.gy.cines.client.render.ClientJunctionCache;
import com.gy.cines.data.Junction;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.RoadJunctions;
import com.gy.cines.path.PathEdge;
import com.gy.cines.path.PathGraph;
import com.gy.cines.path.PathResult;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把寻路结果按“车道 + 路口走向”展开成导航折线。
 *
 * <p>{@link PathResult#points} 给的是每条道路的<strong>中线</strong>，所以导航线永远画在路中间，
 * 到了路口也是从一个中线点直接跳到另一个中线点。这里做两件事：</p>
 *
 * <ol>
 *   <li>按路口数据里的 {@link Junction#laneLinks()} 选一条车道，把点横向偏移到那条车道的中心；</li>
 *   <li>两段道路在路口（或拐角）相接时，用一条二次贝塞尔把偏移后的两个车道口连起来，
 *       导航线因此会顺着“转弯”走过去，而不是穿过路口中心。</li>
 * </ol>
 *
 * <p>laneLinks 为空表示“所有进口车道都能去所有出口车道”，这种情况下沿用上一条道路的车道号；
 * 有配置时优先找 {@code 来向:车道>去向:车道} 完全匹配的那条，其次找同来向的任意一条。</p>
 *
 * <p>这个类只读客户端缓存和道路几何，任何一步算不出来都退回中线结果，
 * 保证导航线不会因为数据不完整而消失。</p>
 */
public final class LaneGuidance {

    /** 数值求切线时的采样步长（曲线参数 t） */
    private static final double TANGENT_STEP = 0.02D;

    /** 直线段、弯道段、路口转弯弧各自的采样点数 */
    private static final int STRAIGHT_SAMPLES = 3;
    private static final int CURVE_SAMPLES = 12;
    private static final int TURN_SAMPLES = 8;

    /** 两个车道口离得比这还近就不用补转弯弧（同一条车道上直接相接） */
    private static final double TURN_MIN_DISTANCE = 0.05D;

    /** 来向方向匹配路口 arm 的最低点积：低于它说明这条边根本不在那个路口上 */
    private static final double ARM_MATCH_DOT = 0.5D;

    private LaneGuidance() {
    }

    /**
     * 算出带车道偏移和路口转弯的导航折线。
     *
     * @param result    寻路结果（节点顺序 + 每条边）
     * @param graph     用来取节点坐标
     * @param lines     当前维度的道路，用来还原路口 arm 的顺序
     * @param dimension 当前维度（查路口数据用）
     */
    public static List<Vec3> points(
            PathResult result,
            PathGraph graph,
            List<LineSegment> lines,
            ResourceLocation dimension
    ) {
        if (dimension == null) {
            return points(result, graph, lines, Map.of());
        }

        Map<String, Junction> data = new HashMap<>();

        for (String key : ClientJunctionCache.keys(dimension)) {
            Junction junction = ClientJunctionCache.get(dimension, key);

            if (junction != null) {
                data.put(key, junction);
            }
        }

        return points(result, graph, lines, data);
    }

    /**
     * 同 {@link #points(PathResult, PathGraph, List, ResourceLocation)}，但路口数据由调用方给，
     * 方便离线测试（不依赖客户端缓存）。
     *
     * @param data 路口数据，key 用 {@link Junction#keyOf(Vec3)}；可以为空
     */
    public static List<Vec3> points(
            PathResult result,
            PathGraph graph,
            List<LineSegment> lines,
            Map<String, Junction> data
    ) {
        List<PathEdge> edges = result.edges();

        if (edges.isEmpty() || result.nodes().isEmpty()) {
            return result.points(graph);
        }

        Map<String, RoadJunctions.Junction> shapes = new HashMap<>();

        for (RoadJunctions.Junction shape : RoadJunctions.find(lines)) {
            shapes.put(Junction.keyOf(shape.position()), shape);
        }

        List<Vec3> points = new ArrayList<>();
        points.add(graph.position(result.nodes().get(0)));

        // 当前正在走的车道号；-1 表示这一段还没选过
        int lane = 0;
        // 上一段结尾已经补过转弯弧，这一段要从停止线之后的第一个采样点开始
        int startSample = 0;
        // 转角处已经算好的下一段车道号
        int pendingLane = -1;

        for (int i = 0; i < edges.size(); i++) {
            PathEdge edge = edges.get(i);

            if (edge.laneChange()) {
                points.add(graph.position(edge.target()));
                startSample = 0;
                continue;
            }

            if (i > 0) {
                if (pendingLane >= 0) {
                    lane = pendingLane;
                    pendingLane = -1;
                } else {
                    Vec3 node = graph.position(result.nodes().get(i));
                    lane = resolveLane(
                            data.get(Junction.keyOf(node)),
                            shapes.get(Junction.keyOf(node)),
                            edges.get(i - 1),
                            edge,
                            lane
                    );
                }
            }

            LineSegment line = edge.line();
            int samples = line.isStraight() ? STRAIGHT_SAMPLES : CURVE_SAMPLES;

            // 下一段是另一条路时，这一段的结尾要停在路口停止线，而不是一路画到路口中心
            boolean turning = i + 1 < edges.size() && !edges.get(i + 1).laneChange();
            int lastSample = turning ? samples - 1 : samples;
            int firstSample = Math.max(i == 0 ? 1 : 0, Math.min(startSample, samples));

            for (int s = firstSample; s <= lastSample; s++) {
                points.add(lanePoint(line, edge.forward(), (double) s / samples, lane));
            }

            startSample = 0;

            if (!turning) {
                continue;
            }

            // 下一段是另一条路：从这条路的停止线拐到那条路的停止线
            PathEdge next = edges.get(i + 1);
            Vec3 node = graph.position(result.nodes().get(i + 1));
            int nextLane = resolveLane(
                    data.get(Junction.keyOf(node)),
                    shapes.get(Junction.keyOf(node)),
                    edge,
                    next,
                    lane
            );

            Vec3 inDirection = travelDirection(edge, 1.0D);
            Vec3 outDirection = travelDirection(next, 0.0D);

            double inStop = Math.min(line.stopDistance(), line.length() * 0.45D);
            double outStop = Math.min(next.line().stopDistance(), next.line().length() * 0.45D);

            Vec3 from = lanePoint(line, edge.forward(), 1.0D, lane)
                    .subtract(inDirection.scale(inStop));
            Vec3 to = lanePoint(next.line(), next.forward(), 0.0D, nextLane)
                    .add(outDirection.scale(outStop));

            if (to.distanceTo(from) <= TURN_MIN_DISTANCE) {
                pendingLane = nextLane;
                continue;
            }

            if (lastSample < samples || firstSample > 0) {
                points.add(from);
            }

            // 用三次贝塞尔：两端切线分别沿“来时方向”和“去时方向”，
            // 这样导航线在路口是顺着车行驶的轨迹拐过去的，而不是先横着跳一下。
            double handle = Math.max(from.distanceTo(to) * 0.55D, 0.5D);
            Vec3 control1 = from.add(inDirection.scale(handle));
            Vec3 control2 = to.subtract(outDirection.scale(handle));

            for (int k = 1; k <= TURN_SAMPLES; k++) {
                points.add(cubic(from, control1, control2, to, (double) k / TURN_SAMPLES));
            }

            int nextSamples = next.line().isStraight() ? STRAIGHT_SAMPLES : CURVE_SAMPLES;
            startSample = firstSamplePast(next.line(), next.forward(), outStop, nextSamples);
            pendingLane = nextLane;
        }

        return List.copyOf(points);
    }

    /**
     * 某条道路上、某条车道在 t 处的中心点。
     *
     * <p>偏移方向和 {@link com.gy.cines.traffic.TrafficNetwork.Lane} 保持一致：
     * 沿行驶方向的右手边为正；双行道只在自己半幅里排，单行道横跨整幅。</p>
     */
    private static Vec3 lanePoint(LineSegment line, boolean forward, double t, int lane) {
        double u = forward ? t : 1.0D - t;
        Vec3 point = line.pointAt(u);
        Vec3 tangent = tangent(line, u);

        if (tangent == null) {
            return point;
        }

        Vec3 travel = forward ? tangent : tangent.scale(-1.0D);
        Vec3 right = new Vec3(-travel.z, 0.0D, travel.x);

        if (right.lengthSqr() < 1.0E-7D) {
            return point;
        }

        return point.add(right.normalize().scale(laneOffset(line, lane)));
    }

    /** 车道中心相对道路中线的偏移；单行道横跨整幅，双行道负数侧是反向车道 */
    private static double laneOffset(LineSegment line, int lane) {
        int lanes = Math.max(1, line.lanesPerDirection());
        int index = Math.max(0, Math.min(lane, lanes - 1));
        double laneWidth = line.laneWidth();

        return line.isOneWay()
                ? -line.width() / 2.0D + (index + 0.5D) * laneWidth
                : (index + 0.5D) * laneWidth;
    }

    /** 曲线在参数 u 处的单位切线；退化时返回 null */
    private static Vec3 tangent(LineSegment line, double u) {
        double a = Math.max(0.0D, u - TANGENT_STEP);
        double b = Math.min(1.0D, u + TANGENT_STEP);
        Vec3 delta = line.pointAt(b).subtract(line.pointAt(a));

        return delta.lengthSqr() < 1.0E-7D ? null : delta.normalize();
    }

    /**
     * 从路口停止线之后开始采样：返回第一个离路口超过 {@code distance} 的采样序号。
     */
    private static int firstSamplePast(
            LineSegment line,
            boolean forward,
            double distance,
            int samples
    ) {
        double length = line.length();

        if (length <= 1.0E-6D) {
            return 0;
        }

        for (int s = 0; s <= samples; s++) {
            double along = (double) s / samples * length;

            if (along > distance + 1.0E-4D) {
                return s;
            }
        }

        return samples;
    }

    /** 这条边在参数 t 处的行驶方向（反向边要翻转切线） */
    private static Vec3 travelDirection(PathEdge edge, double t) {        LineSegment line = edge.line();
        double u = edge.forward() ? t : 1.0D - t;
        Vec3 tangent = tangent(line, u);

        if (tangent == null) {
            return Vec3.ZERO;
        }

        return edge.forward() ? tangent : tangent.scale(-1.0D);
    }

    /**
     * 按 laneLinks 决定下一段走哪条车道。
     *
     * <p>没有路口数据 / 没有配置时沿用当前车道号并夹到目标道路的车道数里；
     * 配置了就看有没有“这个来向的这个车道 → 那个去向”的精确项。</p>
     */
    private static int resolveLane(
            Junction data,
            RoadJunctions.Junction shape,
            PathEdge before,
            PathEdge next,
            int currentLane
    ) {
        int lanes = Math.max(1, next.line().lanesPerDirection());
        int fallback = Math.max(0, Math.min(currentLane, lanes - 1));

        if (shape == null || data == null || data.laneLinks().isEmpty()) {
            return fallback;
        }

        int fromArm = armIndex(shape, travelDirection(before, 1.0D).scale(-1.0D));
        int toArm = armIndex(shape, travelDirection(next, 0.0D));

        if (fromArm < 0 || toArm < 0) {
            return fallback;
        }

        int anything = -1;

        for (String link : data.laneLinks()) {
            int[] parsed = parseLink(link);

            if (parsed == null || parsed[0] != fromArm || parsed[2] != toArm) {
                continue;
            }

            if (parsed[1] == currentLane) {
                return Math.max(0, Math.min(parsed[3], lanes - 1));
            }

            if (anything < 0) {
                anything = parsed[3];
            }
        }

        return anything >= 0 ? Math.max(0, Math.min(anything, lanes - 1)) : fallback;
    }

    /** "来向:车道>去向:车道" → [fromArm, fromLane, toArm, toLane]；格式不对返回 null */
    private static int[] parseLink(String link) {
        if (link == null) {
            return null;
        }

        int arrow = link.indexOf('>');
        int firstColon = link.indexOf(':');

        if (arrow <= 0 || firstColon <= 0 || firstColon > arrow) {
            return null;
        }

        int secondColon = link.indexOf(':', arrow + 1);

        if (secondColon < 0) {
            return null;
        }

        try {
            return new int[]{
                    Integer.parseInt(link.substring(0, firstColon)),
                    Integer.parseInt(link.substring(firstColon + 1, arrow)),
                    Integer.parseInt(link.substring(arrow + 1, secondColon)),
                    Integer.parseInt(link.substring(secondColon + 1))
            };
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 路口里朝这个方向的那个来向下标；对不上返回 -1 */
    private static int armIndex(RoadJunctions.Junction shape, Vec3 outward) {
        int best = -1;
        double bestDot = ARM_MATCH_DOT;

        for (int i = 0; i < shape.arms().size(); i++) {
            double dot = shape.arms().get(i).outward().dot(outward);

            if (dot > bestDot) {
                bestDot = dot;
                best = i;
            }
        }

        return best;
    }

    /** 三次贝塞尔：两端切线分别沿进口 / 出口的行驶方向 */
    private static Vec3 cubic(Vec3 from, Vec3 control1, Vec3 control2, Vec3 to, double t) {
        double inv = 1.0D - t;
        double a = inv * inv * inv;
        double b = 3.0D * inv * inv * t;
        double c = 3.0D * inv * t * t;
        double d = t * t * t;

        return from.scale(a)
                .add(control1.scale(b))
                .add(control2.scale(c))
                .add(to.scale(d));
    }
}
