package com.gy.cines.traffic;

import com.gy.cines.Cines;
import com.gy.cines.CinesConfig;
import com.gy.cines.network.payload.TrafficStatePayload;
import com.gy.cines.server.data.CinesDataManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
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
        TrafficSimulation.setMaxVehicles(CinesConfig.TRAFFIC_MAX_VEHICLES.get());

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

            List<PoiOccupancy> occupancies = frame.occupanciesIn(dimension);

            // 车多时不把整张地图的车发给每个人：只发玩家附近的，远处的连预测路径都省掉
            for (ServerPlayer player : level.players()) {
                List<TrafficVehicle> visible = visibleVehicles(vehicles, player.position());

                PacketDistributor.sendToPlayer(
                        player,
                        new TrafficStatePayload(
                                dimension,
                                frame.elapsedSeconds(),
                                visible,
                                occupancies,
                                CinesConfig.SIGNAL_GREEN_SECONDS.get(),
                                CinesConfig.SIGNAL_YELLOW_SECONDS.get()
                        )
                );
            }
        }

        lastSentCounts.keySet().retainAll(present);
    }

    /** 只把这么远（格）以内的车发给玩家 */
    private static final double SYNC_RADIUS = 256.0D;

    /** 超过这个距离就不带预测路径（路径只给调试轨迹和探测线用） */
    private static final double PATH_RADIUS = 64.0D;

    /** 单个玩家一次最多收这么多辆车 */
    private static final int MAX_SYNCED = 160;

    /** 过滤出某个玩家应该看到的车：按距离裁剪，远处的截掉预测路径 */
    private static List<TrafficVehicle> visibleVehicles(List<TrafficVehicle> vehicles, Vec3 eye) {
        if (vehicles.isEmpty()) {
            return vehicles;
        }

        double radiusSqr = SYNC_RADIUS * SYNC_RADIUS;
        double pathRadiusSqr = PATH_RADIUS * PATH_RADIUS;
        List<TrafficVehicle> nearby = new ArrayList<>();
        List<Double> distances = new ArrayList<>();

        for (TrafficVehicle vehicle : vehicles) {
            double distanceSqr = vehicle.position().distanceToSqr(eye);

            if (distanceSqr > radiusSqr) {
                continue;
            }

            int insertAt = distances.size();

            while (insertAt > 0 && distances.get(insertAt - 1) > distanceSqr) {
                insertAt--;
            }

            if (insertAt >= MAX_SYNCED) {
                continue;
            }

            nearby.add(insertAt, vehicle);
            distances.add(insertAt, distanceSqr);

            if (nearby.size() > MAX_SYNCED) {
                nearby.remove(nearby.size() - 1);
                distances.remove(distances.size() - 1);
            }
        }

        List<TrafficVehicle> visible = new ArrayList<>(nearby.size());

        for (int i = 0; i < nearby.size(); i++) {
            TrafficVehicle vehicle = nearby.get(i);

            visible.add(distances.get(i) > pathRadiusSqr
                    ? new TrafficVehicle(
                            vehicle.id(),
                            vehicle.dimension(),
                            vehicle.position(),
                            vehicle.speed(),
                            vehicle.heading(),
                            vehicle.reason(),
                            vehicle.linkCount(),
                            List.of()
                    )
                    : vehicle);
        }

        return visible;
    }
}
