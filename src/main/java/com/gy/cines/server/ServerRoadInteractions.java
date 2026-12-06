package com.gy.cines.server;

import com.gy.cines.Cines;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import com.gy.cines.server.data.CinesDataManager;
import com.gy.cines.util.RoadPicker;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 服务端也要拦一次左键。
 *
 * 只取消客户端的事件是不够的：客户端只是不发送 “开始破坏方块” 的包，
 * 但恶意客户端（或者客户端/服务端判断不一致，比如延迟、数据还没同步完）
 * 仍然可以让服务端开始破坏方块。所以服务端用同样的射线判断再拦一次。
 *
 * 这里用的是服务端自己保存的道路数据（CinesDataManager），
 * 不依赖客户端送来的任何信息，玩家没法伪造。
 */
@EventBusSubscriber(
        modid = Cines.MODID
)
public final class ServerRoadInteractions {

    /** 和客户端保持一致的最远拾取距离 */
    private static final double PICK_DISTANCE = 32.0D;

    private ServerRoadInteractions() {
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        // 这个事件客户端和服务端都会触发，这里只管服务端
        if (event.getSide() != LogicalSide.SERVER) {
            return;
        }

        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        if (!event.getItemStack().is(ModItems.ROAD_MANAGER.get())) {
            return;
        }

        LineSegment line = RoadPicker.pick(
                player.getEyePosition(),
                player.getViewVector(1.0F),
                PICK_DISTANCE,
                CinesDataManager.get(player.serverLevel()).getLines()
        );

        if (line == null) {
            return;
        }

        // 点中了道路：这次左键不破坏方块
        event.setCanceled(true);
    }

    /**
     * 服务端也禁止右键交互：客户端说 “不要用方块”，服务端不能全信。
     * 否则一个改过的客户端仍然可以在手持编辑器时右键打开箱子。
     */
    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getSide() != LogicalSide.SERVER) {
            return;
        }

        if (!event.getItemStack().is(ModItems.ROAD_MANAGER.get())) {
            return;
        }

        event.setUseBlock(TriState.FALSE);
        event.setUseItem(TriState.FALSE);
    }
}
