package com.gy.cines.network.payload;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 客户端 -> 服务端的数据修改 “请求”。
 *
 * 这个包本身不会修改任何数据，它只是告诉服务端：
 * “我想添加 / 修改 / 删除这条数据”。
 * 服务端收到后会做权限检查和数据校验，通过之后才修改 CinesDataManager，
 * 再由 CinesDataManager 广播 DataUpdatePayload 给该维度的所有客户端。
 *
 * 重要设计：这里故意不携带维度（dimension）。
 * 维度由服务端从玩家所在的 ServerLevel 推导，
 * 这样客户端无法伪造维度去修改别的世界的下数据。
 */
public record DataRequestPayload(
        DataUpdatePayload.DataType dataType,
        DataUpdatePayload.Operation operation,
        UUID id,
        Optional<LineSegment> line,
        Optional<Poi> poi
) implements CustomPacketPayload {

    public static final Type<DataRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "data_request"
            ));

    public static final StreamCodec<RegistryFriendlyByteBuf, DataRequestPayload> STREAM_CODEC =
            StreamCodec.composite(
                    DataUpdatePayload.DATA_TYPE_CODEC, DataRequestPayload::dataType,
                    DataUpdatePayload.OPERATION_CODEC, DataRequestPayload::operation,
                    UUIDUtil.STREAM_CODEC, DataRequestPayload::id,
                    DataUpdatePayload.OPTIONAL_LINE_CODEC, DataRequestPayload::line,
                    DataUpdatePayload.OPTIONAL_POI_CODEC, DataRequestPayload::poi,
                    DataRequestPayload::new
            );

    public DataRequestPayload {
        Objects.requireNonNull(dataType, "dataType");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(poi, "poi");

        // 和 DataUpdatePayload 使用同一套规则：
        // ADD / UPDATE 必须带数据对象，REMOVE 只带 UUID。
        boolean expectsLine =
                dataType == DataUpdatePayload.DataType.LINE
                        && operation != DataUpdatePayload.Operation.REMOVE;

        boolean expectsPoi =
                dataType == DataUpdatePayload.DataType.POI
                        && operation != DataUpdatePayload.Operation.REMOVE;

        if (line.isPresent() != expectsLine || poi.isPresent() != expectsPoi) {
            throw new IllegalArgumentException("Invalid data request");
        }
    }

    // -------------------- 构造辅助方法 --------------------
    // 以后 GUI 只需要调用这些方法，不用自己拼 Optional。

    public static DataRequestPayload addLine(LineSegment line) {
        Objects.requireNonNull(line, "line");
        return new DataRequestPayload(
                DataUpdatePayload.DataType.LINE,
                DataUpdatePayload.Operation.ADD,
                line.id(),
                Optional.of(line),
                Optional.empty()
        );
    }

    public static DataRequestPayload updateLine(LineSegment line) {
        Objects.requireNonNull(line, "line");
        return new DataRequestPayload(
                DataUpdatePayload.DataType.LINE,
                DataUpdatePayload.Operation.UPDATE,
                line.id(),
                Optional.of(line),
                Optional.empty()
        );
    }

    public static DataRequestPayload removeLine(UUID id) {
        Objects.requireNonNull(id, "id");
        return new DataRequestPayload(
                DataUpdatePayload.DataType.LINE,
                DataUpdatePayload.Operation.REMOVE,
                id,
                Optional.empty(),
                Optional.empty()
        );
    }

    public static DataRequestPayload addPoi(Poi poi) {
        Objects.requireNonNull(poi, "poi");
        return new DataRequestPayload(
                DataUpdatePayload.DataType.POI,
                DataUpdatePayload.Operation.ADD,
                poi.id(),
                Optional.empty(),
                Optional.of(poi)
        );
    }

    public static DataRequestPayload updatePoi(Poi poi) {
        Objects.requireNonNull(poi, "poi");
        return new DataRequestPayload(
                DataUpdatePayload.DataType.POI,
                DataUpdatePayload.Operation.UPDATE,
                poi.id(),
                Optional.empty(),
                Optional.of(poi)
        );
    }

    public static DataRequestPayload removePoi(UUID id) {
        Objects.requireNonNull(id, "id");
        return new DataRequestPayload(
                DataUpdatePayload.DataType.POI,
                DataUpdatePayload.Operation.REMOVE,
                id,
                Optional.empty(),
                Optional.empty()
        );
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
