package com.gy.cines.path;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * 最基础的寻路实现：Dijkstra。
 *
 * 边权是线段长度（真实曲线长度），所以结果就是 “沿道路走的最短路线”。
 * 图很小（节点数 = 端点数，最多几千个），不需要更复杂的算法。
 *
 * 等以后有单行道 / 限速 / 红绿灯，可以再写一个实现，接口不用动。
 */
public final class DijkstraPathfinder implements Pathfinder {

    public static final DijkstraPathfinder INSTANCE = new DijkstraPathfinder();

    private DijkstraPathfinder() {
    }

    @Override
    public PathResult findPath(PathGraph graph, int start, int goal) {
        int count = graph.nodeCount();

        if (start < 0 || goal < 0 || start >= count || goal >= count) {
            return PathResult.UNREACHABLE;
        }

        double[] distance = new double[count];
        int[] previous = new int[count];
        PathEdge[] via = new PathEdge[count];
        boolean[] visited = new boolean[count];

        Arrays.fill(distance, Double.MAX_VALUE);
        Arrays.fill(previous, -1);
        distance[start] = 0.0D;

        PriorityQueue<Entry> queue = new PriorityQueue<>(
                Comparator.comparingDouble(Entry::distance)
        );
        queue.add(new Entry(start, 0.0D));

        while (!queue.isEmpty()) {
            Entry current = queue.poll();

            if (visited[current.node()]) {
                continue;
            }

            visited[current.node()] = true;

            if (current.node() == goal) {
                break;
            }

            for (PathEdge edge : graph.edges(current.node())) {
                if (visited[edge.target()]) {
                    continue;
                }

                double candidate = current.distance() + edge.cost();

                if (candidate < distance[edge.target()]) {
                    distance[edge.target()] = candidate;
                    previous[edge.target()] = current.node();
                    via[edge.target()] = edge;
                    queue.add(new Entry(edge.target(), candidate));
                }
            }
        }

        if (distance[goal] == Double.MAX_VALUE) {
            return PathResult.UNREACHABLE;
        }

        // 从终点往回走，再反转成起点 -> 终点的顺序。
        // 顺带把走过的边记下来，之后可以沿每条边自己的曲线展开路线。
        List<Integer> nodes = new ArrayList<>();
        List<PathEdge> edges = new ArrayList<>();

        for (int node = goal; node != -1; node = previous[node]) {
            nodes.add(node);

            if (via[node] != null) {
                edges.add(via[node]);
            }
        }

        java.util.Collections.reverse(nodes);
        java.util.Collections.reverse(edges);

        return new PathResult(true, nodes, edges, distance[goal]);
    }

    private record Entry(int node, double distance) {
    }
}
