package com.gy.cines.client.render;

import com.gy.cines.traffic.TrafficVehicle;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端保存的交通快照。
 *
 * 服务端每 4 tick 发一次 {@code TrafficStatePayload}，这里按维度存下来；
 * 渲染线程只读，不参与模拟。退出世界时清空。
 *
 * 网络回调和渲染线程不一定是同一线程，所以这里每次整体替换一个不可变 Map，
 * 读的一方永远拿到一份完整的快照，不会读到改到一半的 HashMap。
 */
public final class ClientTrafficCache {

    private static volatile Map<ResourceLocation, List<TrafficVehicle>> byDimension =
            Map.of();

    private ClientTrafficCache() {
    }

    public static void replace(
            ResourceLocation dimension,
            List<TrafficVehicle> vehicles
    ) {
        Map<ResourceLocation, List<TrafficVehicle>> updated = new HashMap<>(byDimension);

        updated.put(dimension, List.copyOf(vehicles));
        byDimension = Map.copyOf(updated);
    }

    /** 这个维度当前的车辆；没有数据时是空列表 */
    public static List<TrafficVehicle> get(ResourceLocation dimension) {
        List<TrafficVehicle> vehicles = byDimension.get(dimension);

        return vehicles == null ? List.of() : vehicles;
    }

    public static void clear() {
        byDimension = Map.of();
    }
}
