package com.gy.cines.client.render;

import com.gy.cines.network.payload.SignalConfigSyncPayload;
import com.gy.cines.traffic.SignalConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端保存的“每个路口自己的信号灯配置”。
 *
 * 服务端进服时和每次修改后整份下发；渲染信号灯时按路口坐标查这里，
 * 查不到就用 {@link SignalConfig#DEFAULT}。退出世界时清空。
 */
public final class ClientSignalCache {

    private static volatile Map<ResourceLocation, Map<String, SignalConfig>> byDimension = Map.of();

    private ClientSignalCache() {
    }

    public static void replace(
            ResourceLocation dimension,
            List<SignalConfigSyncPayload.Entry> entries
    ) {
        Map<String, SignalConfig> configs = new HashMap<>();

        for (SignalConfigSyncPayload.Entry entry : entries) {
            configs.put(entry.key(), entry.config());
        }

        Map<ResourceLocation, Map<String, SignalConfig>> updated = new HashMap<>(byDimension);

        updated.put(dimension, Map.copyOf(configs));
        byDimension = Map.copyOf(updated);
    }

    /** 某个路口的配置；没配置过就是默认值 */
    public static SignalConfig get(ResourceLocation dimension, Vec3 node) {
        return get(dimension, SignalConfig.keyOf(node));
    }

    public static SignalConfig get(ResourceLocation dimension, String key) {
        Map<String, SignalConfig> configs = byDimension.get(dimension);

        if (configs == null) {
            return SignalConfig.DEFAULT;
        }

        SignalConfig config = configs.get(key);

        return config == null ? SignalConfig.DEFAULT : config;
    }

    public static void clear() {
        byDimension = Map.of();
    }
}
