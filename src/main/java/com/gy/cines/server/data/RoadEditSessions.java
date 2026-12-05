package com.gy.cines.server.data;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 道路编辑的临时状态：玩家右键点了第一个点，还没点第二个点。
 *
 * 为什么放在服务端而不是放在 ItemStack 的 NBT 里？
 * - 数据是临时的，玩家退出就该丢弃，没必要写进存档；
 * - 服务端保存，客户端改不了，也不会出现 “客户端和服务端记住的点不一样”。
 *
 * 所有方法都只在服务端主线程调用（物品右键、玩家退出事件），
 * 所以用普通 HashMap 就够了，不需要加锁。
 */
public final class RoadEditSessions {

    /** 一次未完成的连线：哪个维度的哪个点 */
    public record Pending(ResourceLocation dimension, Vec3 point) {
    }

    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private RoadEditSessions() {
    }

    public static Pending get(UUID playerId) {
        return PENDING.get(playerId);
    }

    public static void set(UUID playerId, ResourceLocation dimension, Vec3 point) {
        PENDING.put(playerId, new Pending(dimension, point));
    }

    /** @return 被清掉的起点，没有则返回 null */
    public static Pending clear(UUID playerId) {
        return PENDING.remove(playerId);
    }
}
