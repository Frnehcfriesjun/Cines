
package com.gy.cines.network.payload;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.UUIDUtil;

import java.util.ArrayList;
import java.util.List;

public record FullSyncPayload(
        ResourceLocation dimension,
        List<LineSegment> lines,
        List<Poi> pois
) implements CustomPacketPayload {

    public static final Type<FullSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "full_sync"
            ));

    public FullSyncPayload {
        lines = List.copyOf(lines);
        pois = List.copyOf(pois);
    }

    public static final StreamCodec<ByteBuf, Vec3> VEC3_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.DOUBLE, Vec3::x,
                    ByteBufCodecs.DOUBLE, Vec3::y,
                    ByteBufCodecs.DOUBLE, Vec3::z,
                    Vec3::new
            );

    private static final StreamCodec<ByteBuf, Poi.Type> POI_TYPE_CODEC =
            StreamCodec.of(
                    (buffer, type) ->
                            ByteBufCodecs.STRING_UTF8.encode(buffer, type.name()),
                    buffer ->
                            Poi.Type.byName(ByteBufCodecs.STRING_UTF8.decode(buffer))
            );

    private static final StreamCodec<ByteBuf, LineSegment.Direction> LINE_DIRECTION_CODEC =
            StreamCodec.of(
                    (buffer, direction) ->
                            ByteBufCodecs.STRING_UTF8.encode(buffer, direction.name()),
                    buffer ->
                            LineSegment.Direction.byName(ByteBufCodecs.STRING_UTF8.decode(buffer))
            );

    // 线段有 10 个字段，超过 composite 的重载数量，所以手写编码 / 解码。
    // 读写顺序必须和新 LineSegment 的参数顺序完全一致。
    public static final StreamCodec<ByteBuf, LineSegment> LINE_CODEC =
            StreamCodec.of(
                    (buffer, line) -> {
                        VEC3_CODEC.encode(buffer, line.start());
                        VEC3_CODEC.encode(buffer, line.end());
                        VEC3_CODEC.encode(buffer, line.curve());
                        ByteBufCodecs.FLOAT.encode(buffer, line.width());
                        ByteBufCodecs.INT.encode(buffer, line.color());
                        LINE_DIRECTION_CODEC.encode(buffer, line.direction());
                        ByteBufCodecs.BOOL.encode(buffer, line.laneChange());
                        UUIDUtil.STREAM_CODEC.encode(buffer, line.id());
                        ByteBufCodecs.FLOAT.encode(buffer, line.speedLimit());
                        ByteBufCodecs.VAR_INT.encode(buffer, line.lanesPerDirection());
                        ByteBufCodecs.DOUBLE.encode(buffer, line.stopDistance());
                    },
                    buffer -> new LineSegment(
                            VEC3_CODEC.decode(buffer),
                            VEC3_CODEC.decode(buffer),
                            VEC3_CODEC.decode(buffer),
                            ByteBufCodecs.FLOAT.decode(buffer),
                            ByteBufCodecs.INT.decode(buffer),
                            LINE_DIRECTION_CODEC.decode(buffer),
                            ByteBufCodecs.BOOL.decode(buffer),
                            UUIDUtil.STREAM_CODEC.decode(buffer),
                            ByteBufCodecs.FLOAT.decode(buffer),
                            ByteBufCodecs.VAR_INT.decode(buffer),
                            ByteBufCodecs.DOUBLE.decode(buffer)
                    )
            );

    // POI 现在有 7 个字段，超过 composite 的重载数量，所以手写编解码。
    // 读写顺序必须和 Poi 的参数顺序完全一致。
    public static final StreamCodec<ByteBuf, Poi> POI_CODEC =
            StreamCodec.of(
                    (buffer, poi) -> {
                        VEC3_CODEC.encode(buffer, poi.position());
                        POI_TYPE_CODEC.encode(buffer, poi.type());
                        ByteBufCodecs.STRING_UTF8.encode(buffer, poi.label());
                        ByteBufCodecs.INT.encode(buffer, poi.color());
                        UUIDUtil.STREAM_CODEC.encode(buffer, poi.id());
                        ByteBufCodecs.BOOL.encode(buffer, poi.navigable());
                        ByteBufCodecs.INT.encode(buffer, poi.residents());
                    },
                    buffer -> new Poi(
                            VEC3_CODEC.decode(buffer),
                            POI_TYPE_CODEC.decode(buffer),
                            ByteBufCodecs.STRING_UTF8.decode(buffer),
                            ByteBufCodecs.INT.decode(buffer),
                            UUIDUtil.STREAM_CODEC.decode(buffer),
                            ByteBufCodecs.BOOL.decode(buffer),
                            ByteBufCodecs.INT.decode(buffer)
                    )
            );

    public static final StreamCodec<RegistryFriendlyByteBuf, FullSyncPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ResourceLocation.STREAM_CODEC, FullSyncPayload::dimension,
                    ByteBufCodecs.collection(ArrayList::new, LINE_CODEC),
                    FullSyncPayload::lines,
                    ByteBufCodecs.collection(ArrayList::new, POI_CODEC),
                    FullSyncPayload::pois,
                    FullSyncPayload::new
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
