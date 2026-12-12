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
 * 两个端点离得足够近、两条路都允许变道、走向夹角小于 20° 时，
 * 玩家 / 交通导航就可以在这一段换到旁边那条车道。
 * “足够近” 的距离跟着道路宽度走：两条路半宽之和再加 1 格余量，
 * 所以 7 格宽的大车道并排时中心相距 7 格也能变道，窄车道则不会连到远处。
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

    /**
     * 变道距离余量（格）：两条车道边缘刚好相接时再放宽这么多。
     * 默认宽度的两条路（各 2 格）中心相距 2 格，加上余量正好是原来的 3 格阈值。
     */
    private static final double LANE_CHANGE_MARGIN = 1.0D;

    /** 变道候选分桶格边长的下限；出现更宽的车道时会按最大宽度自动放大 */
    private static final double LANE_CHANGE_MIN_CELL = 3.0D;

    /** 比这还近的端点分不出是两条车道，不连变道边 */
    private static final double LANE_CHANGE_MIN_DISTANCE = 0.05D;

    /** 同向判定：两条路走向夹角小于 20° */
    private static final double LANE_CHANGE_MIN_DOT =
            Math.cos(Math.toRadians(20.0D));

    /** 锚点吸附到曲线上时每多少格采样一次 */
    private static final double ANCHOR_STEP = 0.25D;

    /** 吸附点离端点比这还近时直接复用端点节点，不再切新节点 */
    private static final double ANCHOR_MERGE_DISTANCE = 0.05D;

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

        static Cell of(Vec3 position, double size) {
            return new Cell(
                    (int) Math.floor(position.x / size),
                    (int) Math.floor(position.y / size),
                    (int) Math.floor(position.z / size)
            );
        }
    }

    /** 从当前维度的线段构建整张图；没有任何线段时是一张空图 */
    public static PathGraph fromLines(List<LineSegment> lines) {
        return fromLinesWithAnchors(lines, List.of());
    }

    /**
     * 带 “路边开口” 建图：把每个锚点吸附到最近的道路曲线上，并在那里加一个虚拟节点。
     *
     * 导航起终点用这个就不必先跳到最近的端点：人站在路中间时，路线从脚下那条路
     * 直接开始，而不是先拉一段回到节点；POI 在路边时同理。
     *
     * @param anchors 需要吸附的点，按顺序加在图末尾；吸附点重合于已有节点时直接复用
     */
    public static PathGraph fromLinesWithAnchors(List<LineSegment> lines, List<Vec3> anchors) {
        List<Vec3> positions = new ArrayList<>();
        List<List<PathEdge>> edges = new ArrayList<>();
        Map<PositionKey, Integer> index = new HashMap<>();
        List<Endpoint> endpoints = new ArrayList<>();
        List<int[]> lineNodes = new ArrayList<>(lines.size());

        for (LineSegment line : lines) {
            int start = indexOf(index, positions, edges, line.start());
            int end = indexOf(index, positions, edges, line.end());

            lineNodes.add(new int[]{start, end});
            endpoints.add(new Endpoint(start, line.start(), line));
            endpoints.add(new Endpoint(end, line.end(), line));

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
        }

        // 端点正好落在另一条路的中间时（放置时吸附到旧路曲线上，很常见的丁字接法），
        // 两条路在图上互不相连，路线会“无法到达”。这里把这种端点焊接到那条路上。
        weldEndpointsToCurves(lines, lineNodes, positions, edges);
        for (Vec3 anchor : anchors) {
            addAnchor(lines, lineNodes, positions, edges, anchor);
        }

        addLaneChanges(endpoints, edges);

        return new PathGraph(positions, edges);
    }

    /** 判定“端点落在路中间”的容差（格）：吸附时允许的误差范围内都算接上了 */
    private static final double WELD_DISTANCE = 0.6D;

    /** 焊接候选采样步长（格）：先粗采样定位，再细化 */
    private static final double WELD_STEP = 0.5D;

    /**
     * 把落在别的路中间的端点焊到那条路上。
     *
     * <p>用户画丁字路口时，新路的起点常常正好吸在旧路的中线上，那个点并不是旧路的端点。
     * 寻路图只认端点坐标，于是两条路各走各的，导航永远“无法到达”。</p>
     *
     * <p>焊接不是改数据，只是在图上补几条边：端点可以驶上那条路（沿曲线往两端走），
     * 也可以从那条路拐进来。单向路只补顺行的方向，和沿路走的规则一致。</p>
     */
    private static void weldEndpointsToCurves(
            List<LineSegment> lines,
            List<int[]> lineNodes,
            List<Vec3> positions,
            List<List<PathEdge>> edges
    ) {
        if (lines.isEmpty()) {
            return;
        }

        // 采样点按 1 格分桶，端点只在附近 27 个桶里找候选
        Map<Cell, List<Integer>> buckets = new HashMap<>();

        for (int i = 0; i < lines.size(); i++) {
            LineSegment line = lines.get(i);

            if (lineNodes.get(i)[0] == lineNodes.get(i)[1]) {
                continue;
            }

            int samples = Math.max(4, (int) Math.ceil(line.length() / WELD_STEP));

            for (int s = 0; s <= samples; s++) {
                Vec3 point = line.pointAt((double) s / samples);
                buckets.computeIfAbsent(
                        Cell.of(point, 1.0D),
                        ignored -> new ArrayList<>()
                ).add(i);
            }
        }

        if (buckets.isEmpty()) {
            return;
        }

        for (int node = 0; node < positions.size(); node++) {
            Vec3 position = positions.get(node);
            Cell base = Cell.of(position, 1.0D);
            double bestDistance = WELD_DISTANCE;
            int bestLine = -1;
            double bestT = -1.0D;

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        List<Integer> bucket = buckets.get(
                                new Cell(base.x() + dx, base.y() + dy, base.z() + dz)
                        );

                        if (bucket == null) {
                            continue;
                        }

                        for (int lineIndex : bucket) {
                            int[] nodes = lineNodes.get(lineIndex);

                            // 自己就是这条路的端点：不用焊
                            if (nodes[0] == node || nodes[1] == node) {
                                continue;
                            }

                            LineSegment line = lines.get(lineIndex);
                            double t = closestFraction(line, position);
                            double distance = line.pointAt(t).distanceTo(position);

                            if (distance < bestDistance) {
                                bestDistance = distance;
                                bestLine = lineIndex;
                                bestT = t;
                            }
                        }
                    }
                }
            }

            if (bestLine < 0) {
                continue;
            }

            LineSegment line = lines.get(bestLine);
            int[] nodes = lineNodes.get(bestLine);

            if (nodes[0] == nodes[1] || bestT <= 0.02D || bestT >= 0.98D) {
                continue;
            }

            double length = line.length();
            double lateral = bestDistance;
            double toStart = lateral + bestT * length;
            double toEnd = lateral + (1.0D - bestT) * length;

            // 端点驶上这条路：往前 / 往后（单向路只能顺行）
            edges.get(node).add(new PathEdge(nodes[1], toEnd, line, true, false));

            if (!line.isOneWay()) {
                edges.get(node).add(new PathEdge(nodes[0], toStart, line, false, false));
            }

            // 从这条路上拐进端点：走到端点也算离开主路
            edges.get(nodes[0]).add(new PathEdge(node, toStart, line, true, false));

            if (!line.isOneWay()) {
                edges.get(nodes[1]).add(new PathEdge(node, toEnd, line, false, false));
            }
        }
    }

    /** 节点在曲线上的参数：粗采样后三分搜索细化，返回 0..1 */
    private static double closestFraction(LineSegment line, Vec3 position) {
        int samples = Math.max(8, (int) Math.ceil(line.length() / WELD_STEP));
        double bestT = 0.0D;
        double bestDistance = Double.MAX_VALUE;

        for (int s = 0; s <= samples; s++) {
            double t = (double) s / samples;
            double distance = line.pointAt(t).distanceToSqr(position);

            if (distance < bestDistance) {
                bestDistance = distance;
                bestT = t;
            }
        }

        double left = Math.max(0.0D, bestT - 1.0D / samples);
        double right = Math.min(1.0D, bestT + 1.0D / samples);

        for (int iteration = 0; iteration < 24; iteration++) {
            double third = (right - left) / 3.0D;
            double a = left + third;
            double b = right - third;

            if (line.pointAt(a).distanceToSqr(position) < line.pointAt(b).distanceToSqr(position)) {
                right = b;
            } else {
                left = a;
            }
        }

        return (left + right) / 2.0D;
    }
    /** 把一个锚点接到离它最近的那条路上，作为图里的一个新节点 */
    private static void addAnchor(
            List<LineSegment> lines,
            List<int[]> lineNodes,
            List<Vec3> positions,
            List<List<PathEdge>> edges,
            Vec3 anchor
    ) {
        LineSegment bestLine = null;
        int bestStart = -1;
        int bestEnd = -1;
        double bestT = 0.0D;
        double bestDistance = Double.MAX_VALUE;
        double bestLength = 1.0D;

        for (int i = 0; i < lines.size(); i++) {
            LineSegment line = lines.get(i);
            int[] nodes = lineNodes.get(i);

            if (nodes[0] == nodes[1]) {
                continue;
            }

            int samples = Math.max(4, (int) Math.ceil(line.length() / ANCHOR_STEP));

            for (int s = 0; s <= samples; s++) {
                double t = (double) s / samples;
                double distance = line.pointAt(t).distanceToSqr(anchor);

                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestLine = line;
                    bestStart = nodes[0];
                    bestEnd = nodes[1];
                    bestT = t;
                }
            }
        }

        if (bestLine == null) {
            return;
        }

        double length = bestLine.length();

        // 吸附点几乎就在端点上：不要再切一个重复节点出来
        if (length <= 0.0D) {
            return;
        }

        // 吸附点几乎就在端点上：复用端点坐标，但必须补上连接边，
        // 否则这个锚点是一个孤立节点，导航永远“无法到达”
        if (bestT * length < ANCHOR_MERGE_DISTANCE) {
            int anchorNode = positions.size();
            positions.add(positions.get(bestStart));
            edges.add(new ArrayList<>());
            edges.get(anchorNode).add(new PathEdge(bestStart, 0.0D, bestLine, true, false));
            edges.get(bestStart).add(new PathEdge(anchorNode, 0.0D, bestLine, true, false));
            return;
        }

        if ((1.0D - bestT) * length < ANCHOR_MERGE_DISTANCE) {
            int anchorNode = positions.size();
            positions.add(positions.get(bestEnd));
            edges.add(new ArrayList<>());
            edges.get(anchorNode).add(new PathEdge(bestEnd, 0.0D, bestLine, true, false));
            edges.get(bestEnd).add(new PathEdge(anchorNode, 0.0D, bestLine, true, false));
            return;
        }

        int node = positions.size();
        positions.add(bestLine.pointAt(bestT));
        edges.add(new ArrayList<>());

        double toStart = bestT * length;
        double toEnd = (1.0D - bestT) * length;

        // 从吸附点往前走：单向 / 双向都能走到 end
        edges.get(node).add(new PathEdge(bestEnd, toEnd, bestLine, true, false));

        // 从吸附点往回走：只有双向路允许
        if (!bestLine.isOneWay()) {
            edges.get(node).add(new PathEdge(bestStart, toStart, bestLine, false, false));
        }

        // 从端点走到吸附点：起点方向总能过来；终点方向只有双向路能掉头过来
        edges.get(bestStart).add(new PathEdge(node, toStart, bestLine, true, false));

        if (!bestLine.isOneWay()) {
            edges.get(bestEnd).add(new PathEdge(node, toEnd, bestLine, false, false));
        }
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

        // 桶要装得下最宽的一对车道：阈值最大是 最大宽度 + 余量
        double bucketSize = bucketSize(endpoints);
        Map<Cell, List<Integer>> buckets = new HashMap<>();

        for (int i = 0; i < endpoints.size(); i++) {
            buckets.computeIfAbsent(
                    Cell.of(endpoints.get(i).position(), bucketSize),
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

            Cell base = Cell.of(from.position(), bucketSize);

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
                || distance > laneChangeDistance(from.line(), to.line())) {
            return false;
        }

        if (!sameDirection(from.line(), to.line())) {
            return false;
        }

        return visited.add(pairKey(i, j));
    }

    /**
     * 两条车道最多离多远还能变道：两条路半宽之和，再加 1 格余量。
     *
     * 宽度一样的两条车道并排、边缘贴在一起时，中心距离正好是宽度，
     * 所以 7 格宽的大车道中心离 7 格也能换道；窄车道不会把很远的路连进来。
     */
    private static double laneChangeDistance(LineSegment first, LineSegment second) {
        return (first.width() + second.width()) / 2.0D + LANE_CHANGE_MARGIN;
    }

    /** 空间分桶的格边长：按最宽的车道放大，保证阈值内的端点在相邻桶里 */
    private static double bucketSize(List<Endpoint> endpoints) {
        double maxWidth = 0.0D;

        for (Endpoint endpoint : endpoints) {
            maxWidth = Math.max(maxWidth, endpoint.line().width());
        }

        return Math.max(LANE_CHANGE_MIN_CELL, maxWidth + LANE_CHANGE_MARGIN);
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
