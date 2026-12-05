
package com.gy.cines.network;

import com.gy.cines.network.payload.DataUpdatePayload;
import com.gy.cines.network.payload.FullSyncPayload;
import com.gy.cines.network.handler.ClientPayloadHandler;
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
    }
}
