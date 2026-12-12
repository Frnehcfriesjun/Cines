package com.gy.cines.traffic;

import com.gy.cines.data.LineSegment;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 交通模拟用的有向路网。
 *
 * 节点就是道路端点（坐标 ×100 取整后相同即同一节点，和 {@code RoadNetwork} 一致），
 * 边是“一条路 + 一个行驶方向”：双向道路两个方向各一条边，单向道路只有 start -> end。
 *
 * 车辆走到一条路的终点时，就在这里按走向挑下一条边。整个结构在模拟线程里构建，
 * 只读，不可变，所以不需要加锁。
 */
final class TrafficNetwork {

    /** 坐标量化：和 RoadNetwork 一样，差 0.01 以内算同一个节点 */
    /** 端点相距不到这个距离就算同一个节点（路口处多条路从同一点起笔） */
    private static final double NODE_MERGE_DISTANCE = 0.75D;

    private static final double QUANTIZE = 100.0D;

    /**
     * 一条有向边。
     *
     * 双向道路会被拆成两条单向车道（一条一个方向），各自向自己那一侧偏移
     * {@code lateralOffset}，所以一条车道永远不会同时跑两个方向的车。
     * 一条路每个方向可以有多条车道，用 {@code laneIndex} 区分。
     *
     * @param line          对应的道路
     * @param forward       true = 从 start 走向 end，false = 从 end 走向 start
     * @param from          出发节点下标
     * @param to            到达节点下标
     * @param lateralOffset 相对道路中线的横向偏移（沿 +t 方向右手边为正）
     * @param laneIndex     这个方向上的第几条车道（0 最靠中线）
     */
    record Lane(
            LineSegment line,
            boolean forward,
            int from,
            int to,
            double lateralOffset,
            int laneIndex
    ) {

        double length() {
            return Math.max(line.length(), 1.0E-4D);
        }

        /** 行驶进度 t（0 = 这条边的起点，1 = 终点）对应的世界坐标 */
        Vec3 pointAt(double t) {
            double u = clamp01(forward ? t : 1.0D - t);
            Vec3 point = line.pointAt(u);

            if (lateralOffset == 0.0D) {
                return point;
            }

            Vec3 tangent = tangent(u);

            if (tangent.lengthSqr() < 1.0E-7D) {
                return point;
            }

            // +t 方向的右手边
            Vec3 right = new Vec3(-tangent.z, 0.0D, tangent.x);

            return point.add(right.scale(lateralOffset));
        }

        /** t 处的水平朝向（单位向量）；竖直路段退化成零向量 */
        Vec3 directionAt(double t) {
            // 先把 t 换成曲线参数 u，注意 u 在反向车道上是递减的：
            // 车沿 t 增大方向前进时，曲线参数是往回走的，所以切线要再翻转一次
            Vec3 tangent = tangent(clamp01(forward ? t : 1.0D - t));

            return forward ? tangent : tangent.scale(-1.0D);
        }

        /** 曲线在参数 u 处沿 +u 方向的水平切线 */
        private Vec3 tangent(double u) {
            Vec3 derivative = line.curve().subtract(line.start())
                    .scale(2.0D * (1.0D - u))
                    .add(line.end().subtract(line.curve()).scale(2.0D * u));

            return horizontalUnit(derivative);
        }

        /** 反过来的同一条边（双向道路原地掉头）：换方向的同时换到另一侧车道 */
        Lane reversed() {
            return new Lane(line, !forward, to, from, -lateralOffset, laneIndex);
        }
    }

    private final List<Vec3> nodes;
    private final List<List<Lane>> outgoing;
    private final List<Lane> lanes;

    /** 这个节点是不是真正的路口（连了 3 条以上不同的路），信号灯只装在路口 */
    private final boolean[] intersections;

    private TrafficNetwork(
            List<Vec3> nodes,
            List<List<Lane>> outgoing,
            List<Lane> lanes,
            boolean[] intersections
    ) {
        this.nodes = nodes;
        this.outgoing = outgoing;
        this.lanes = lanes;
        this.intersections = intersections;
    }

    /** 从一批线段构建整张路网；每条线段最多贡献两条边 */
    static TrafficNetwork build(List<LineSegment> lines) {
        List<Vec3> nodes = new ArrayList<>();
        Map<PositionKey, Integer> index = new HashMap<>();
        List<Lane> lanes = new ArrayList<>(lines.size() * 2);

        for (LineSegment line : lines) {
            int from = nodeIndex(nodes, index, line.start());
            int to = nodeIndex(nodes, index, line.end());

            // 端点重合的线段没有可走的方向
            if (from == to) {
                continue;
            }

            // 一条道路按 “每方向车道数 × 车道宽度” 拆成若干单向车道：
            // 双向道路左右各占半幅，单向道路整条居中排列。
            int perDirection = line.lanesPerDirection();
            double laneWidth = line.laneWidth();

            if (line.isOneWay()) {
                double half = line.width() / 2.0D;

                for (int i = 0; i < perDirection; i++) {
                    lanes.add(new Lane(
                            line, true, from, to,
                            (i + 0.5D) * laneWidth - half,
                            i
                    ));
                }
            } else {
                for (int i = 0; i < perDirection; i++) {
                    double offset = (i + 0.5D) * laneWidth;

                    lanes.add(new Lane(line, true, from, to, offset, i));
                    lanes.add(new Lane(line, false, to, from, -offset, i));
                }
            }
        }

        List<List<Lane>> outgoing = new ArrayList<>(nodes.size());

        for (int i = 0; i < nodes.size(); i++) {
            outgoing.add(new ArrayList<>(2));
        }

        for (Lane lane : lanes) {
            outgoing.get(lane.from()).add(lane);
        }

        for (List<Lane> list : outgoing) {
            Collections.sort(list, (a, b) -> a.line().id().compareTo(b.line().id()));
        }

        List<List<Lane>> incoming = new ArrayList<>(nodes.size());

        for (int i = 0; i < nodes.size(); i++) {
            incoming.add(new ArrayList<>(2));
        }

        for (Lane lane : lanes) {
            incoming.get(lane.to()).add(lane);
        }

        // 节点上出现 3 个以上不同“来向”才算路口：
        // 普通直路 / 弯道只有 2 个来向，T 字和十字才有 3、4 个。
        boolean[] intersections = new boolean[nodes.size()];

        for (int i = 0; i < nodes.size(); i++) {
            java.util.Set<Integer> groups = new java.util.HashSet<>();

            for (Lane lane : incoming.get(i)) {
                Vec3 direction = lane.directionAt(0.99D);

                if (direction.lengthSqr() < 1.0E-8D) {
                    continue;
                }

                double yaw = Math.atan2(direction.x, direction.z);

                groups.add(Math.floorMod(
                        (int) Math.floor((yaw + Math.PI / 4.0D) / (Math.PI / 2.0D)),
                        4
                ));
            }

            intersections[i] = groups.size() >= 3;
        }

        return new TrafficNetwork(
                List.copyOf(nodes),
                List.copyOf(outgoing),
                List.copyOf(lanes),
                intersections
        );
    }

    private static int nodeIndex(
            List<Vec3> nodes,
            Map<PositionKey, Integer> index,
            Vec3 position
    ) {
        PositionKey key = PositionKey.of(position);
        Integer existing = index.get(key);

        if (existing != null) {
            return existing;
        }

        // 端点差几毫米就会得到不同的量化键，这里再做一次“就近合并”：
        // 同一条路的几条平行车道、几条从同一处起笔的短线，必须落到同一个节点上，
        // 否则车在路口永远换不了车道。
        double limit = NODE_MERGE_DISTANCE * NODE_MERGE_DISTANCE;

        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).distanceToSqr(position) <= limit) {
                index.put(key, i);
                return i;
            }
        }

        int created = nodes.size();

        nodes.add(position);
        index.put(key, created);

        return created;
    }

    /** 这个节点出发的所有边；节点越界时返回空列表 */
    List<Lane> outgoing(int node) {
        return node >= 0 && node < outgoing.size()
                ? outgoing.get(node)
                : List.of();
    }

    Vec3 node(int index) {
        return nodes.get(index);
    }

    /** 这个节点是不是路口（3 条以上不同的路交汇） */
    boolean isIntersection(int node) {
        return node >= 0 && node < intersections.length && intersections[node];
    }

    List<Vec3> nodes() {
        return nodes;
    }

    /** 所有有向边，用来随机挑一条生成车辆 */
    List<Lane> lanes() {
        return lanes;
    }

    /** 离这个点最近的节点；没有节点时返回 -1 */
    int nearestNode(Vec3 point) {
        int best = -1;
        double bestDistance = Double.MAX_VALUE;

        for (int i = 0; i < nodes.size(); i++) {
            double distance = nodes.get(i).distanceTo(point);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }

        return best;
    }

    /**
     * 从 {@code from} 到 {@code to} 的最短路线（按曲线长度），返回依次要走的车道。
     *
     * 不可达时返回空列表。每次生成“上班 / 回家”的车时算一次，规模在几千条路以内
     * （节点数万级）也只是毫秒级。
     */
    List<Lane> route(int from, int to) {
        if (from < 0 || to < 0 || from >= nodes.size() || to >= nodes.size() || from == to) {
            return List.of();
        }

        double[] best = new double[nodes.size()];
        Lane[] via = new Lane[nodes.size()];
        java.util.Arrays.fill(best, Double.MAX_VALUE);

        java.util.PriorityQueue<Step> queue = new java.util.PriorityQueue<>(
                java.util.Comparator.comparingDouble(Step::cost)
        );

        best[from] = 0.0D;
        queue.add(new Step(from, 0.0D));

        while (!queue.isEmpty()) {
            Step step = queue.poll();

            if (step.cost() > best[step.node()]) {
                continue;
            }

            if (step.node() == to) {
                break;
            }

            for (Lane lane : outgoing(step.node())) {
                double next = step.cost() + lane.length();

                if (next < best[lane.to()]) {
                    best[lane.to()] = next;
                    via[lane.to()] = lane;
                    queue.add(new Step(lane.to(), next));
                }
            }
        }

        if (via[to] == null) {
            return List.of();
        }

        java.util.LinkedList<Lane> path = new java.util.LinkedList<>();
        int node = to;

        while (node != from) {
            Lane lane = via[node];

            if (lane == null) {
                return List.of();
            }

            path.addFirst(lane);
            node = lane.from();
        }

        return List.copyOf(path);
    }

    /** Dijkstra 用的队列元素 */
    private record Step(int node, double cost) {
    }

    /** 路网总长（格）：双向道路算两遍，用来决定要生成多少辆车 */
    double totalLength() {
        double total = 0.0D;

        for (Lane lane : lanes) {
            total += lane.length();
        }

        return total;
    }

    static Vec3 horizontalUnit(Vec3 vector) {
        double horizontal = Math.sqrt(
                vector.x * vector.x + vector.z * vector.z
        );

        return horizontal < 1.0E-6D
                ? Vec3.ZERO
                : new Vec3(vector.x / horizontal, 0.0D, vector.z / horizontal);
    }

    private static double clamp01(double value) {
        return value < 0.0D ? 0.0D : (value > 1.0D ? 1.0D : value);
    }

    private record PositionKey(int x, int y, int z) {

        static PositionKey of(Vec3 position) {
            return new PositionKey(
                    (int) Math.round(position.x * QUANTIZE),
                    (int) Math.round(position.y * QUANTIZE),
                    (int) Math.round(position.z * QUANTIZE)
            );
        }
    }
}
