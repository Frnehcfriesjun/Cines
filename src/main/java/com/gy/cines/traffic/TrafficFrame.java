package com.gy.cines.traffic;

import java.util.List;

/**
 * 模拟线程算出来的一帧结果。
 *
 * 每帧整体替换（不可变），主线程要读就整个读走，不需要加锁。
 *
 * @param step           已经走了多少步
 * @param elapsedSeconds 模拟累计时间（秒）
 * @param vehicles       当前所有车辆
 */
public record TrafficFrame(
        long step,
        double elapsedSeconds,
        List<TrafficVehicle> vehicles
) {

    public static final TrafficFrame EMPTY = new TrafficFrame(0L, 0.0D, List.of());

    public TrafficFrame {
        vehicles = List.copyOf(vehicles);
    }

    /** 推进一帧时钟；模拟公式还没定，所以车辆原样带过去 */
    public TrafficFrame advance(double seconds) {
        return new TrafficFrame(step + 1L, elapsedSeconds + seconds, vehicles);
    }
}
