package com.gy.cines.path;

import com.gy.cines.data.LineSegment;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 由道路线段构建的寻路图。
 *
 * 节点就是道路端点：坐标量化后相同的端点算同一个节点，
 * 和 {@link com.gy.cines.util.RoadNetwork} 用的判定一致。
 * 每条线段给两端各加一条双向边，代价是这条曲线的真实长度（采样累加），
 * 不是两端之间的直线距离 —— 弯道绕出去的那部分也要算进路程里。
 *
 * 边还记住自己对应哪条道路、朝哪个方向走，这样 {@link PathResult#points}
 * 能沿真实的贝塞尔曲线采样出路线，画出来的导航线才贴着路面。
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

    private final List<Vec3> positions;
    private final List<List<PathEdge>> edges;

    private PathGraph(List<Vec3> positions, List<List<PathEdge>> edges) {
        this.positions = positions;
        this.edges = edges;
    }

    /** 从当前维度的线段构建整张图；没有任何线段时是一张空图 */
    public static PathGraph fromLines(List<LineSegment> lines) {
        List<Vec3> positions = new ArrayList<>();
        List<List<PathEdge>> edges = new ArrayList<>();
        Map<PositionKey, Integer> index = new HashMap<>();

        for (LineSegment line : lines) {
            int start = indexOf(index, positions, edges, line.start());
            int end = indexOf(index, positions, edges, line.end());

            // 端点重合的线段没有可走的方向
            if (start == end) {
                continue;
            }

            // 用曲线长度当代价：弯道比看上去的直线距离更长
            double cost = line.length();

            edges.get(start).add(new PathEdge(end, cost, line, true));
            edges.get(end).add(new PathEdge(start, cost, line, false));
        }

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
