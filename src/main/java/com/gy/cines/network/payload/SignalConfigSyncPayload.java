package com.gy.cines.network.payload;

import com.gy.cines.Cines;
import com.gy.cines.traffic.SignalConfig;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务端 -> 客户端：某个维度里所有自定义过的路口信号灯配置。
 *
 * 进服 / 配置变化时整份下发（数量很少，没必要做增量）。
 */
public record SignalConfigSyncPayload(
        ResourceLocation dimension,
        List<Entry> entries
) implements CustomPacketPayload {

    public static final Type<SignalConfigSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Cines.MODID, "signal_sync"));

    public record Entry(String key, SignalConfig config) {
    }

    public SignalConfigSyncPayload {
        entries = List.copyOf(entries);
    }

    public static final StreamCodec<ByteBuf, SignalConfigSyncPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buffer, payload) -> {
                        ResourceLocation.STREAM_CODEC.encode(buffer, payload.dimension());
                        ByteBufCodecs.VAR_INT.encode(buffer, payload.entries().size());

                        for (Entry entry : payload.entries()) {
                            ByteBufCodecs.STRING_UTF8.encode(buffer, entry.key());
                            encodeConfig(buffer, entry.config());
                        }
                    },
                    buffer -> {
                        ResourceLocation dimension = ResourceLocation.STREAM_CODEC.decode(buffer);
                        int size = ByteBufCodecs.VAR_INT.decode(buffer);
                        List<Entry> entries = new ArrayList<>(size);

                        for (int i = 0; i < size; i++) {
                            String key = ByteBufCodecs.STRING_UTF8.decode(buffer);

                            entries.add(new Entry(key, decodeConfig(buffer)));
                        }

                        return new SignalConfigSyncPayload(dimension, entries);
                    }
            );

    public static void encodeConfig(ByteBuf buffer, SignalConfig config) {
        ByteBufCodecs.DOUBLE.encode(buffer, config.greenSeconds());
        ByteBufCodecs.DOUBLE.encode(buffer, config.yellowSeconds());
        ByteBufCodecs.DOUBLE.encode(buffer, config.offsetSeconds());
        ByteBufCodecs.DOUBLE.encode(buffer, config.lateralOffset());
        ByteBufCodecs.DOUBLE.encode(buffer, config.alongOffset());
        ByteBufCodecs.DOUBLE.encode(buffer, config.poleHeight());
        ByteBufCodecs.BOOL.encode(buffer, config.flipPhases());
        ByteBufCodecs.DOUBLE.encode(buffer, config.stopDistance());
        ByteBufCodecs.BOOL.encode(buffer, config.junctionArrows());
        ByteBufCodecs.BOOL.encode(buffer, config.crosswalk());
        ByteBufCodecs.DOUBLE.encode(buffer, config.crosswalkWidth());
    }

    public static SignalConfig decodeConfig(ByteBuf buffer) {
        return new SignalConfig(
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.BOOL.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.BOOL.decode(buffer),
                ByteBufCodecs.BOOL.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer)
        );
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
