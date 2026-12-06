package com.gy.cines.network.payload;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 -> 客户端：告诉客户端 “你现在的默认宽度、颜色、每侧车道数和中间线开关是多少”。
 *
 * 进入世界时发一次，玩家改设置后再发一次。
 * 这样客户端界面显示的永远是服务端真正会用的值，
 * 不会出现 “界面上写 3 格、实际建出来 8 格” 的情况。
 */
public record EditDefaultsSyncPayload(
        float width,
        int color,
        int lanesPerSide,
        boolean centerLine,
        boolean oneWay,
        boolean laneChange
) implements CustomPacketPayload {

    public static final Type<EditDefaultsSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "edit_defaults_sync"
            ));

    public static final StreamCodec<RegistryFriendlyByteBuf, EditDefaultsSyncPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.FLOAT, EditDefaultsSyncPayload::width,
                    ByteBufCodecs.INT, EditDefaultsSyncPayload::color,
                    ByteBufCodecs.INT, EditDefaultsSyncPayload::lanesPerSide,
                    ByteBufCodecs.BOOL, EditDefaultsSyncPayload::centerLine,
                    ByteBufCodecs.BOOL, EditDefaultsSyncPayload::oneWay,
                    ByteBufCodecs.BOOL, EditDefaultsSyncPayload::laneChange,
                    EditDefaultsSyncPayload::new
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
