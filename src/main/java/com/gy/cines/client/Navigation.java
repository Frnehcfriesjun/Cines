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
import net.minecraft.util.Mth;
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
 * 剩余距离由寻路结果里的真实路线长度（{@link PathResult#length()}）减去已经走过的那一段得到，
 * 每 tick 更新一次，HUD 直接读这个值显示。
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

    /** 导航目标的显示名称；HUD 用 */
    private static String targetName;

    /** 从最近节点到 POI 的路线（不含玩家自己那一段） */
    private static List<Vec3> route = List.of();

    /** 这条路线沿道路走的真实长度，来自寻路结果 */
    private static double routeLength;

    /** 路线折线上每个点离起点的累计长度，用来把玩家投影到路线中段 */
    private static double[] cumulative = new double[0];

    /** 沿道路还要走多远（方块），每 tick 更新一次 */
    private static double remaining;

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
        BuiltRoute built = build(origin, poi.position(), lines);

        if (built == null) {
            message(minecraft, "cines.nav.unreachable");
            return false;
        }

        targetPoi = poi.id();
        targetName = poi.label();
        apply(built, origin, lines);
        remaining = remaining(origin);
        message(minecraft, "cines.nav.started", poi.label());

        return true;
    }

    public static void stop() {
        targetPoi = null;
        targetName = null;
        route = List.of();
        routeLength = 0.0D;
        cumulative = new double[0];
        remaining = 0.0D;
        routeOrigin = null;
        cachedLines = null;
    }

    public static boolean isNavigating() {
        return targetPoi != null;
    }

    /** 导航目标的显示名称；没有导航时返回 null */
    public static String targetName() {
        return targetName;
    }

    /** 沿道路到导航点还剩多少方块；没有导航时返回 0 */
    public static double remainingDistance() {
        return remaining;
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

        if (dataChanged || moved) {
            BuiltRoute rebuilt = build(origin, poi.position(), lines);

            if (rebuilt == null) {
                stop();
                message(minecraft, "cines.nav.unreachable");
                return;
            }

            targetName = poi.label();
            apply(rebuilt, origin, lines);
        }

        // 就算没重算路线，玩家也在动，剩余距离每 tick 都要刷新
        remaining = remaining(origin);
    }

    private static void apply(BuiltRoute built, Vec3 origin, List<LineSegment> lines) {
        route = built.points();
        routeLength = built.length();
        cumulative = cumulative(route);
        routeOrigin = origin;
        cachedLines = lines;
    }

    private static double[] cumulative(List<Vec3> points) {
        double[] cumulative = new double[points.size()];

        for (int i = 1; i < points.size(); i++) {
            cumulative[i] = cumulative[i - 1] + points.get(i - 1).distanceTo(points.get(i));
        }

        return cumulative;
    }

    /**
     * 剩余路程：把玩家投影到路线上，算出已经走过多少，
     * 剩下的部分按寻路长度等比例换算，再加上玩家到路线的横向距离。
     */
    private static double remaining(Vec3 origin) {
        if (route.isEmpty()) {
            return 0.0D;
        }

        // 起点就是终点，或者路线短到没有长度：直接按直线距离算
        if (route.size() < 2 || cumulative[cumulative.length - 1] <= 1.0E-6D) {
            return routeLength + origin.distanceTo(route.get(0));
        }

        double total = cumulative[cumulative.length - 1];
        double bestDistanceSqr = Double.MAX_VALUE;
        double bestAlong = 0.0D;

        for (int i = 0; i + 1 < route.size(); i++) {
            Vec3 from = route.get(i);
            Vec3 to = route.get(i + 1);
            Vec3 segment = to.subtract(from);
            double segmentSqr = segment.lengthSqr();
            double t = segmentSqr <= 1.0E-9D
                    ? 0.0D
                    : Mth.clamp(origin.subtract(from).dot(segment) / segmentSqr, 0.0D, 1.0D);
            double distanceSqr = from.add(segment.scale(t)).distanceToSqr(origin);

            if (distanceSqr < bestDistanceSqr) {
                bestDistanceSqr = distanceSqr;
                bestAlong = cumulative[i] + Math.sqrt(segmentSqr) * t;
            }
        }

        double travelled = Mth.clamp(bestAlong / total, 0.0D, 1.0D);

        return Math.max(0.0D, routeLength * (1.0D - travelled) + Math.sqrt(bestDistanceSqr));
    }

    /** 玩家附近的路边点 -> POI 附近的路边点；走不通返回 null */
    private static BuiltRoute build(
            Vec3 from,
            Vec3 goal,
            List<LineSegment> lines
    ) {
        // 起终点都吸附到最近的道路曲线上，而不是先跳到最近的端点：
        // 人站在路中间时路线从脚下开始，POI 在路边时最后一段也贴着路
        PathGraph graph = PathGraph.fromLinesWithAnchors(lines, List.of(from, goal));
        int start = graph.nodeCount() - 2;
        int end = graph.nodeCount() - 1;

        if (start < 0 || end < 0 || start == end) {
            return null;
        }

        PathResult result = DijkstraPathfinder.INSTANCE.findPath(graph, start, end);

        if (!result.found()) {
            return null;
        }

        // 中线只是兜底：优先按车道 + 路口走向展开，导航线才会走在车道上、顺着路口转过去
        List<Vec3> points = lanePoints(result, graph, lines);

        return points.isEmpty() ? null : new BuiltRoute(points, result.length());
    }

    /**
     * 带车道偏移的路线点。
     *
     * <p>车道数据 / 路口缓存不完整时任何异常都退回中线结果，
     * 宁可导航线画在路中间，也不能因为它整条消失。</p>
     */
    private static List<Vec3> lanePoints(PathResult result, PathGraph graph, List<LineSegment> lines) {
        try {
            var level = Minecraft.getInstance().level;
            var dimension = level == null ? null : level.dimension().location();

            return LaneGuidance.points(result, graph, lines, dimension);
        } catch (RuntimeException ignored) {
            return result.points(graph);
        }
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

    /** 一条算好的路线：折线点 + 寻路给出的真实长度 */
    private record BuiltRoute(List<Vec3> points, double length) {
    }
}
