package com.gy.cines.path;

/**
 * 寻路算法的接口。
 *
 * 先把这个接口定下来，之后要换 A*、加限速、单行道、红绿灯，都只换实现，
 * 导航界面和渲染不用跟着改。
 *
 * 实现必须是只读的：可以在客户端每帧 / 每次数据变化时随意调用。
 */
public interface Pathfinder {

    /**
     * 在图上找从 start 到 goal 的路径。
     *
     * @param graph 道路图
     * @param start 起点节点下标
     * @param goal  终点节点下标
     * @return 走不通时返回 {@link PathResult#UNREACHABLE}
     */
    PathResult findPath(PathGraph graph, int start, int goal);
}
