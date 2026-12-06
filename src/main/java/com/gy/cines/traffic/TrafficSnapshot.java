package com.gy.cines.traffic;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * 某一维度道路数据的只读快照。
 *
 * 交通模拟跑在服务端自己的线程上，不能直接读 {@code CinesDataManager}
 * （那是主线程 / 存档数据，随时会被改）。所以主线程把当前状态复制成这个不可变快照，
 * 交给模拟线程慢慢用；主线程之后怎么改都不会影响它。
 *
 * @param dimension 维度
 * @param lines     这个维度的全部道路
 * @param pois      这个维度的全部 POI
 */
public record TrafficSnapshot(
        ResourceLocation dimension,
        List<LineSegment> lines,
        List<Poi> pois
) {

    public TrafficSnapshot {
        lines = List.copyOf(lines);
        pois = List.copyOf(pois);
    }
}
