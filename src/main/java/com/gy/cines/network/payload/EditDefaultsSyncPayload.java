package com.gy.cines.network.payload;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -> 客户端：告诉客户端 “你现在的默认设置是多少”，
 * 进世界时发一次，玩家改完设置再发一次。
 *
 * <p>字段顺序和 {@link EditDefaultsPayload} 一致；字段超过 6 个，所以手写编解码。</p>
 */
public record EditDefaultsSyncPayload(
        float width,
        int color,
        int lanesPerSide,
        int lanesPerDirection,
        float laneGap,
        boolean centerLine,
        boolean oneWay,
        boolean laneChange
) implements CustomPacketPayload {

    public static final Type<EditDefaultsSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "edit_defaults_sync"
            ));

    public static final StreamCodec<RegistryFriendlyByteBuf, EditDefaultsSyncPayload> STREAM_CODEC =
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
                    buffer -> new EditDefaultsSyncPayload(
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
