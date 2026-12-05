
package com.gy.cines.network.payload;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record DataUpdatePayload(
        ResourceLocation dimension,
        DataType dataType,
        Operation operation,
        UUID id,
        Optional<LineSegment> line,
        Optional<Poi> poi
) implements CustomPacketPayload {



    public enum DataType {
        LINE,
        POI
    }

    public enum Operation {
        ADD,
        UPDATE,
        REMOVE
    }

    public static final Type<DataUpdatePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "data_update"
            ));

    // 公开给 DataRequestPayload 复用，保证两个方向的编解码方式完全一致
    public static final StreamCodec<ByteBuf, DataType> DATA_TYPE_CODEC =
            ByteBufCodecs.VAR_INT.map(
                    index -> DataType.values()[index],
                    DataType::ordinal
            );

    public static final StreamCodec<ByteBuf, Operation> OPERATION_CODEC =
            ByteBufCodecs.VAR_INT.map(
                    index -> Operation.values()[index],
                    Operation::ordinal
            );

    public static final StreamCodec<ByteBuf, Optional<LineSegment>> OPTIONAL_LINE_CODEC =
            ByteBufCodecs.optional(FullSyncPayload.LINE_CODEC);

    public static final StreamCodec<ByteBuf, Optional<Poi>> OPTIONAL_POI_CODEC =
            ByteBufCodecs.optional(FullSyncPayload.POI_CODEC);

    public static final StreamCodec<RegistryFriendlyByteBuf, DataUpdatePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ResourceLocation.STREAM_CODEC, DataUpdatePayload::dimension,
                    DATA_TYPE_CODEC, DataUpdatePayload::dataType,
                    OPERATION_CODEC, DataUpdatePayload::operation,
                    UUIDUtil.STREAM_CODEC, DataUpdatePayload::id,
                    OPTIONAL_LINE_CODEC, DataUpdatePayload::line,
                    OPTIONAL_POI_CODEC, DataUpdatePayload::poi,
                    DataUpdatePayload::new
            );

    public DataUpdatePayload {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(dataType, "dataType");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(poi, "poi");

        boolean expectsLine =
                dataType == DataType.LINE && operation != Operation.REMOVE;

        boolean expectsPoi =
                dataType == DataType.POI && operation != Operation.REMOVE;

        if (line.isPresent() != expectsLine ||
                poi.isPresent() != expectsPoi) {

            System.out.println("===== Cines Payload Debug =====");
            System.out.println("DataType: " + dataType);
            System.out.println("Operation: " + operation);
            System.out.println("Line present: " + line.isPresent());
            System.out.println("POI present: " + poi.isPresent());
            System.out.println("Expects line: " + expectsLine);
            System.out.println("Expects POI: " + expectsPoi);

            throw new IllegalArgumentException("Invalid data payload");
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
