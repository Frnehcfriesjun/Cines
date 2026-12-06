package com.gy.cines.network.handler;

import com.gy.cines.network.payload.SignalConfigRequestPayload;
import com.gy.cines.server.data.CinesDataManager;
import com.gy.cines.traffic.SignalConfig;
import com.gy.cines.traffic.TrafficSignals;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashSet;
import java.util.Set;

/**
 * 处理客户端对某个路口信号灯的修改请求。
 *
 * 只允许修改真实存在的路口：客户端传上来的 key 必须能在当前路网的信号灯列表里找到，
 * 防止乱写坐标把存档塞满没用的配置。
 */
public final class ServerSignalHandler {

    private ServerSignalHandler() {
    }

    public static void handle(
            SignalConfigRequestPayload payload,
            IPayloadContext context
    ) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }

            ServerLevel level = player.serverLevel();

            if (!level.dimension().location().equals(payload.dimension())) {
                return;
            }

            CinesDataManager data = CinesDataManager.get(level);

            if (!intersectionKeys(data).contains(payload.key())) {
                return;
            }

            data.setSignal(level, payload.key(), payload.config());
        });
    }

    private static Set<String> intersectionKeys(CinesDataManager data) {
        Set<String> keys = new HashSet<>();

        for (TrafficSignals.Lamp lamp : TrafficSignals.lamps(data.getLines())) {
            keys.add(SignalConfig.keyOf(lamp.node()));
        }

        return keys;
    }
}
