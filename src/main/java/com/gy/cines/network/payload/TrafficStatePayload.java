package com.gy.cines.network.payload;

import com.gy.cines.traffic.TrafficVehicle;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务端把交通模拟的状态推给客户端：车辆位置 + 模拟时钟。
 *
 * 车辆只在服务端模拟（{@code TrafficSimulation} 线程），客户端拿到的是一帧快照，
 * 只负责画，不参与计算。每 4 tick 发一次（5Hz），够顺滑，也不至于把带宽吃满。
 *
 * 模拟时钟是给路口信号灯用的：客户端用同一个公式算灯色，看到的绿灯 / 红灯
 * 才和服务端放行一致。
 *
 * @param dimension 这一批数据属于哪个维度
 * @param simTime   模拟已经跑了多少秒
 * @param vehicles  车辆列表（位置、速度、朝向）
 */
public record TrafficStatePayload(
        ResourceLocation dimension,
        double simTime,
        List<TrafficVehicle> vehicles
) implements CustomPacketPayload {

    public static final Type<TrafficStatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "traffic_state"
            ));

    public TrafficStatePayload {
        vehicles = List.copyOf(vehicles);
    }

    private static final StreamCodec<ByteBuf, TrafficVehicle> VEHICLE_CODEC =
            StreamCodec.of(
                    (buffer, vehicle) -> {
                        UUIDUtil.STREAM_CODEC.encode(buffer, vehicle.id());
                        ResourceLocation.STREAM_CODEC.encode(buffer, vehicle.dimension());
                        FullSyncPayload.VEC3_CODEC.encode(buffer, vehicle.position());
                        ByteBufCodecs.DOUBLE.encode(buffer, vehicle.speed());
                        ByteBufCodecs.DOUBLE.encode(buffer, vehicle.heading());
                    },
                    buffer -> new TrafficVehicle(
                            // 参数从左到右求值，顺序和上面写出的顺序一致
                            UUIDUtil.STREAM_CODEC.decode(buffer),
                            ResourceLocation.STREAM_CODEC.decode(buffer),
                            FullSyncPayload.VEC3_CODEC.decode(buffer),
                            ByteBufCodecs.DOUBLE.decode(buffer),
                            ByteBufCodecs.DOUBLE.decode(buffer)
                    )
            );

    public static final StreamCodec<RegistryFriendlyByteBuf, TrafficStatePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ResourceLocation.STREAM_CODEC, TrafficStatePayload::dimension,
                    ByteBufCodecs.DOUBLE, TrafficStatePayload::simTime,
                    ByteBufCodecs.collection(ArrayList::new, VEHICLE_CODEC),
                    TrafficStatePayload::vehicles,
                    TrafficStatePayload::new
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
