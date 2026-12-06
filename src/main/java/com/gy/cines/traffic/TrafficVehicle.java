package com.gy.cines.traffic;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * 模拟里的一辆车。
 *
 * 现在只是把状态形状定下来：模拟公式还没写，所以还不会真的产生车辆。
 * 以后要加车道、跟车距离、速度这些，都往这个类型上加字段。
 *
 * @param id        车辆 ID
 * @param dimension 所在维度
 * @param position  当前位置（世界坐标）
 * @param speed     当前速度（方块 / 秒）
 * @param heading    朝向（弧度，绕 Y 轴）
 */
public record TrafficVehicle(
        UUID id,
        ResourceLocation dimension,
        Vec3 position,
        double speed,
        double heading
) {
}
