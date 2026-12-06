package com.gy.cines.network.payload;

import com.gy.cines.Cines;
import com.gy.cines.traffic.SignalConfig;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -> 服务端：修改某个路口的信号灯配置。
 *
 * {@code config} 传默认值时表示“恢复默认”，服务端会把这条记录删掉。
 */
public record SignalConfigRequestPayload(
        ResourceLocation dimension,
        String key,
        SignalConfig config
) implements CustomPacketPayload {

    public static final Type<SignalConfigRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Cines.MODID, "signal_update"));

    public static final StreamCodec<ByteBuf, SignalConfigRequestPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buffer, payload) -> {
                        ResourceLocation.STREAM_CODEC.encode(buffer, payload.dimension());
                        ByteBufCodecs.STRING_UTF8.encode(buffer, payload.key());
                        SignalConfigSyncPayload.encodeConfig(buffer, payload.config());
                    },
                    buffer -> new SignalConfigRequestPayload(
                            ResourceLocation.STREAM_CODEC.decode(buffer),
                            ByteBufCodecs.STRING_UTF8.decode(buffer),
                            SignalConfigSyncPayload.decodeConfig(buffer)
                    )
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
