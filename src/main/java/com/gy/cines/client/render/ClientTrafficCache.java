package com.gy.cines.client.render;

import com.gy.cines.traffic.PoiOccupancy;
import com.gy.cines.traffic.TrafficVehicle;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 客户端保存的交通快照：车辆位置、模拟时钟、各 POI 里的人数。
 *
 * 服务端每 4 tick 发一次 {@code TrafficStatePayload}，这里按维度存下来；
 * 渲染线程只读，不参与模拟。退出世界时清空。
 */
public final class ClientTrafficCache {

    /**
     * 一个维度的快照。
     *
     * @param simTime       收到的模拟时间（秒）
     * @param receivedNanos 收到时的本地时间，用来在两次包之间把时钟往前推
     * @param vehicles      在路上的车辆
     * @param occupancies   各 POI 里停着的人数
     */
    public record Snapshot(
            double simTime,
            long receivedNanos,
            List<TrafficVehicle> vehicles,
            List<PoiOccupancy> occupancies,
            double signalGreenSeconds,
            double signalYellowSeconds
    ) {

        public Snapshot {
            vehicles = List.copyOf(vehicles);
            occupancies = List.copyOf(occupancies);
        }

        /** 某个 POI 里有多少人；没有记录就是 0 */
        public int peopleAt(UUID poiId, ResourceLocation dimension) {
            int total = 0;

            for (PoiOccupancy occupancy : occupancies) {
                if (occupancy.dimension().equals(dimension) && occupancy.poiId().equals(poiId)) {
                    total += occupancy.count();
                }
            }

            return total;
        }
    }

    private static final Snapshot EMPTY = new Snapshot(
            0.0D, 0L, List.of(), List.of(), 10.0D, 2.0D
    );

    private static volatile Map<ResourceLocation, Snapshot> byDimension = Map.of();

    private ClientTrafficCache() {
    }

    public static void replace(
            ResourceLocation dimension,
            double simTime,
            List<TrafficVehicle> vehicles,
            List<PoiOccupancy> occupancies,
            double signalGreenSeconds,
            double signalYellowSeconds
    ) {
        Map<ResourceLocation, Snapshot> updated = new HashMap<>(byDimension);

        updated.put(dimension, new Snapshot(
                simTime,
                System.nanoTime(),
                vehicles,
                occupancies,
                signalGreenSeconds,
                signalYellowSeconds
        ));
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
