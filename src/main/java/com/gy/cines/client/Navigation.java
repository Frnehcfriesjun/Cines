package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.path.DijkstraPathfinder;
import com.gy.cines.path.PathGraph;
import com.gy.cines.path.PathResult;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.List;
import java.util.UUID;

/**
 * 客户端导航状态。
 *
 * 玩家在 POI 导航界面里点一个 POI 后，这里会：
 * 1. 把道路数据构建成 {@link PathGraph}；
 * 2. 用 {@link DijkstraPathfinder} 算从玩家附近节点到 POI 节点的路线；
 * 3. 把沿真实曲线采样出来的折线交给渲染器画成一条高亮带子。
 *
 * 路线不是节点之间拉直线：每一段都沿它自己的贝塞尔曲线采样（见 {@link PathResult#points}），
 * 所以弯道上导航线会跟着路面一起弯，不会被切角。
 *
 * 寻路只在客户端做，因为它只是 “显示给你看”，不改变任何世界数据；
 * 真正写数据仍然走服务端校验。
 *
 * 道路被拖动 / 删除后线段列表会换成新对象，这里比较引用就知道要不要重算，
 * 不需要在每条编辑请求里手动通知导航。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class Navigation {

    /** 正在导航的 POI；null 表示没有导航 */
    private static UUID targetPoi;

    /** 路线上的节点坐标，按起点 -> 终点排列 */
    private static List<Vec3> points = List.of();

    /** 算这条路线时用的线段列表，用来判断数据有没有被改过 */
    private static List<LineSegment> cachedLines;

    private Navigation() {
    }

    /**
     * 开始导航到某个 POI。
     *
     * @return 成功算出一条路线时返回 true
     */
    public static boolean start(Poi poi) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return false;
        }

        List<LineSegment> lines = ClientDataCache.getLines();
        List<Vec3> route = route(minecraft.player.position(), poi.position(), lines);

        if (route == null) {
            message(minecraft, "cines.nav.unreachable");
            return false;
        }

        targetPoi = poi.id();
        points = route;
        cachedLines = lines;
        message(minecraft, "cines.nav.started", poi.label());

        return true;
    }

    public static void stop() {
        targetPoi = null;
        points = List.of();
        cachedLines = null;
    }

    public static boolean isNavigating() {
        return targetPoi != null;
    }

    public static List<Vec3> points() {
        return points;
    }

    /**
     * 数据变化时重算路线；POI 被删掉、路线断了就自动停止导航。
     */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (targetPoi == null) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            stop();
            return;
        }

        Poi poi = find(targetPoi);

        if (poi == null) {
            stop();
            return;
        }

        List<LineSegment> lines = ClientDataCache.getLines();

        if (lines == cachedLines) {
            return;
        }

        List<Vec3> rebuilt = route(minecraft.player.position(), poi.position(), lines);

        if (rebuilt == null) {
            stop();
            message(minecraft, "cines.nav.unreachable");
            return;
        }

        points = rebuilt;
        cachedLines = lines;
    }

    /** 玩家附近节点 -> POI 节点；走不通返回 null */
    private static List<Vec3> route(
            Vec3 from,
            Vec3 goal,
            List<LineSegment> lines
    ) {
        PathGraph graph = PathGraph.fromLines(lines);
        int start = graph.nearestNode(from);
        int end = graph.nearestNode(goal);

        if (start < 0 || end < 0) {
            return null;
        }

        PathResult result = DijkstraPathfinder.INSTANCE.findPath(graph, start, end);

        return result.found() ? result.points(graph) : null;
    }

    private static Poi find(UUID id) {
        for (Poi poi : ClientDataCache.getPois()) {
            if (poi.id().equals(id)) {
                return poi;
            }
        }

        return null;
    }

    private static void message(Minecraft minecraft, String key, Object... args) {
        if (minecraft.player == null) {
            return;
        }

        minecraft.player.displayClientMessage(
                Component.translatable(key, args),
                true
        );
    }
}
