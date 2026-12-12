package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.gui.JunctionScreen;
import com.gy.cines.client.render.CinesWorldRenderer;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.client.render.ClientJunctionCache;
import com.gy.cines.client.render.ClientTrafficCache;
import com.gy.cines.data.Junction;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.RoadJunctions;
import com.gy.cines.item.ModItems;
import com.gy.cines.traffic.SignalConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 路口配置器的客户端交互。
 *
 * 右键点一个路口（或已有路口数据的节点）→ 打开这个路口的配置界面，红绿灯在界面里加。
 * 右键点一个还没有数据的道路节点 → 先建一条默认路口数据（不含灯）再打开界面。
 *
 * 路口和红绿灯都不再自动生成，全部由玩家手动放置。
 * 一次按下只处理一次，按住右键不会连续弹界面。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class JunctionPlacement {

    /** 点地面时，离路口多近算选中这个路口（格） */
    private static final double NODE_SNAP_RADIUS = 4.0D;

    private static boolean armed = true;

    private JunctionPlacement() {
    }

    /**
     * 只有真正三条及以上道路交汇的路口才允许配置。
     *
     * <p>两个来向的“路口”其实是拐角 / 接缝，红绿灯没有灯头可立，误加会变成一条
     * 永远不显示的灯数据，所以这里直接拒绝。
     */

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
        Vec3 node = nearestNode(minecraft, target);

        if (node == null) {
            if (target != null) {
                minecraft.player.displayClientMessage(
                        Component.translatable("cines.junction.no_node"),
                        true
                );
            }

            return;
        }

        if (!CinesWorldRenderer.isRealJunction(node)) {
            minecraft.player.displayClientMessage(
                    Component.translatable("cines.junction.not_a_junction"),
                    true
            );

            return;
        }

        String key = Junction.keyOf(node);
        Junction junction = ClientJunctionCache.get(
                minecraft.level.dimension().location(),
                key
        );

        if (junction == null) {
            // 还没有数据：先建一条默认路口（不给灯），服务端确认后就能看到附属物
            junction = Junction.create(node);
            CinesClientRequests.updateJunction(key, junction);
        }

        JunctionScreen.open(node, junction);
    }

    /** 新建红绿灯时的默认灯组：绿灯 / 黄灯沿用服务端配置，位置全默认 */
    public static SignalConfig defaultSignal(Minecraft minecraft) {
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
                    false
            );
        } catch (IllegalArgumentException ignored) {
            return SignalConfig.DEFAULT;
        }
    }

    /**
     * 准星指着的地面附近最近的路口节点；太远就返回 null。
     *
     * 优先选已经有路口数据的节点 —— 这样对着已经调过的路口右键能直接打开它，
     * 而不是被旁边新画的普通节点抢走。
     */
    private static Vec3 nearestNode(Minecraft minecraft, Vec3 target) {
        if (target == null) {
            return null;
        }

        Vec3 best = null;
        double bestDistance = NODE_SNAP_RADIUS;

        // 先看已有路口数据
        for (String key : ClientJunctionCache.keys(minecraft.level.dimension().location())) {
            Vec3 node = Junction.positionOf(key);

            if (node == null) {
                continue;
            }

            double distance = node.distanceTo(target);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = node;
            }
        }

        if (best != null) {
            return best;
        }

        // 再看所有路口中心：两条路交叉形成的路口没有节点，但有路口中心
        for (RoadJunctions.Junction junction : RoadJunctions.find(ClientDataCache.getLines())) {
            double distance = junction.position().distanceTo(target);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = junction.position();
            }
        }

        if (best != null) {
            return best;
        }

        for (LineSegment line : ClientDataCache.getLines()) {
            for (Vec3 node : new Vec3[]{line.start(), line.end()}) {
                double distance = node.distanceTo(target);

                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = node;
                }
            }
        }

        return best;
    }

    private static boolean isHoldingTool(Player player) {
        return player.getMainHandItem().is(ModItems.JUNCTION_TOOL.get())
                || player.getOffhandItem().is(ModItems.JUNCTION_TOOL.get());
    }
}
