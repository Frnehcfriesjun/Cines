
package com.gy.cines.network.handler;

import com.gy.cines.client.ClientEditDefaults;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.client.render.ClientTrafficCache;
import com.gy.cines.network.payload.DataUpdatePayload;
import com.gy.cines.network.payload.EditDefaultsSyncPayload;
import com.gy.cines.network.payload.FullSyncPayload;
import com.gy.cines.network.payload.TrafficStatePayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class ClientPayloadHandler {

    private ClientPayloadHandler() {
    }

    /** 服务端推来的一帧交通状态：车辆位置 + 模拟时钟 */
    public static void handleTrafficState(
            TrafficStatePayload payload,
            IPayloadContext context
    ) {
        ClientTrafficCache.replace(
                payload.dimension(),
                payload.simTime(),
                payload.vehicles(),
                payload.occupancies(),
                payload.signalGreenSeconds(),
                payload.signalYellowSeconds()
        );
    }

    public static void handleJunctionSync(
            com.gy.cines.network.payload.JunctionSyncPayload payload,
            IPayloadContext context
    ) {
        com.gy.cines.client.render.ClientJunctionCache.replace(
                payload.dimension(),
                payload.entries()
        );
    }

    public static void handleFullSync(
            FullSyncPayload payload,
            IPayloadContext context
    ) {
        ClientDataCache.replace(
                payload.dimension(),
                payload.lines(),
                payload.pois()
        );
    }


    /** 服务端下发的默认宽度 / 颜色 / 车道 / 方向 / 可变道 */
    public static void handleEditDefaultsSync(
            EditDefaultsSyncPayload payload,
            IPayloadContext context
    ) {
        ClientEditDefaults.update(
                payload.width(),
                payload.color(),
                payload.lanesPerSide(),
                payload.centerLine(),
                payload.oneWay(),
                payload.laneChange(),
                payload.lanesPerDirection(),
                payload.laneGap()
        );
    }

    public static void handleDataUpdate(
            DataUpdatePayload payload,
            IPayloadContext context
    ) {
        // 防止其他维度的数据修改当前维度的缓存
        if (!payload.dimension().equals(
                ClientDataCache.getCurrentDimension()
        )) {
            return;
        }

        switch (payload.dataType()) {
            case LINE -> {
                switch (payload.operation()) {
                    case ADD -> ClientDataCache.addLine(
                            payload.line().orElseThrow()
                    );
                    case UPDATE -> ClientDataCache.updateLine(
                            payload.line().orElseThrow()
                    );
                    case REMOVE -> ClientDataCache.removeLine(payload.id());
                }
            }

            case POI -> {
                switch (payload.operation()) {
                    case ADD -> ClientDataCache.addPoi(
                            payload.poi().orElseThrow()
                    );
                    case UPDATE -> ClientDataCache.updatePoi(
                            payload.poi().orElseThrow()
                    );
                    case REMOVE -> ClientDataCache.removePoi(payload.id());
                }
            }
        }
    }

}
