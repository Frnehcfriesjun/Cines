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

import java.util.ArrayList;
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
 * 起点是实时的：寻路算出来的只是 “最近节点 -> POI” 那一段，
 * {@link #points()} 每次都会把玩家当前位置接在最前面，所以人往前走线也跟着走。
 * 玩家离 POI 够近后会自动结束导航，不用再手动按停止。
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

    /** 玩家离 POI 这么近就算到了（方块） */
    private static final double ARRIVE_RADIUS = 4.0D;

    /** 玩家每走这么远才重算一次寻路（方块）；线头本身每帧都跟着玩家 */
    private static final double REBUILD_DISTANCE = 1.0D;

    /** 玩家离第一个道路节点这么近时不再单独接一个线头（避免零长度段） */
    private static final double MIN_LEAD_DISTANCE = 0.1D;

    /** 正在导航的 POI；null 表示没有导航 */
    private static UUID targetPoi;

    /** 从最近节点到 POI 的路线（不含玩家自己那一段） */
    private static List<Vec3> route = List.of();

    /** 算这条路线时玩家的位置，用来判断人有没有走远 */
    private static Vec3 routeOrigin;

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

        Vec3 origin = minecraft.player.position();
        List<LineSegment> lines = ClientDataCache.getLines();
        List<Vec3> built = route(origin, poi.position(), lines);

        if (built == null) {
            message(minecraft, "cines.nav.unreachable");
            return false;
        }

        targetPoi = poi.id();
        route = built;
        routeOrigin = origin;
        cachedLines = lines;
        message(minecraft, "cines.nav.started", poi.label());

        return true;
    }

    public static void stop() {
        targetPoi = null;
        route = List.of();
        routeOrigin = null;
        cachedLines = null;
    }

    public static boolean isNavigating() {
        return targetPoi != null;
    }

    /**
     * 渲染用的折线：第一点是玩家当前位置，后面是沿道路走的路线。
     *
     * 每次调用都重新取玩家位置，所以线头始终在脚下，不需要等下一次寻路。
     */
    public static List<Vec3> points() {
        if (targetPoi == null || route.isEmpty()) {
            return List.of();
        }

        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return route;
        }

        Vec3 origin = minecraft.player.position();

        // 站在起点节点上时不要再塞一个几乎重合的点，否则带子会退化成零长度的一段
        if (origin.distanceTo(route.get(0)) < MIN_LEAD_DISTANCE) {
            return route;
        }

        List<Vec3> points = new ArrayList<>(route.size() + 1);
        points.add(origin);
        points.addAll(route);

        return List.copyOf(points);
    }

    /**
     * 数据变化、玩家走远了就重算路线；
     * POI 被删掉、路线断了就自动停止，走到 POI 附近也会自动停止。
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

        Vec3 origin = minecraft.player.position();

        // 到了导航点附近就不再画线，也不用人再按一次停止
        if (origin.distanceTo(poi.position()) <= ARRIVE_RADIUS) {
            stop();
            message(minecraft, "cines.nav.arrived", poi.label());
            return;
        }

        List<LineSegment> lines = ClientDataCache.getLines();
        boolean dataChanged = lines != cachedLines;
        boolean moved = routeOrigin == null
                || origin.distanceToSqr(routeOrigin) >= REBUILD_DISTANCE * REBUILD_DISTANCE;

        if (!dataChanged && !moved) {
            return;
        }

        List<Vec3> rebuilt = route(origin, poi.position(), lines);

        if (rebuilt == null) {
            stop();
            message(minecraft, "cines.nav.unreachable");
            return;
        }

        route = rebuilt;
        routeOrigin = origin;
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
