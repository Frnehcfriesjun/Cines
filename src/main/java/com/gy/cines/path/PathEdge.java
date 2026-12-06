package com.gy.cines.path;

/**
 * 寻路图里的一条有向边。
 *
 * @param target 通向的节点下标
 * @param cost   这条边的代价（目前是线段长度）
 */
public record PathEdge(int target, double cost) {
}
