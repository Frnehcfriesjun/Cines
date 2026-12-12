package com.gy.cines.network.payload;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -> 服务端：保存 “新建道路的默认宽度、颜色、每侧车道数、每方向车道数、
 * 批量间距和是否带中间线”。
 *
 * <p>字段一多就不能再用 {@code StreamCodec.composite}（最多 6 个），这里手写编解码。
 * 顺序必须和 {@link EditDefaultsSyncPayload} 以及服务端处理保持一致。</p>
 */
public record EditDefaultsPayload(
        float width,
        int color,
        int lanesPerSide,
        int lanesPerDirection,
        float laneGap,
        boolean centerLine,
        boolean oneWay,
        boolean laneChange
) implements CustomPacketPayload {

    public static final Type<EditDefaultsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "edit_defaults"
            ));

    public static final StreamCodec<RegistryFriendlyByteBuf, EditDefaultsPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buffer, value) -> {
                        buffer.writeFloat(value.width());
                        buffer.writeInt(value.color());
                        buffer.writeInt(value.lanesPerSide());
                        buffer.writeInt(value.lanesPerDirection());
                        buffer.writeFloat(value.laneGap());
                        buffer.writeBoolean(value.centerLine());
                        buffer.writeBoolean(value.oneWay());
                        buffer.writeBoolean(value.laneChange());
                    },
                    buffer -> new EditDefaultsPayload(
                            buffer.readFloat(),
                            buffer.readInt(),
                            buffer.readInt(),
                            buffer.readInt(),
                            buffer.readFloat(),
                            buffer.readBoolean(),
                            buffer.readBoolean(),
                            buffer.readBoolean()
                    )
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
