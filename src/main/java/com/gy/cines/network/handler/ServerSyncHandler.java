
package com.gy.cines.network.handler;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.network.payload.DataUpdatePayload;
import com.gy.cines.network.payload.FullSyncPayload;
import com.gy.cines.server.data.CinesDataManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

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
}
