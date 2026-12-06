package com.gy.cines.traffic;

import com.gy.cines.Cines;
import com.gy.cines.server.data.CinesDataManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 交通模拟和 Minecraft 服务端之间的桥。
 *
 * 负责三件事：
 * 1. 服务端启动时开模拟线程、关闭时停掉；
 * 2. 每个服务端 tick 检查各维度道路数据有没有变（比较 {@link CinesDataManager#revision()}），
 *    变了才复制一份 {@link TrafficSnapshot} 发布给模拟线程 —— 没改就什么都不做；
 * 3. 维度被卸载时把它的快照一起丢掉。
 *
 * 所有快照都在服务端主线程构建，模拟线程永远不碰存档数据。
 */
@EventBusSubscriber(
        modid = Cines.MODID
)
public final class TrafficManager {

    /** 各维度上次看到的道路数据版本 */
    private static final Map<ResourceLocation, Long> revisions = new HashMap<>();

    /** 各维度当前发布给模拟线程的快照 */
    private static final Map<ResourceLocation, TrafficSnapshot> snapshots = new HashMap<>();

    private TrafficManager() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        revisions.clear();
        snapshots.clear();

        TrafficSimulation.publish(TrafficWorld.EMPTY);
        TrafficSimulation.start();
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        TrafficSimulation.stop();

        revisions.clear();
        snapshots.clear();
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        Set<ResourceLocation> present = new HashSet<>();
        boolean changed = false;

        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation dimension = level.dimension().location();
            present.add(dimension);

            CinesDataManager data = CinesDataManager.peek(level);
            long revision = data == null ? 0L : data.revision();

            if (revisions.containsKey(dimension) && revisions.get(dimension) == revision) {
                continue;
            }

            revisions.put(dimension, revision);
            snapshots.put(dimension, new TrafficSnapshot(
                    dimension,
                    data == null ? List.of() : data.getLines(),
                    data == null ? List.of() : data.getPois()
            ));
            changed = true;
        }

        // 维度被卸载后，它的道路和车辆也应该从模拟里消失
        changed |= revisions.keySet().retainAll(present);
        changed |= snapshots.keySet().retainAll(present);

        if (changed) {
            TrafficSimulation.publish(new TrafficWorld(List.copyOf(snapshots.values())));
        }
    }
}
