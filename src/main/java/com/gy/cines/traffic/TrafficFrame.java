package com.gy.cines.traffic;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * 模拟线程算出来的一帧结果。
 *
 * 每帧整体替换（不可变），主线程要读就整个读走，不需要加锁。
 *
 * @param step        已经走了多少步
 * @param elapsedSeconds 模拟累计时间（秒）
 * @param vehicles    当前在路上跑的车辆（所有维度；停进 POI 的车不在里面）
 * @param occupancies 各 POI 里停着的人数
 */
public record TrafficFrame(
        long step,
        double elapsedSeconds,
        List<TrafficVehicle> vehicles,
        List<PoiOccupancy> occupancies
) {

    public static final TrafficFrame EMPTY =
            new TrafficFrame(0L, 0.0D, List.of(), List.of());

    public TrafficFrame {
        vehicles = List.copyOf(vehicles);
        occupancies = List.copyOf(occupancies);
    }

    /** 某一个维度的车辆；主线程按维度发给对应客户端时用 */
    public List<TrafficVehicle> vehiclesIn(ResourceLocation dimension) {
        List<TrafficVehicle> result = new ArrayList<>();

        for (TrafficVehicle vehicle : vehicles) {
            if (vehicle.dimension().equals(dimension)) {
                result.add(vehicle);
            }
        }

        return List.copyOf(result);
    }

    /** 某一个维度的 POI 人数 */
    public List<PoiOccupancy> occupanciesIn(ResourceLocation dimension) {
        List<PoiOccupancy> result = new ArrayList<>();

        for (PoiOccupancy occupancy : occupancies) {
            if (occupancy.dimension().equals(dimension)) {
                result.add(occupancy);
            }
        }

        return List.copyOf(result);
    }
}
