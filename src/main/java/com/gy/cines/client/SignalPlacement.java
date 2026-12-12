package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.gui.SignalScreen;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.client.render.ClientSignalCache;
import com.gy.cines.client.render.ClientTrafficCache;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import com.gy.cines.traffic.SignalConfig;
import com.gy.cines.traffic.TrafficSignals;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 信号灯配置器的客户端交互。
 *
 * 右键点已有的红绿灯 → 打开这个路口的配置界面；
 * 右键点一个还没有灯的道路节点 → 在这里放一盏灯（默认相位），然后打开配置界面。
 *
 * 路口不再自动生成红绿灯，全部由玩家手动放置。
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

    /** 点地面时，离道路节点多近算选中这个节点（格） */
    private static final double NODE_SNAP_RADIUS = 3.0D;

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
        Vec3 node = picked != null ? picked.node() : nearestNode(target);

        if (node == null) {
            if (target != null) {
                minecraft.player.displayClientMessage(
                        Component.translatable("cines.signal.no_node"),
                        true
                );
            }

            return;
        }

        String key = SignalConfig.keyOf(node);
        SignalConfig config;

        if (ClientSignalCache.has(
                minecraft.level.dimension().location(),
                key
        )) {
            config = ClientSignalCache.get(minecraft.level.dimension().location(), key);
        } else {
            // 还没有灯：先放一盏默认的，服务端确认后就能看到
            config = defaultConfig(minecraft);
            CinesClientRequests.updateSignal(key, config);
        }

        SignalScreen.open(node, config);
    }

    /** 新灯的默认配置：绿灯 / 黄灯沿用服务端配置，位置全默认 */
    private static SignalConfig defaultConfig(Minecraft minecraft) {
        ClientTrafficCache.Snapshot snapshot = ClientTrafficCache.get(
                minecraft.level.dimension().location()
        );

        try {
            return new SignalConfig(
                    Math.max(SignalConfig.MIN_GREEN, snapshot.signalGreenSeconds()),
                    Math.max(SignalConfig.MIN_YELLOW, snapshot.signalYellowSeconds()),
                    0.0D,
                    0.0D,
                    0.0D,
                    SignalConfig.DEFAULT.poleHeight(),
                    false,
                    SignalConfig.DEFAULT.stopDistance(),
                    SignalConfig.DEFAULT.junctionArrows(),
                    SignalConfig.DEFAULT.crosswalk(),
                    SignalConfig.DEFAULT.crosswalkWidth()
            );
        } catch (IllegalArgumentException ignored) {
            return SignalConfig.DEFAULT;
        }
    }

    /** 准星指着的最靠前的信号灯；没指着返回 null */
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

        for (TrafficSignals.Lamp lamp : TrafficSignals.lamps(
                ClientDataCache.getLines(),
                ClientSignalCache.keys(minecraft.level.dimension().location())
        )) {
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

    /** 准星指着的地面附近最近的道路节点；太远就返回 null */
    private static Vec3 nearestNode(Vec3 target) {
        if (target == null) {
            return null;
        }

        Vec3 best = null;
        double bestDistance = NODE_SNAP_RADIUS;

        for (LineSegment line : ClientDataCache.getLines()) {
            for (Vec3 node : new Vec3[]{line.start(), line.end()}) {
                double distance = node.distanceTo(target);

                if (distance <= bestDistance) {
                    bestDistance = distance;
                    best = node;
                }
            }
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
