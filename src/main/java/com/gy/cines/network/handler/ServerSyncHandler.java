
package com.gy.cines.network.handler;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.network.payload.DataUpdatePayload;
import com.gy.cines.network.payload.EditDefaultsSyncPayload;
import com.gy.cines.network.payload.FullSyncPayload;
import com.gy.cines.network.payload.SignalConfigSyncPayload;
import com.gy.cines.traffic.SignalConfig;
import com.gy.cines.server.data.CinesDataManager;
import com.gy.cines.server.data.RoadEditSettings;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class ServerSyncHandler {

    private ServerSyncHandler() {
    }

    public static void syncPlayer(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        CinesDataManager data = CinesDataManager.get(level);

        FullSyncPayload payload = new FullSyncPayload(
                level.dimension().location(),
                data.getLines(),
                data.getPois()
        );

        PacketDistributor.sendToPlayer(player, payload);

        // 每个路口自己的信号灯配置
        PacketDistributor.sendToPlayer(player, buildSignals(level, data));

        // 顺带把玩家的默认宽度 / 颜色 / 车道 / 方向 / 可变道同步过去，客户端界面用得到
        PacketDistributor.sendToPlayer(player, new EditDefaultsSyncPayload(
                RoadEditSettings.getWidth(player),
                RoadEditSettings.getColor(player),
                RoadEditSettings.getLanesPerSide(player),
                RoadEditSettings.hasCenterLine(player),
                RoadEditSettings.isOneWay(player),
                RoadEditSettings.hasLaneChange(player)
        ));
    }

    public static void broadcastLine(
            ServerLevel level,
            DataUpdatePayload.Operation operation,
            UUID id,
            LineSegment line
    ) {
        broadcast(level, new DataUpdatePayload(
                level.dimension().location(),
                DataUpdatePayload.DataType.LINE,
                operation,
                id,
                Optional.ofNullable(line),
                Optional.empty()
        ));
    }

    public static void broadcastPoi(
            ServerLevel level,
            DataUpdatePayload.Operation operation,
            UUID id,
            Poi poi
    ) {
        broadcast(level, new DataUpdatePayload(
                level.dimension().location(),
                DataUpdatePayload.DataType.POI,
                operation,
                id,
                Optional.empty(),
                Optional.ofNullable(poi)
        ));
    }

    private static void broadcast(
            ServerLevel level,
            DataUpdatePayload payload
    ) {
        PacketDistributor.sendToPlayersInDimension(level, payload);
    }

    /** 把某个维度所有自定义过的信号灯配置下发给这个维度里的玩家 */
    public static void broadcastSignals(ServerLevel level, CinesDataManager data) {
        PacketDistributor.sendToPlayersInDimension(level, buildSignals(level, data));
    }

    public static SignalConfigSyncPayload buildSignals(
            ServerLevel level,
            CinesDataManager data
    ) {
        List<SignalConfigSyncPayload.Entry> entries = new ArrayList<>();

        for (Map.Entry<String, SignalConfig> entry : data.getSignals().entrySet()) {
            entries.add(new SignalConfigSyncPayload.Entry(
                    entry.getKey(),
                    entry.getValue()
            ));
        }

        return new SignalConfigSyncPayload(
                level.dimension().location(),
                entries
        );
    }
}
