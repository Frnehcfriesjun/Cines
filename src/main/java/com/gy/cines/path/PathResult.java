package com.gy.cines.path;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次寻路的结果。
 *
 * @param found  是否找到了路径
 * @param nodes  按顺序排列的节点下标（含起点和终点）
 * @param length 路径总长度
 */
public record PathResult(boolean found, List<Integer> nodes, double length) {

    public static final PathResult UNREACHABLE =
            new PathResult(false, List.of(), 0.0D);

    public PathResult {
        nodes = List.copyOf(nodes);
    }

    /** 把节点下标换成世界坐标，方便渲染 */
    public List<Vec3> points(PathGraph graph) {
        List<Vec3> points = new ArrayList<>(nodes.size());

        for (int node : nodes) {
            points.add(graph.position(node));
        }

        return List.copyOf(points);
    }
}
