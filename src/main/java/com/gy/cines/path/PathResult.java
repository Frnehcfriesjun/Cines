package com.gy.cines.path;

import com.gy.cines.data.LineSegment;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次寻路的结果。
 *
 * @param found  是否找到了路径
 * @param nodes  按顺序排列的节点下标（含起点和终点）
 * @param edges  走过的那几条边，edges[i] 就是从 nodes[i] 到 nodes[i + 1] 的那一段
 * @param length 路径总长度（各段曲线的真实长度之和）
 */
public record PathResult(
        boolean found,
        List<Integer> nodes,
        List<PathEdge> edges,
        double length
) {

    /** 弯道每段采样多少个点；点太稀导航线会变成一段段折线，看着离开了路面 */
    private static final int CURVE_SAMPLES = 12;

    public static final PathResult UNREACHABLE =
            new PathResult(false, List.of(), List.of(), 0.0D);

    public PathResult {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    /**
     * 把结果展开成一条沿着真实道路几何的折线，方便渲染。
     *
     * 每一条边都按它自己的曲线采样（倒着走的边把 t 反过来），所以弯道上的点
     * 就落在弯道上，而不是在节点之间拉一根弦把角切掉。
     *
     * @param graph 用来取起点节点坐标；边本身已经带着自己的道路
     */
    public List<Vec3> points(PathGraph graph) {
        if (nodes.isEmpty() || edges.size() != nodes.size() - 1) {
            return List.of();
        }

        List<Vec3> points = new ArrayList<>();
        points.add(graph.position(nodes.get(0)));

        for (PathEdge edge : edges) {
            // 变道边不是在道路上走，直接把目标节点接上，不要沿某条曲线采样
            if (edge.laneChange()) {
                points.add(graph.position(edge.target()));
                continue;
            }

            LineSegment line = edge.line();
            int samples = line.isStraight() ? 1 : CURVE_SAMPLES;

            for (int i = 1; i <= samples; i++) {
                double t = (double) i / samples;

                points.add(line.pointAt(edge.forward() ? t : 1.0D - t));
            }
        }

        return List.copyOf(points);
    }
}
