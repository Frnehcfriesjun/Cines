package com.gy.cines.network.payload;

import com.gy.cines.data.LineSegment;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Objects;

/**
 * 客户端 -> 服务端的“批量建路”请求（车道 / 一次放一整组路）。
 *
 * 为什么单独开一个包，而不是循环发 N 次 addLine？
 * - 服务端对请求有 2 tick 的频率限制，N 次连发会被拒绝掉一部分；
 * - 更重要的是“顺序”：逐条 addLine 时，后加的路会把先加的平行车道当成旧路去拆分，
 *   拐点和端点会被拆得乱七八糟。一次整组交给服务端，它就能先统一拆旧路、
 *   再统一加入新路，保证所有折点都是真正的节点。
 */
public record DataRequestPath(
        List<LineSegment> segments
) implements CustomPacketPayload {

    /** 单次请求最多携带多少条线段（3 车道 × 折线切段，留足余量） */
    public static final int MAX_SEGMENTS_PER_PATH = 512;

    public static final Type<DataRequestPath> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "data_path"
            ));

    /** 线段列表的编解码，和单条线段共用 FullSyncPayload.LINE_CODEC */
    public static final StreamCodec<ByteBuf, List<LineSegment>> SEGMENTS_CODEC =
            FullSyncPayload.LINE_CODEC.apply(
                    ByteBufCodecs.list(MAX_SEGMENTS_PER_PATH)
            );

    public static final StreamCodec<RegistryFriendlyByteBuf, DataRequestPath> STREAM_CODEC =
            StreamCodec.composite(
                    SEGMENTS_CODEC, DataRequestPath::segments,
                    DataRequestPath::new
            );

    public DataRequestPath {
        Objects.requireNonNull(segments, "segments");

        // 防御性拷贝：这个 list 之后会被服务端拿去遍历，不能被调用方改掉
        segments = List.copyOf(segments);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
