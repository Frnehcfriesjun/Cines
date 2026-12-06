package com.gy.cines.traffic;

import java.util.List;

/**
 * 一次交给交通模拟的全部维度快照。
 *
 * 整个世界用一个对象整体替换，而不是逐维度增量更新：
 * 这样模拟线程每次读到的都是一份完整、自洽的数据，不需要加锁。
 */
public record TrafficWorld(List<TrafficSnapshot> dimensions) {

    public static final TrafficWorld EMPTY = new TrafficWorld(List.of());

    public TrafficWorld {
        dimensions = List.copyOf(dimensions);
    }
}
