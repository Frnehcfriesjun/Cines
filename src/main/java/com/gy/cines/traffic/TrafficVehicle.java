package com.gy.cines.traffic;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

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
 */
public record TrafficVehicle(
        UUID id,
        ResourceLocation dimension,
        Vec3 position,
        double speed,
        double heading
) {
}
