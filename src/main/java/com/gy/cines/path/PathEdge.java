package com.gy.cines.path;

import com.gy.cines.data.LineSegment;

/**
 * 寻路图里的一条有向边。
 *
 * 边上带着它对应的那条道路，所以算完路之后可以沿真实曲线走，
 * 而不是只在节点之间拉直线。
 *
 * @param target  通向的节点下标
 * @param cost    这条边的代价（这条曲线的真实长度）
 * @param line    这条边对应的道路
 * @param forward true = 从线段的 start 走向 end，false = 反过来走
 */
public record PathEdge(int target, double cost, LineSegment line, boolean forward) {
}
