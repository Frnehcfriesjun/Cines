package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.gui.PoiScreen;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.Poi;
import com.gy.cines.item.ModItems;
import com.gy.cines.path.PathGraph;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * POI 工具的客户端交互。
 *
 * 右键点地面：准星落点会先吸到最近的道路节点（POI 只放在节点上），
 * 然后打开 POI 界面 —— 节点上没有 POI 就是新建，已经有了就编辑它。
 *
 * 为什么要求落在节点上？
 * POI 的意义是 “导航目的地”，导航图只有节点；放在路中间却不属于某个节点时，
 * 寻路还得再猜一次它连哪条路，容易出现 “图标在路边、路线接到别处” 的情况。
 *
 * 和其他编辑物品一样：一次按下只处理一次，按住不会连续弹界面。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class PoiPlacement {

    /** 落点离节点的最大距离（方块）；再远就提示 “附近没有道路节点” */
    private static final double NODE_SNAP_RADIUS = 3.0D;

    /** 同一个节点上已经有 POI 时，视为编辑它而不是再放一个 */
    private static final double SAME_POI_RADIUS = 0.75D;

    private static boolean armed = true;

    private PoiPlacement() {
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

        // POI 界面开着的时候不重置 armed：关掉界面后还按着的右键不会立刻再开一次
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

        if (target == null) {
            return;
        }

        PathGraph graph = PathGraph.fromLines(ClientDataCache.getLines());
        int node = graph.nearestNode(target);

        if (node < 0 || graph.position(node).distanceTo(target) > NODE_SNAP_RADIUS) {
            minecraft.player.displayClientMessage(
                    Component.translatable("cines.poi.no_node"),
                    true
            );
            return;
        }

        Vec3 position = graph.position(node);
        PoiScreen.open(position, findPoi(position));
    }

    /** 这个节点上已有的 POI；没有返回 null */
    private static Poi findPoi(Vec3 node) {
        Poi best = null;
        double bestDistance = SAME_POI_RADIUS;

        for (Poi poi : ClientDataCache.getPois()) {
            double distance = poi.position().distanceTo(node);

            if (distance <= bestDistance) {
                bestDistance = distance;
                best = poi;
            }
        }

        return best;
    }

    private static boolean isHoldingTool(Player player) {
        return player.getMainHandItem().is(ModItems.POI_TOOL.get())
                || player.getOffhandItem().is(ModItems.POI_TOOL.get());
    }
}
