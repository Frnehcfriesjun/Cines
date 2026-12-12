package com.gy.cines.network.payload;

import com.gy.cines.Cines;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * 客户端 -> 服务端：把一个“两条路交叉、但没有共同节点”的路口拆成真正的节点路口。
 *
 * <p>拆分的意义：交叉口两侧属于同一条路，所以停止线距离只能一起改，
 * 寻路 / 交通也走不过去（路网靠端点连边，交叉处没有端点）。
 * 在交叉点把每条经过的道路断开后，交叉点变成真正的道路端点，
 * 两侧各自成为一条路，停止线可以分别配置，寻路与车流也能正常通过。</p>
 *
 * @param dimension 维度
 * @param position  交叉点坐标（路口中心）
 */
public record JunctionSplitPayload(
        ResourceLocation dimension,
        Vec3 position
) implements CustomPacketPayload {

    public static final Type<JunctionSplitPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Cines.MODID, "junction_split"));

    public static final StreamCodec<ByteBuf, JunctionSplitPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buffer, payload) -> {
                        ResourceLocation.STREAM_CODEC.encode(buffer, payload.dimension());
                        ByteBufCodecs.DOUBLE.encode(buffer, payload.position().x);
                        ByteBufCodecs.DOUBLE.encode(buffer, payload.position().y);
                        ByteBufCodecs.DOUBLE.encode(buffer, payload.position().z);
                    },
                    buffer -> new JunctionSplitPayload(
                            ResourceLocation.STREAM_CODEC.decode(buffer),
                            new Vec3(
                                    ByteBufCodecs.DOUBLE.decode(buffer),
                                    ByteBufCodecs.DOUBLE.decode(buffer),
                                    ByteBufCodecs.DOUBLE.decode(buffer)
                            )
                    )
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
