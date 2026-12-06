package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.gui.SignalScreen;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.client.render.ClientSignalCache;
import com.gy.cines.item.ModItems;
import com.gy.cines.traffic.SignalConfig;
import com.gy.cines.traffic.TrafficSignals;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 信号灯配置器的客户端交互。
 *
 * 右键点红绿灯（灯杆 / 灯头附近）就会打开这个路口的配置界面：
 * 相位（绿灯、黄灯、相位偏移、是否互换）和灯的位置（横向 / 纵向偏移、杆高）。
 *
 * 一次按下只处理一次，按住右键不会连续弹界面。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class SignalPlacement {

    /** 视线离灯柱多近算点中（格） */
    private static final double PICK_RADIUS = 1.3D;

    /** 最远能点多远的灯（格） */
    private static final double PICK_DISTANCE = 32.0D;

    /** 默认灯杆离路口中心的横向距离，和渲染保持一致 */
    private static final double LAMP_SIDE_OFFSET = 1.6D;

    private static boolean armed = true;

    private SignalPlacement() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tick(Minecraft.getInstance());
    }

    private static void tick(Minecraft minecraft) {
        if (minecraft.player == null
                || minecraft.level == null
                || !isHoldingTool(minecraft.player)) {
            armed = true;
            return;
        }

        if (minecraft.screen != null) {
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

        Vec3 target = RoadPlacement.targetPoint(minecraft, 0.0D);
        TrafficSignals.Lamp picked = pickLamp(minecraft, target);

        if (picked == null) {
            return;
        }

        SignalConfig config = ClientSignalCache.get(
                minecraft.level.dimension().location(),
                picked.node()
        );

        SignalScreen.open(picked.node(), config);
    }

    /**
     * 准星指着的最靠前的信号灯；没指着返回 null。
     *
     * @param target 准星碰到的第一个方块点；有方块时只看这么远，免得隔着墙选中
     */
    private static TrafficSignals.Lamp pickLamp(Minecraft minecraft, Vec3 target) {
        Player player = minecraft.player;

        if (player == null || minecraft.level == null) {
            return null;
        }

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0F);
        double limit = target == null
                ? PICK_DISTANCE
                : Math.min(PICK_DISTANCE, eye.distanceTo(target) + 1.0D);

        TrafficSignals.Lamp best = null;
        double bestAlong = limit;

        for (TrafficSignals.Lamp lamp : TrafficSignals.lamps(ClientDataCache.getLines())) {
            Vec3 center = lampCenter(minecraft, lamp);
            Vec3 offset = center.subtract(eye);
            double along = offset.dot(look);

            if (along <= 0.0D || along > bestAlong) {
                continue;
            }

            Vec3 closest = eye.add(look.scale(along));

            if (closest.distanceTo(center) > PICK_RADIUS) {
                continue;
            }

            bestAlong = along;
            best = lamp;
        }

        return best;
    }

    /** 灯柱中点的位置（按这个路口自己的配置算，和渲染出来的一致） */
    private static Vec3 lampCenter(Minecraft minecraft, TrafficSignals.Lamp lamp) {
        Vec3 approach = lamp.approach();
        Vec3 right = new Vec3(-approach.z, 0.0D, approach.x);
        SignalConfig config = ClientSignalCache.get(
                minecraft.level.dimension().location(),
                lamp.node()
        );

        Vec3 base = lamp.node()
                .add(right.scale(LAMP_SIDE_OFFSET + config.lateralOffset()))
                .subtract(approach.scale(config.alongOffset()));

        return base.add(0.0D, config.poleHeight() * 0.55D, 0.0D);
    }

    private static boolean isHoldingTool(Player player) {
        return player.getMainHandItem().is(ModItems.SIGNAL_TOOL.get())
                || player.getOffhandItem().is(ModItems.SIGNAL_TOOL.get());
    }
}
