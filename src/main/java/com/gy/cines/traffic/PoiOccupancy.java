package com.gy.cines.traffic;

import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * 某个 POI 里当前有多少人（停在里面的车）。
 *
 * 居民开车到达 POI 后会“停进去”，车在停靠期间不渲染，但人数要显示在 POI 标签上，
 * 所以由服务端算好、随交通快照一起下发。
 *
 * @param dimension 维度
 * @param poiId     POI ID
 * @param count     里面的人数
 */
public record PoiOccupancy(
        ResourceLocation dimension,
        UUID poiId,
        int count
) {
}
