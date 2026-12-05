
package com.gy.cines.network.handler;

import com.gy.cines.server.data.RoadEditSessions;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

@EventBusSubscriber(
        modid = "cines"
)
public class ServerSyncEvents {

    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerSyncHandler.syncPlayer(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(
            PlayerEvent.PlayerChangedDimensionEvent event
    ) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerSyncHandler.syncPlayer(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerSyncHandler.syncPlayer(player);
        }
    }

    /**
     * 玩家退出时清掉服务端保存的频率限制记录。
     * 不加这一步也不会有功能问题，只是 UUID 会一直留在内存里。
     */
    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerRequestHandler.forgetPlayer(player.getUUID());
            // 没连完的道路起点也一起丢掉
            RoadEditSessions.clear(player.getUUID());
        }
    }
}
