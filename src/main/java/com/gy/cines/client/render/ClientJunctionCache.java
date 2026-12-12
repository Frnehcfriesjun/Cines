package com.gy.cines.client.render;

import com.gy.cines.data.Junction;
import com.gy.cines.network.payload.JunctionSyncPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 客户端保存的“每个路口的数据”（含可选红绿灯）。
 *
 * 服务端进服时和每次修改后整份下发；渲染路口 / 信号灯时按路口坐标查这里。
 * 查不到就是普通节点：没有附属物、也没有灯。退出世界时清空。
 */
public final class ClientJunctionCache {

    private static volatile Map<ResourceLocation, Map<String, Junction>> byDimension = Map.of();

    /** 每次收到新数据 +1；渲染端用它判断要不要重算 */
    private static volatile long version;

    private ClientJunctionCache() {
    }

    public static void replace(
            ResourceLocation dimension,
            List<JunctionSyncPayload.Entry> entries
    ) {
        Map<String, Junction> junctions = new HashMap<>();

        for (JunctionSyncPayload.Entry entry : entries) {
            junctions.put(entry.key(), entry.junction());
        }

        Map<ResourceLocation, Map<String, Junction>> updated = new HashMap<>(byDimension);

        updated.put(dimension, Map.copyOf(junctions));
        byDimension = Map.copyOf(updated);
        version++;
    }

    /** 某个路口的数据；没配置过返回 null */
    public static Junction get(ResourceLocation dimension, Vec3 node) {
        return get(dimension, Junction.keyOf(node));
    }

    public static Junction get(ResourceLocation dimension, String key) {
        Map<String, Junction> junctions = byDimension.get(dimension);

        return junctions == null ? null : junctions.get(key);
    }

    /** 这个节点有没有路口数据 */
    public static boolean has(ResourceLocation dimension, Vec3 node) {
        return has(dimension, Junction.keyOf(node));
    }

    public static boolean has(ResourceLocation dimension, String key) {
        Map<String, Junction> junctions = byDimension.get(dimension);

        return junctions != null && junctions.containsKey(key);
    }

    /** 这个维度里所有路口的节点 key */
    public static Set<String> keys(ResourceLocation dimension) {
        Map<String, Junction> junctions = byDimension.get(dimension);

        return junctions == null ? Set.of() : junctions.keySet();
    }

    /** 这个维度里有红绿灯的路口节点 key（渲染灯只用这些） */
    public static Set<String> signalKeys(ResourceLocation dimension) {
        Map<String, Junction> junctions = byDimension.get(dimension);

        if (junctions == null) {
            return Set.of();
        }

        java.util.HashSet<String> keys = new java.util.HashSet<>();

        for (Map.Entry<String, Junction> entry : junctions.entrySet()) {
            if (entry.getValue().hasSignal()) {
                keys.add(entry.getKey());
            }
        }

        return keys;
    }

    /** 数据版本号：每次同步 +1 */
    public static long version() {
        return version;
    }

    public static void clear() {
        byDimension = Map.of();
        version++;
    }
}
