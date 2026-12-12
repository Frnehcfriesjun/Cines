
package com.gy.cines.network;

import com.gy.cines.network.payload.DataRequestPath;
import com.gy.cines.network.payload.DataRequestPayload;
import com.gy.cines.network.payload.DataUpdatePayload;
import com.gy.cines.network.payload.EditDefaultsPayload;
import com.gy.cines.network.payload.EditDefaultsSyncPayload;
import com.gy.cines.network.payload.FullSyncPayload;
import com.gy.cines.network.payload.JunctionRequestPayload;
import com.gy.cines.network.payload.JunctionSplitPayload;
import com.gy.cines.network.payload.JunctionSyncPayload;
import com.gy.cines.network.payload.TrafficStatePayload;
import com.gy.cines.network.handler.ClientPayloadHandler;
import com.gy.cines.network.handler.ServerEditDefaultsHandler;
import com.gy.cines.network.handler.ServerRequestHandler;
import com.gy.cines.network.handler.ServerJunctionHandler;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(
        modid = "cines"
)
public class ModPayloads {

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");

        // 服务端 -> 客户端
        registrar.playToClient(
                FullSyncPayload.TYPE,
                FullSyncPayload.STREAM_CODEC,
                ClientPayloadHandler::handleFullSync
        );
        registrar.playToClient(
                DataUpdatePayload.TYPE,
                DataUpdatePayload.STREAM_CODEC,
                ClientPayloadHandler::handleDataUpdate
        );

        registrar.playToClient(
                EditDefaultsSyncPayload.TYPE,
                EditDefaultsSyncPayload.STREAM_CODEC,
                ClientPayloadHandler::handleEditDefaultsSync
        );

        // 交通快照：服务端模拟线程算好，客户端只负责画
        registrar.playToClient(
                TrafficStatePayload.TYPE,
                TrafficStatePayload.STREAM_CODEC,
                ClientPayloadHandler::handleTrafficState
        );

        // 每个路口自己的数据（含可选红绿灯）
        registrar.playToClient(
                JunctionSyncPayload.TYPE,
                JunctionSyncPayload.STREAM_CODEC,
                ClientPayloadHandler::handleJunctionSync
        );

        // 客户端 -> 服务端
        registrar.playToServer(
                DataRequestPayload.TYPE,
                DataRequestPayload.STREAM_CODEC,
                ServerRequestHandler::handle
        );
        registrar.playToServer(
                DataRequestPath.TYPE,
                DataRequestPath.STREAM_CODEC,
                ServerRequestHandler::handlePath
        );
        registrar.playToServer(
                EditDefaultsPayload.TYPE,
                EditDefaultsPayload.STREAM_CODEC,
                ServerEditDefaultsHandler::handle
        );
        registrar.playToServer(
                JunctionRequestPayload.TYPE,
                JunctionRequestPayload.STREAM_CODEC,
                ServerJunctionHandler::handle
        );
        registrar.playToServer(
                JunctionSplitPayload.TYPE,
                JunctionSplitPayload.STREAM_CODEC,
                ServerJunctionHandler::handleSplit
        );
    }
}
