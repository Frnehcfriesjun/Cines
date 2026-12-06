package com.gy.cines.path;

import com.gy.cines.data.LineSegment;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 由道路线段构建的寻路图。
 *
 * 节点就是道路端点：坐标量化后相同的端点算同一个节点，
 * 和 {@link com.gy.cines.util.RoadNetwork} 用的判定一致。
 * 双向道路给两端各加一条边，单向道路只从 start 走向 end；
 * 每条边的代价是这条曲线的真实长度（采样累加），
 * 不是两端之间的直线距离 —— 弯道绕出去的那部分也要算进路程里。
 *
 * 边还记住自己对应哪条道路、朝哪个方向走，这样 {@link PathResult#points}
 * 能沿真实的贝塞尔曲线采样出路线，画出来的导航线才贴着路面。
 *
 * 除了沿路走的边，还会在符合条件的相邻车道之间加 “变道边”：
 * 两个端点离得足够近（默认车道间距 2 格）、两条路都允许变道、
 * 走向夹角小于 20° 时，玩家 / 交通导航就可以在这一段换到旁边那条车道。
 * 变道边只连端点，所以最多每段道路（8 格）换一次道，不会出现半路瞬移。
 *
 * 为什么每次都从线段重新构建？
 * 道路会被拖动、拆分、删除，单独维护一张节点表很容易和真实数据不同步；
 * 四千条线段重建一次是毫秒级的，按需构建更简单也更安全。
 *
 * 这个类只有几何和下标，不认识玩家、POI、方块，属于寻路的基础接口。
 */
public final class PathGraph {

    /** 坐标量化：×100 后取整，和 RoadNetwork 的节点去重规则保持一致 */
    private static final double QUANTIZE = 100.0D;

    /** 两条车道端点离这么近才可能变道（格）；默认车道间距是 2 格，留一点余量 */
    private static final double LANE_CHANGE_MAX_DISTANCE = 3.0D;

    /** 比这还近的端点分不出是两条车道，不连变道边 */
    private static final double LANE_CHANGE_MIN_DISTANCE = 0.05D;

    /** 同向判定：两条路走向夹角小于 20° */
    private static final double LANE_CHANGE_MIN_DOT =
            Math.cos(Math.toRadians(20.0D));

    private final List<Vec3> positions;
    private final List<List<PathEdge>> edges;

    private PathGraph(List<Vec3> positions, List<List<PathEdge>> edges) {
        this.positions = positions;
        this.edges = edges;
    }

    /** 一端：某个节点上的某条道路 */
    private record Endpoint(int node, Vec3 position, LineSegment line) {
    }

    /** 变道候选的空间分桶，避免所有端点两两比较（几千条路时那是几千万次） */
    private record Cell(int x, int y, int z) {

        static Cell of(Vec3 position) {
            return new Cell(
                    (int) Math.floor(position.x / LANE_CHANGE_MAX_DISTANCE),
                    (int) Math.floor(position.y / LANE_CHANGE_MAX_DISTANCE),
                    (int) Math.floor(position.z / LANE_CHANGE_MAX_DISTANCE)
            );
        }
    }

    /** 从当前维度的线段构建整张图；没有任何线段时是一张空图 */
    public static PathGraph fromLines(List<LineSegment> lines) {
        List<Vec3> positions = new ArrayList<>();
        List<List<PathEdge>> edges = new ArrayList<>();
        Map<PositionKey, Integer> index = new HashMap<>();
        List<Endpoint> endpoints = new ArrayList<>();

        for (LineSegment line : lines) {
            int start = indexOf(index, positions, edges, line.start());
            int end = indexOf(index, positions, edges, line.end());

            // 端点重合的线段没有可走的方向
            if (start == end) {
                continue;
            }

            // 用曲线长度当代价：弯道比看上去的直线距离更长
            double cost = line.length();

            edges.get(start).add(new PathEdge(end, cost, line, true, false));

            // 单向道路不反向连边，寻路自然就不会逆行
            if (!line.isOneWay()) {
                edges.get(end).add(new PathEdge(start, cost, line, false, false));
            }

            endpoints.add(new Endpoint(start, line.start(), line));
            endpoints.add(new Endpoint(end, line.end(), line));
        }

        addLaneChanges(endpoints, edges);

        return new PathGraph(positions, edges);
    }

    private static int indexOf(
            Map<PositionKey, Integer> index,
            List<Vec3> positions,
            List<List<PathEdge>> edges,
            Vec3 position
    ) {
        PositionKey key = PositionKey.of(position);
        Integer existing = index.get(key);

        if (existing != null) {
            return existing;
        }

        int created = positions.size();

        positions.add(position);
        edges.add(new ArrayList<>());
        index.put(key, created);

        return created;
    }

    /**
     * 给相邻、同向、都允许变道的车道之间加双向的变道边。
     *
     * 端点先按 3 格的空间网格分桶，只和同一个桶及相邻 26 个桶里的端点比较，
     * 复杂度接近线性；不这么做的话每帧重建图会比较吃力。
     */
    private static void addLaneChanges(
            List<Endpoint> endpoints,
            List<List<PathEdge>> edges
    ) {
        if (endpoints.size() < 2) {
            return;
        }

        Map<Cell, List<Integer>> buckets = new HashMap<>();

        for (int i = 0; i < endpoints.size(); i++) {
            buckets.computeIfAbsent(
                    Cell.of(endpoints.get(i).position()),
                    ignored -> new ArrayList<>()
            ).add(i);
        }

        // 同一对端点只处理一次，避免把变道边加两遍
        Set<Long> visited = new HashSet<>();

        for (int i = 0; i < endpoints.size(); i++) {
            Endpoint from = endpoints.get(i);

            if (!from.line().laneChange()) {
                continue;
            }

            Cell base = Cell.of(from.position());

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        List<Integer> bucket = buckets.get(
                                new Cell(base.x() + dx, base.y() + dy, base.z() + dz)
                        );

                        if (bucket == null) {
                            continue;
                        }

                        for (int j : bucket) {
                            if (j <= i) {
                                continue;
                            }

                            if (!isLaneChange(
                                    from,
                                    endpoints.get(j),
                                    visited,
                                    i,
                                    j
                            )) {
                                continue;
                            }

                            Endpoint to = endpoints.get(j);
                            double distance = from.position().distanceTo(to.position());

                            edges.get(from.node()).add(
                                    new PathEdge(to.node(), distance, to.line(), true, true)
                            );
                            edges.get(to.node()).add(
                                    new PathEdge(from.node(), distance, from.line(), true, true)
                            );
                        }
                    }
                }
            }
        }
    }

    private static boolean isLaneChange(
            Endpoint from,
            Endpoint to,
            Set<Long> visited,
            int i,
            int j
    ) {
        if (!to.line().laneChange()) {
            return false;
        }

        // 同一条道路自己首尾两个端点不算变道
        if (from.line().id().equals(to.line().id())) {
            return false;
        }

        if (from.node() == to.node()) {
            return false;
        }

        double distance = from.position().distanceTo(to.position());

        if (distance < LANE_CHANGE_MIN_DISTANCE
                || distance > LANE_CHANGE_MAX_DISTANCE) {
            return false;
        }

        if (!sameDirection(from.line(), to.line())) {
            return false;
        }

        return visited.add(pairKey(i, j));
    }

    /**
     * 两条车道是不是同向：线段的走向（start -> end）夹角小于 20°。
     *
     * 反过来走的车道不算同向：一条双向路两侧、各自单独画出来的 “对向车道”
     * 走向相差 180°，不能互相变道，否则会直接横穿到对面车流里。
     */
    private static boolean sameDirection(LineSegment first, LineSegment second) {
        Vec3 firstDirection = first.end().subtract(first.start());
        Vec3 secondDirection = second.end().subtract(second.start());
        double firstLength = firstDirection.length();
        double secondLength = secondDirection.length();

        if (firstLength < 1.0E-6D || secondLength < 1.0E-6D) {
            return false;
        }

        double dot = firstDirection.scale(1.0D / firstLength)
                .dot(secondDirection.scale(1.0D / secondLength));

        return dot >= LANE_CHANGE_MIN_DOT;
    }

    /** 无序端点对的 key，用来去重 */
    private static long pairKey(int i, int j) {
        return ((long) Math.min(i, j) << 32) | Math.max(i, j);
    }

    public int nodeCount() {
        return positions.size();
    }

    public Vec3 position(int node) {
        return positions.get(node);
    }

    public List<PathEdge> edges(int node) {
        return edges.get(node);
    }

    /** 离这个点最近的节点；图为空时返回 -1 */
    public int nearestNode(Vec3 point) {
        int best = -1;
        double bestDistance = Double.MAX_VALUE;

        for (int i = 0; i < positions.size(); i++) {
            double distance = positions.get(i).distanceTo(point);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }

        return best;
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
