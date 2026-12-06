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

    /** 每次收到新配置 +1；渲染端用它判断要不要重算灯的列表 */
    private static volatile long version;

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
        version++;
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

    /** 这个路口有没有放信号灯（放过就有，哪怕配置全是默认值） */
    public static boolean has(ResourceLocation dimension, Vec3 node) {
        return has(dimension, SignalConfig.keyOf(node));
    }

    public static boolean has(ResourceLocation dimension, String key) {
        Map<String, SignalConfig> configs = byDimension.get(dimension);

        return configs != null && configs.containsKey(key);
    }

    /** 这个维度里有信号灯的节点 key，渲染时按它生成灯 */
    public static java.util.Set<String> keys(ResourceLocation dimension) {
        Map<String, SignalConfig> configs = byDimension.get(dimension);

        return configs == null ? java.util.Set.of() : configs.keySet();
    }

    /** 配置版本号：每次同步 +1 */
    public static long version() {
        return version;
    }

    public static void clear() {
        byDimension = Map.of();
        version++;
    }
}
