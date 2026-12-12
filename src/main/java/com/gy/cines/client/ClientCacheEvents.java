
package com.gy.cines.client;

import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.client.render.ClientTrafficCache;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(
        modid = "cines",
        value = Dist.CLIENT
)
public class ClientCacheEvents {

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientDataCache.clear();
        ClientTrafficCache.clear();
        com.gy.cines.client.render.ClientJunctionCache.clear();
        // 默认设置也是服务端下发的，退出时恢复成初始值
        ClientEditDefaults.reset();
    }
}
