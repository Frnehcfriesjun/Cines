package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.gui.RoadPropertyScreen;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import com.gy.cines.util.RoadPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 道路编辑物品的客户端交互。
 *
 * 左键的行为：
 * - 手持道路管理器时，用视线去 “点” 附近的道路；
 * - 点中了就取消这次左键（不破坏方块），并打开属性面板；
 * - 没点中就走原版逻辑，正常破坏方块。
 *
 * 为什么在客户端做拾取？
 * 玩家看到的是客户端的画面，判断 “鼠标指着哪条路” 必须在客户端做。
 * 但真正修改数据仍然要发请求给服务端，客户端说了不算。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class ClientRoadInteractions {

    /** 最远能点多远的道路（方块） */
    private static final double PICK_DISTANCE = 32.0D;

    private ClientRoadInteractions() {
    }

    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        Player player = event.getEntity();

        // 只在客户端处理，并且只处理本地玩家（服务端也会收到这个事件，跳过）
        if (!(player instanceof LocalPlayer localPlayer)) {
            return;
        }

        if (!event.getItemStack().is(ModItems.ROAD_MANAGER.get())) {
            return;
        }

        // 左键在这里是用来画路的（单条拖拽 / 批量车道），不能挖掉脚下方块。
        // 左右键同时按是批量模式的起手式，那一刻也要拦住。
        boolean batchGesture = Minecraft.getInstance().options.keyUse.isDown()
                && Minecraft.getInstance().options.keyAttack.isDown();

        if (batchGesture || RoadPlacement.isDragging() || RoadPlacement.isBatchMode()) {
            event.setCanceled(true);
            return;
        }

        LineSegment line = RoadPicker.pick(
                localPlayer.getEyePosition(),
                localPlayer.getViewVector(1.0F),
                PICK_DISTANCE,
                ClientDataCache.getLines()
        );

        if (line == null) {
            return;
        }

        // 点中了道路：这次左键不再破坏方块
        event.setCanceled(true);

        RoadPropertyScreen.open(line);
    }

    /**
     * 手持编辑器时，右键只用来拖拽画路。
     *
     * 不拦的话，右键点箱子会把箱子打开、右键点泥土会放方块，
     * 一边拖拽一边触发这些交互非常难受。
     */
    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getSide() != LogicalSide.CLIENT) {
            return;
        }

        if (!event.getItemStack().is(ModItems.ROAD_MANAGER.get())) {
            return;
        }

        event.setUseBlock(TriState.FALSE);
        event.setUseItem(TriState.FALSE);
    }
}
