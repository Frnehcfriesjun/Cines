package com.gy.cines.traffic;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/**
 * 模拟里的一辆车，也是发给客户端渲染用的形状。
 *
 * 位置每 4 tick 由服务端推给客户端一次；客户端只按这个快照画盒子，不参与模拟。
 *
 * @param id        车辆 ID（同时决定车身颜色）
 * @param dimension 所在维度
 * @param position  当前位置（世界坐标，就在路面曲线上）
 * @param speed     当前速度（方块 / 秒）
 * @param heading    朝向（弧度，绕 Y 轴；0 = +Z）
 * @param path       预测的前方路径（每 1.6 格一个点，只给调试轨迹用）
 */
public record TrafficVehicle(
        UUID id,
        ResourceLocation dimension,
        Vec3 position,
        double speed,
        double heading,
        int reason,
        int linkCount,
        List<Vec3> path
) {

    public TrafficVehicle {
        path = List.copyOf(path);
    }

    /** 车型：0 = 轿车，1 = 面包车 / SUV，2 = 货车。由 UUID 决定，客户端和服务端算出来一样 */
    public static final int TYPE_CAR = 0;
    public static final int TYPE_VAN = 1;
    public static final int TYPE_TRUCK = 2;

    /** 这辆车是什么车型；同一辆车永远一样 */
    /** 调试用：车此刻为什么停着（或为什么在走） */
    public static final int REASON_MOVING = 0;
    public static final int REASON_RED_LIGHT = 1;
    public static final int REASON_FOLLOW = 2;
    public static final int REASON_ENTRY_BLOCKED = 3;
    public static final int REASON_NODE_YIELD = 4;
    public static final int REASON_PARKED = 5;
    public static final int REASON_TURN = 6;
    public static final int REASON_STUCK = 7;

    public static String reasonLabel(int reason) {
        return switch (reason) {
            case REASON_RED_LIGHT -> "红灯";
            case REASON_FOLLOW -> "跟车";
            case REASON_ENTRY_BLOCKED -> "入口占用";
            case REASON_NODE_YIELD -> "路口让行";
            case REASON_PARKED -> "停靠";
            case REASON_TURN -> "转弯";
            case REASON_STUCK -> "卡住";
            default -> "";
        };
    }
    public static int typeOf(UUID id) {
        return Math.floorMod(id.hashCode(), 3);
    }
}
