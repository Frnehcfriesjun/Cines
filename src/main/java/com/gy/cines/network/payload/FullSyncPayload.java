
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

    // 线段有 8 个字段，超过 composite 的重载数量，所以手写编码 / 解码。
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
                    },
                    buffer -> new LineSegment(
                            VEC3_CODEC.decode(buffer),
                            VEC3_CODEC.decode(buffer),
                            VEC3_CODEC.decode(buffer),
                            ByteBufCodecs.FLOAT.decode(buffer),
                            ByteBufCodecs.INT.decode(buffer),
                            LINE_DIRECTION_CODEC.decode(buffer),
                            ByteBufCodecs.BOOL.decode(buffer),
                            UUIDUtil.STREAM_CODEC.decode(buffer)
                    )
            );

    public static final StreamCodec<ByteBuf, Poi> POI_CODEC =
            StreamCodec.composite(
                    VEC3_CODEC, Poi::position,
                    POI_TYPE_CODEC, Poi::type,
                    ByteBufCodecs.STRING_UTF8, Poi::label,
                    ByteBufCodecs.INT, Poi::color,
                    UUIDUtil.STREAM_CODEC, Poi::id,
                    ByteBufCodecs.BOOL, Poi::navigable,
                    Poi::new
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
