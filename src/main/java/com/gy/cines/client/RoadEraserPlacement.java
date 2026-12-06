package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import com.gy.cines.util.RoadPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 道路删除器（客户端）。
 *
 * 用法：手持删除器，右键点一下道路 —— 点中哪一段就删哪一段。
 *
 * 为什么按下一次只删一条？
 * 按住右键时 tick 每 50ms 跑一次，不拦的话会沿视线一路删过去，
 * 而且服务端还有频率限制，会不停弹出 “请求太频繁”。
 * 所以这里用 armed 记 “这次按下还没删过”：删完之后要松开再按才能删下一条。
 *
 * 删除仍然发 removeLine 给服务端校验，本地不直接改缓存。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class RoadEraserPlacement {

    /** 和其他编辑器一致的最远拾取距离（方块） */
    private static final double PICK_DISTANCE = 32.0D;

    /** true 表示这次按下还没删过；按下后变 false，松开右键再变回 true */
    private static boolean armed = true;

    private RoadEraserPlacement() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tick(Minecraft.getInstance());
    }

    private static void tick(Minecraft minecraft) {
        if (minecraft.player == null
                || minecraft.level == null
                || minecraft.screen != null
                || !isHoldingEraser(minecraft.player)) {
            armed = true;
            return;
        }

        if (!minecraft.options.keyUse.isDown()) {
            armed = true;
            return;
        }

        if (!armed) {
            return;
        }

        armed = false;

        LineSegment line = RoadPicker.pick(
                minecraft.player.getEyePosition(),
                minecraft.player.getViewVector(1.0F),
                PICK_DISTANCE,
                ClientDataCache.getLines()
        );

        if (line != null) {
            CinesClientRequests.removeLine(line.id());
        }
    }

    private static boolean isHoldingEraser(Player player) {
        return player.getMainHandItem().is(ModItems.ROAD_ERASER.get())
                || player.getOffhandItem().is(ModItems.ROAD_ERASER.get());
    }
}
