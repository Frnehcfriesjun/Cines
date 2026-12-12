package com.gy.cines.network.payload;

import com.gy.cines.traffic.PoiOccupancy;
import com.gy.cines.traffic.TrafficVehicle;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务端把交通模拟的状态推给客户端：车辆位置 + 模拟时钟 + 各 POI 里的人数。
 *
 * 车辆只在服务端模拟，客户端拿到的是一帧快照，只负责画。每 4 tick 发一次（5Hz）。
 *
 * 停进 POI 的车不在这份车辆列表里，而是折算成 {@code occupancies} 里的人数，
 * 客户端用它显示 POI 标签上的人数。
 *
 * @param dimension   这一批数据属于哪个维度
 * @param simTime     模拟已经跑了多少秒
 * @param vehicles    在路上的车辆
 * @param occupancies 各 POI 里停着的人数
 */
public record TrafficStatePayload(
        ResourceLocation dimension,
        double simTime,
        List<TrafficVehicle> vehicles,
        List<PoiOccupancy> occupancies,
        double signalGreenSeconds,
        double signalYellowSeconds
) implements CustomPacketPayload {

    /** 客户端最多接受这么多预测点，防脏包 */
    private static final int MAX_PATH_POINTS = 24;

    public static final Type<TrafficStatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "traffic_state"
            ));

    public TrafficStatePayload {
        vehicles = List.copyOf(vehicles);
        occupancies = List.copyOf(occupancies);
    }

    private static final StreamCodec<ByteBuf, TrafficVehicle> VEHICLE_CODEC =
            StreamCodec.of(
                    (buffer, vehicle) -> {
                        UUIDUtil.STREAM_CODEC.encode(buffer, vehicle.id());
                        ResourceLocation.STREAM_CODEC.encode(buffer, vehicle.dimension());
                        FullSyncPayload.VEC3_CODEC.encode(buffer, vehicle.position());
                        ByteBufCodecs.DOUBLE.encode(buffer, vehicle.speed());
                        ByteBufCodecs.DOUBLE.encode(buffer, vehicle.heading());
                        ByteBufCodecs.VAR_INT.encode(buffer, vehicle.reason());
                        ByteBufCodecs.VAR_INT.encode(buffer, vehicle.linkCount() + 2);
                        ByteBufCodecs.VAR_INT.encode(buffer, vehicle.path().size());

                        for (Vec3 point : vehicle.path()) {
                            FullSyncPayload.VEC3_CODEC.encode(buffer, point);
                        }
                    },
                    buffer -> new TrafficVehicle(
                            // 参数从左到右求值，顺序和上面写出的顺序一致
                            UUIDUtil.STREAM_CODEC.decode(buffer),
                            ResourceLocation.STREAM_CODEC.decode(buffer),
                            FullSyncPayload.VEC3_CODEC.decode(buffer),
                            ByteBufCodecs.DOUBLE.decode(buffer),
                            ByteBufCodecs.DOUBLE.decode(buffer),
                            ByteBufCodecs.VAR_INT.decode(buffer),
                            ByteBufCodecs.VAR_INT.decode(buffer) - 2,
                            readPath(buffer)
                    )
            );

    private static List<Vec3> readPath(ByteBuf buffer) {
        int count = ByteBufCodecs.VAR_INT.decode(buffer);

        if (count <= 0 || count > MAX_PATH_POINTS) {
            return List.of();
        }

        List<Vec3> points = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            points.add(FullSyncPayload.VEC3_CODEC.decode(buffer));
        }

        return points;
    }
    private static final StreamCodec<ByteBuf, PoiOccupancy> OCCUPANCY_CODEC =
            StreamCodec.composite(
                    ResourceLocation.STREAM_CODEC, PoiOccupancy::dimension,
                    UUIDUtil.STREAM_CODEC, PoiOccupancy::poiId,
                    ByteBufCodecs.VAR_INT, PoiOccupancy::count,
                    PoiOccupancy::new
            );

    public static final StreamCodec<RegistryFriendlyByteBuf, TrafficStatePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ResourceLocation.STREAM_CODEC, TrafficStatePayload::dimension,
                    ByteBufCodecs.DOUBLE, TrafficStatePayload::simTime,
                    ByteBufCodecs.collection(ArrayList::new, VEHICLE_CODEC),
                    TrafficStatePayload::vehicles,
                    ByteBufCodecs.collection(ArrayList::new, OCCUPANCY_CODEC),
                    TrafficStatePayload::occupancies,
                    ByteBufCodecs.DOUBLE, TrafficStatePayload::signalGreenSeconds,
                    ByteBufCodecs.DOUBLE, TrafficStatePayload::signalYellowSeconds,
                    TrafficStatePayload::new
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
