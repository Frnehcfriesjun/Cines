package com.gy.cines.network.payload;

import com.gy.cines.Cines;
import com.gy.cines.data.Junction;
import com.gy.cines.traffic.SignalConfig;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 服务端 -> 客户端：某个维度里所有路口数据（含可选的红绿灯）。
 *
 * 进服 / 数据变化时整份下发（数量很少，没必要做增量）。
 */
public record JunctionSyncPayload(
        ResourceLocation dimension,
        List<Entry> entries
) implements CustomPacketPayload {

    public static final Type<JunctionSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Cines.MODID, "junction_sync"));

    public record Entry(String key, Junction junction) {
    }

    public JunctionSyncPayload {
        entries = List.copyOf(entries);
    }

    public static final StreamCodec<ByteBuf, JunctionSyncPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buffer, payload) -> {
                        ResourceLocation.STREAM_CODEC.encode(buffer, payload.dimension());
                        ByteBufCodecs.VAR_INT.encode(buffer, payload.entries().size());

                        for (Entry entry : payload.entries()) {
                            ByteBufCodecs.STRING_UTF8.encode(buffer, entry.key());
                            encodeJunction(buffer, entry.junction());
                        }
                    },
                    buffer -> {
                        ResourceLocation dimension = ResourceLocation.STREAM_CODEC.decode(buffer);
                        int size = ByteBufCodecs.VAR_INT.decode(buffer);
                        List<Entry> entries = new ArrayList<>(size);

                        for (int i = 0; i < size; i++) {
                            String key = ByteBufCodecs.STRING_UTF8.decode(buffer);

                            entries.add(new Entry(key, decodeJunction(buffer)));
                        }

                        return new JunctionSyncPayload(dimension, entries);
                    }
            );

    public static void encodeJunction(ByteBuf buffer, Junction junction) {
        Vec3 position = junction.position();
        ByteBufCodecs.DOUBLE.encode(buffer, position.x);
        ByteBufCodecs.DOUBLE.encode(buffer, position.y);
        ByteBufCodecs.DOUBLE.encode(buffer, position.z);
        ByteBufCodecs.VAR_LONG.encode(buffer, junction.id().getMostSignificantBits());
        ByteBufCodecs.VAR_LONG.encode(buffer, junction.id().getLeastSignificantBits());
        ByteBufCodecs.BOOL.encode(buffer, junction.junctionArrows());
        ByteBufCodecs.BOOL.encode(buffer, junction.crosswalk());
        ByteBufCodecs.DOUBLE.encode(buffer, junction.crosswalkWidth());
        ByteBufCodecs.BOOL.encode(buffer, junction.hasSignal());

        if (junction.hasSignal()) {
            encodeSignal(buffer, junction.signal());
        }

        ByteBufCodecs.VAR_INT.encode(buffer, junction.armCount());
        ByteBufCodecs.VAR_INT.encode(buffer, junction.laneLinks().size());

        for (String link : junction.laneLinks()) {
            ByteBufCodecs.STRING_UTF8.encode(buffer, link);
        }
    }

    public static Junction decodeJunction(ByteBuf buffer) {
        Vec3 position = new Vec3(
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer)
        );
        UUID id = new UUID(
                ByteBufCodecs.VAR_LONG.decode(buffer),
                ByteBufCodecs.VAR_LONG.decode(buffer)
        );
        boolean arrows = ByteBufCodecs.BOOL.decode(buffer);
        boolean crosswalk = ByteBufCodecs.BOOL.decode(buffer);
        double crosswalkWidth = ByteBufCodecs.DOUBLE.decode(buffer);
        SignalConfig signal = ByteBufCodecs.BOOL.decode(buffer)
                ? decodeSignal(buffer)
                : null;
        int armCount = ByteBufCodecs.VAR_INT.decode(buffer);
        int linkCount = ByteBufCodecs.VAR_INT.decode(buffer);
        List<String> links = new ArrayList<>(linkCount);

        for (int i = 0; i < linkCount; i++) {
            links.add(ByteBufCodecs.STRING_UTF8.decode(buffer));
        }

        return new Junction(
                position,
                id,
                arrows,
                crosswalk,
                crosswalkWidth,
                signal,
                links,
                armCount
        );
    }

    public static void encodeSignal(ByteBuf buffer, SignalConfig signal) {
        ByteBufCodecs.DOUBLE.encode(buffer, signal.greenSeconds());
        ByteBufCodecs.DOUBLE.encode(buffer, signal.yellowSeconds());
        ByteBufCodecs.DOUBLE.encode(buffer, signal.offsetSeconds());
        ByteBufCodecs.DOUBLE.encode(buffer, signal.lateralOffset());
        ByteBufCodecs.DOUBLE.encode(buffer, signal.alongOffset());
        ByteBufCodecs.DOUBLE.encode(buffer, signal.poleHeight());
        ByteBufCodecs.BOOL.encode(buffer, signal.flipPhases());
    }

    public static SignalConfig decodeSignal(ByteBuf buffer) {
        return new SignalConfig(
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.DOUBLE.decode(buffer),
                ByteBufCodecs.BOOL.decode(buffer)
        );
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
