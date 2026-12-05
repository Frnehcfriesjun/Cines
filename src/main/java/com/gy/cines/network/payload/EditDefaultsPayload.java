package com.gy.cines.network.payload;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -> 服务端：保存 “新建道路的默认宽度和颜色”。
 *
 * 为什么需要发包？因为道路是服务端创建的（服务端才有权威数据），
 * 服务端必须知道该用多大宽度、什么颜色，不能相信客户端在创建那一刻临时传的值。
 */
public record EditDefaultsPayload(
        float width,
        int color
) implements CustomPacketPayload {

    public static final Type<EditDefaultsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(
                    "cines", "edit_defaults"
            ));

    public static final StreamCodec<RegistryFriendlyByteBuf, EditDefaultsPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.FLOAT, EditDefaultsPayload::width,
                    ByteBufCodecs.INT, EditDefaultsPayload::color,
                    EditDefaultsPayload::new
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
