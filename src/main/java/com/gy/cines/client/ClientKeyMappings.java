package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.gui.EditSettingsScreen;
import com.gy.cines.client.gui.PoiNavScreen;
import com.gy.cines.item.ModItems;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

/**
 * 客户端按键。
 *
 * 只在 “手持道路管理器” 时才有反应：
 * 举着编辑器按 G，打开默认宽度 / 颜色的设置界面；按 B，切换弯道往左还是往右拐。
 *
 * 按键可以在原版 “选项 -> 控制” 里改，分类是 Cines。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class ClientKeyMappings {

    public static final KeyMapping OPEN_SETTINGS = new KeyMapping(
            "key.cines.open_settings",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_G,
            "key.categories.cines"
    );

    /** 切换弯道方向（右手边 / 左手边）；只在手持道路管理器时有效 */
    public static final KeyMapping TOGGLE_CURVE_SIDE = new KeyMapping(
            "key.cines.toggle_curve_side",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_B,
            "key.categories.cines"
    );

    /** 打开 POI 导航列表；不需要手持物品，普通玩家也能用 */
    public static final KeyMapping OPEN_NAVIGATION = new KeyMapping(
            "key.cines.navigate",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_N,
            "key.categories.cines"
    );

    private ClientKeyMappings() {
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        event.register(OPEN_SETTINGS);
        event.register(TOGGLE_CURVE_SIDE);
        event.register(OPEN_NAVIGATION);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        // consumeClick：一次按下只会被处理一次，按住不会连续触发
        while (OPEN_SETTINGS.consumeClick()) {
            Minecraft minecraft = Minecraft.getInstance();

            if (minecraft.player == null) {
                continue;
            }

            // 只有举着编辑器才打开，避免这个按键在世界里误触
            if (!minecraft.player.getMainHandItem().is(ModItems.ROAD_MANAGER.get())) {
                continue;
            }

            EditSettingsScreen.open();
        }

        while (TOGGLE_CURVE_SIDE.consumeClick()) {
            Minecraft minecraft = Minecraft.getInstance();
            Player player = minecraft.player;

            // 只在举着道路管理器时生效，避免平时按 B 也弹提示
            if (player == null || !isHoldingRoadManager(player)) {
                continue;
            }

            boolean right = ClientEditDefaults.toggleCurveSide();

            // 拖拽中预览会马上变成另一边，这里再用动作栏文字确认一下当前方向
            player.displayClientMessage(
                    Component.translatable(right ? "cines.curve.right" : "cines.curve.left"),
                    true
            );
        }

        while (OPEN_NAVIGATION.consumeClick()) {
            Minecraft minecraft = Minecraft.getInstance();

            // 已经开着别的界面时不再叠一层；在游戏里按 N 才打开导航列表
            if (minecraft.player == null || minecraft.screen != null) {
                continue;
            }

            PoiNavScreen.open();
        }
    }

    private static boolean isHoldingRoadManager(Player player) {
        return player.getMainHandItem().is(ModItems.ROAD_MANAGER.get())
                || player.getOffhandItem().is(ModItems.ROAD_MANAGER.get());
    }
}
