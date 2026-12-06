package com.gy.cines.network.payload;

import com.gy.cines.Cines;
import com.gy.cines.traffic.SignalConfig;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 客户端 -> 服务端：在某个节点放 / 改 / 删信号灯。
 *
 * {@code remove = true} 表示“把这个节点的信号灯删掉”，否则按 {@code config} 放 / 改。
 * 节点必须是真实存在的道路端点，服务端会用配置器的请求校验这一点。
 */
public record SignalConfigRequestPayload(
        ResourceLocation dimension,
        String key,
        SignalConfig config,
        boolean remove
) implements CustomPacketPayload {

    public static final Type<SignalConfigRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Cines.MODID, "signal_update"));

    public static final StreamCodec<ByteBuf, SignalConfigRequestPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buffer, payload) -> {
                        ResourceLocation.STREAM_CODEC.encode(buffer, payload.dimension());
                        ByteBufCodecs.STRING_UTF8.encode(buffer, payload.key());
                        SignalConfigSyncPayload.encodeConfig(buffer, payload.config());
                        ByteBufCodecs.BOOL.encode(buffer, payload.remove());
                    },
                    buffer -> new SignalConfigRequestPayload(
                            ResourceLocation.STREAM_CODEC.decode(buffer),
                            ByteBufCodecs.STRING_UTF8.decode(buffer),
                            SignalConfigSyncPayload.decodeConfig(buffer),
                            ByteBufCodecs.BOOL.decode(buffer)
                    )
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
