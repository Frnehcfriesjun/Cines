package com.gy.cines.network.payload;

import com.gy.cines.Cines;
import com.gy.cines.data.Junction;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -> 服务端：修改某个路口的数据。
 *
 * {@code remove} 为 true 时表示把整个路口数据删掉（回到普通节点，没有附属物也没有灯）。
 */
public record JunctionRequestPayload(
        ResourceLocation dimension,
        String key,
        Junction junction,
        boolean remove
) implements CustomPacketPayload {

    public static final Type<JunctionRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Cines.MODID, "junction_request"));

    public static final StreamCodec<ByteBuf, JunctionRequestPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buffer, payload) -> {
                        ResourceLocation.STREAM_CODEC.encode(buffer, payload.dimension());
                        ByteBufCodecs.STRING_UTF8.encode(buffer, payload.key());
                        ByteBufCodecs.BOOL.encode(buffer, payload.remove());

                        if (!payload.remove()) {
                            JunctionSyncPayload.encodeJunction(buffer, payload.junction());
                        }
                    },
                    buffer -> {
                        ResourceLocation dimension = ResourceLocation.STREAM_CODEC.decode(buffer);
                        String key = ByteBufCodecs.STRING_UTF8.decode(buffer);
                        boolean remove = ByteBufCodecs.BOOL.decode(buffer);
                        Junction junction = remove
                                ? null
                                : JunctionSyncPayload.decodeJunction(buffer);

                        return new JunctionRequestPayload(dimension, key, junction, remove);
                    }
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
