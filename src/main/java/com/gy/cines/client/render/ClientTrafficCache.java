package com.gy.cines.client.render;

import com.gy.cines.traffic.TrafficVehicle;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端保存的交通快照：车辆位置 + 模拟时钟。
 *
 * 服务端每 4 tick 发一次 {@code TrafficStatePayload}，这里按维度存下来；
 * 渲染线程只读，不参与模拟。退出世界时清空。
 *
 * 网络回调和渲染线程不一定是同一线程，所以这里每次整体替换一个不可变 Map，
 * 读的一方永远拿到一份完整的快照，不会读到改到一半的 HashMap。
 */
public final class ClientTrafficCache {

    /**
     * 一个维度的快照。
     *
     * @param simTime       收到的模拟时间（秒）
     * @param receivedNanos 收到时的本地时间，用来在两次包之间把时钟往前推
     * @param vehicles      车辆列表
     */
    public record Snapshot(
            double simTime,
            long receivedNanos,
            List<TrafficVehicle> vehicles
    ) {

        public Snapshot {
            vehicles = List.copyOf(vehicles);
        }
    }

    private static final Snapshot EMPTY = new Snapshot(0.0D, 0L, List.of());

    private static volatile Map<ResourceLocation, Snapshot> byDimension = Map.of();

    private ClientTrafficCache() {
    }

    public static void replace(
            ResourceLocation dimension,
            double simTime,
            List<TrafficVehicle> vehicles
    ) {
        Map<ResourceLocation, Snapshot> updated = new HashMap<>(byDimension);

        updated.put(dimension, new Snapshot(simTime, System.nanoTime(), vehicles));
        byDimension = Map.copyOf(updated);
    }

    /** 这个维度当前的快照；没有数据时是空快照 */
    public static Snapshot get(ResourceLocation dimension) {
        Snapshot snapshot = byDimension.get(dimension);

        return snapshot == null ? EMPTY : snapshot;
    }

    /**
     * 估算当前的模拟时间：在最后一个包的基础上加上本地流逝的时间。
     *
     * 信号灯用它算灯色，所以两次包之间灯也是连续变化的。
     */
    public static double simTime(ResourceLocation dimension) {
        Snapshot snapshot = get(dimension);

        if (snapshot.receivedNanos() == 0L) {
            return 0.0D;
        }

        double elapsed = (System.nanoTime() - snapshot.receivedNanos()) / 1.0E9D;

        return snapshot.simTime() + Math.max(0.0D, Math.min(elapsed, 1.0D));
    }

    public static void clear() {
        byDimension = Map.of();
    }
}
