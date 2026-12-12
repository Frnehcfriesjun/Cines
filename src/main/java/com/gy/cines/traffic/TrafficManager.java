package com.gy.cines.traffic;

import com.gy.cines.Cines;
import com.gy.cines.CinesConfig;
import com.gy.cines.network.payload.TrafficStatePayload;
import com.gy.cines.server.data.CinesDataManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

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

    /** 各维度上一次推给客户端的车辆数，用来避免 “一直空着还每 4 tick 发一次” */
    private static final Map<ResourceLocation, Integer> lastSentCounts = new HashMap<>();

    /** 交通快照的下发间隔（tick）：约 6.7Hz，转弯时看着更顺 */
    private static final int BROADCAST_INTERVAL = 3;

    private TrafficManager() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        revisions.clear();
        snapshots.clear();
        lastSentCounts.clear();

        TrafficSimulation.publish(TrafficWorld.EMPTY);
        TrafficSimulation.start();
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        TrafficSimulation.stop();

        revisions.clear();
        snapshots.clear();
        lastSentCounts.clear();
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();

        // 配置改了下一 tick 就生效：交通总开关 + 密度
        TrafficSimulation.setEnabled(CinesConfig.TRAFFIC_ENABLED.get());
        TrafficSimulation.setDensityPercent(CinesConfig.TRAFFIC_DENSITY_PERCENT.get());

        // 游戏内时间：早晚高峰车多、深夜车少
        TrafficSimulation.setTimeOfDay(server.overworld().getDayTime());

        // 红绿灯时长（服务端配置，同步给模拟线程）
        TrafficSimulation.setSignalTiming(
                CinesConfig.SIGNAL_GREEN_SECONDS.get(),
                CinesConfig.SIGNAL_YELLOW_SECONDS.get()
        );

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
                    data == null ? List.of() : data.getPois(),
                    data == null ? Map.of() : data.getJunctions()
            ));
            changed = true;
        }

        // 维度被卸载后，它的道路和车辆也应该从模拟里消失
        changed |= revisions.keySet().retainAll(present);
        changed |= snapshots.keySet().retainAll(present);

        if (changed) {
            TrafficSimulation.publish(new TrafficWorld(List.copyOf(snapshots.values())));
        }

        broadcastTraffic(server);
    }

    /**
     * 把最新一帧里的车辆按维度发给对应维度里的玩家。
     *
     * 车辆只在服务端模拟，客户端拿到位置就画；没有车的维度、以及从有车变成没车的那一次，
     * 只在状态变化时才发，避免每 4 tick 空包。
     */
    private static void broadcastTraffic(MinecraftServer server) {
        if (server.getTickCount() % BROADCAST_INTERVAL != 0) {
            return;
        }

        TrafficFrame frame = TrafficSimulation.frame();
        Set<ResourceLocation> present = new HashSet<>();

        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation dimension = level.dimension().location();
            present.add(dimension);

            List<TrafficVehicle> vehicles = frame.vehiclesIn(dimension);
            int previous = lastSentCounts.getOrDefault(dimension, 0);
            TrafficSnapshot snapshot = snapshots.get(dimension);
            boolean hasRoads = snapshot != null && !snapshot.lines().isEmpty();

            // 没车也没有路：不需要发。有路但暂时没车时还要发，客户端靠这里的时钟画信号灯
            if (vehicles.isEmpty() && previous == 0 && !hasRoads) {
                continue;
            }

            lastSentCounts.put(dimension, vehicles.size());

            // 没人看这个维度就不用发
            if (level.players().isEmpty()) {
                continue;
            }

            PacketDistributor.sendToPlayersInDimension(
                    level,
                    new TrafficStatePayload(
                            dimension,
                            frame.elapsedSeconds(),
                            vehicles,
                            frame.occupanciesIn(dimension),
                            CinesConfig.SIGNAL_GREEN_SECONDS.get(),
                            CinesConfig.SIGNAL_YELLOW_SECONDS.get()
                    )
            );
        }

        lastSentCounts.keySet().retainAll(present);
    }
}
