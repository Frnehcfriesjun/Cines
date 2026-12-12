
package com.gy.cines.server.data;

import com.gy.cines.data.Junction;
import com.gy.cines.data.JunctionLanePreset;
import com.gy.cines.data.JunctionLinkMerge;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.data.RoadJunctions;
import com.gy.cines.traffic.SignalConfig;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import com.gy.cines.network.handler.ServerSyncHandler;
import com.gy.cines.network.payload.DataUpdatePayload;
import com.gy.cines.util.RoadPicker;



import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class CinesDataManager extends SavedData {

    private static final String DATA_NAME = "cines_data";

    /** 新端点离已有道路中线小于这个距离（方块），就把那条路在这一点拆开 */
    private static final double SPLIT_EPSILON = 0.08D;

    /** 交叉口拆分的吸附半径（格）：离交叉点这么近的道路都算经过它 */
    private static final double CROSSING_SPLIT_RADIUS = 0.75D;

    /** 拆分点离原有端点太近（曲线参数 0~1 的比例）就不拆，当作复用节点 */
    private static final double ENDPOINT_EPSILON = 0.02D;

    /** POI 离某个道路端点小于这个距离，就算它还挂在节点上 */
    private static final double POI_NODE_RADIUS = 1.0D;

    public static final Factory<CinesDataManager> FACTORY =
            new Factory<>(
                    CinesDataManager::new,
                    CinesDataManager::load,
                    null
            );

    private final Map<UUID, LineSegment> lines = new LinkedHashMap<>();
    private final Map<UUID, Poi> pois = new LinkedHashMap<>();

    /** 每个路口的数据（含可选红绿灯），key 是量化后的节点坐标（{@link Junction#keyOf}） */
    private final Map<String, Junction> junctions = new LinkedHashMap<>();

    /** 每次数据变化 +1；交通模拟靠它判断要不要重建快照，比逐条通知简单也不容易漏 */
    private long revision;

    public CinesDataManager() {
    }

    // 获取当前维度的数据管理器
    public static CinesDataManager get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    /** 和 {@link #get} 一样，但这个维度还没有数据时返回 null，不会新建存档 */
    public static CinesDataManager peek(ServerLevel level) {
        return level.getDataStorage().get(FACTORY, DATA_NAME);
    }

    /** 数据版本号，每改一次 +1 */
    public long revision() {
        return revision;
    }

    @Override
    public void setDirty() {
        revision++;
        super.setDirty();
    }

    // -------------------- LineSegment --------------------

    public boolean addLine(ServerLevel level,LineSegment line) {
        if (lines.containsKey(line.id())) {
            return false;
        }

        // 端点落在已有道路中间时，先把那条路拆成两段。
        // 不拆的话只是 “看起来接上了”：数据上还是一条长路 + 一条短路端点重叠，
        // 以后做路口、限速、红绿灯时就分不清哪里是真正的节点。
        splitIfEndpointOnSegment(level, line.start());
        splitIfEndpointOnSegment(level, line.end());

        // 新路从已有道路中间横穿过去时，也在这里自动拆出一个真正的节点，
        // 否则两条路只是视觉上叠在一起，路口、红绿灯、停止线都建不出来。
        List<Vec3> crossings = new ArrayList<>();

        for (LineSegment other : List.copyOf(lines.values())) {
            crossings.addAll(RoadJunctions.crossingsBetween(line, other));
        }

        lines.put(line.id(), line);
        setDirty();
        ServerSyncHandler.broadcastLine(
                level,
                DataUpdatePayload.Operation.ADD,
                line.id(),
                line
        );
        for (Vec3 crossing : crossings) {
            splitCrossing(level, crossing);
        }

        ensureJunctionPresets(level);
        return true;
    }

    /**
     * 批量建路：一整组线段一次性落库。
     *
     * 顺序很重要：
     * 1. 先把这组端点里落在旧路上的旧线拆开（此时新线还没进入 lines）；
     * 2. 再统一加入新线。
     *
     * 如果反过来（或循环调用 addLine），先加进去的平行车道会被后面的车道当成旧路拆开，
     * 拐点会被拆得七零八落。这样处理后，折线上的每个拐点都是一个真正的节点。
     *
     * @return 真正加入的线段数量
     */
    public int addPath(ServerLevel level, List<LineSegment> segments) {
        List<LineSegment> accepted = new ArrayList<>(segments.size());

        for (LineSegment line : segments) {
            if (!lines.containsKey(line.id())) {
                accepted.add(line);
            }
        }

        if (accepted.isEmpty()) {
            return 0;
        }

        // 端点去重：一组车道里相邻两条线共用拐点，没必要重复扫描旧路
        List<Vec3> points = new ArrayList<>();

        for (LineSegment line : accepted) {
            addUniquePoint(points, line.start());
            addUniquePoint(points, line.end());
        }

        for (Vec3 point : points) {
            splitIfEndpointOnSegment(level, point);
        }

        for (LineSegment line : accepted) {
            lines.put(line.id(), line);
            ServerSyncHandler.broadcastLine(
                    level,
                    DataUpdatePayload.Operation.ADD,
                    line.id(),
                    line
            );
        }

        setDirty();
        ensureJunctionPresets(level);
        return accepted.size();
    }

    private static void addUniquePoint(List<Vec3> points, Vec3 point) {
        for (Vec3 existing : points) {
            if (existing.distanceTo(point) <= SPLIT_EPSILON) {
                return;
            }
        }

        points.add(point);
    }

    /**
     * 如果这个点正好落在某条已有道路的中间，就把那条路在这一点拆成两段。
     *
     * 为什么用几何判断而不是让客户端告诉我 “拆哪条”：
     * 客户端可以乱说，服务端只信自己算出来的结果；而且这样
     * 物品直连、网络请求、以后其它入口都自动拥有同样的行为。
     */
    private void splitIfEndpointOnSegment(ServerLevel level, Vec3 point) {
        for (LineSegment existing : List.copyOf(lines.values())) {
            RoadPicker.ClosestPoint closest = RoadPicker.closestPoint(point, existing);

            if (closest.distance() > SPLIT_EPSILON) {
                continue;
            }

            // 太靠近原有端点：那是复用节点，不需要拆
            if (closest.t() <= ENDPOINT_EPSILON || closest.t() >= 1.0D - ENDPOINT_EPSILON) {
                continue;
            }

            splitLine(level, existing, closest.t());
            return;
        }
    }

    /**
     * 在曲线的 t 处把它拆成两条。
     *
     * 用 de Casteljau 算法拆分：两条子曲线的控制点由原控制点插值算出来，
     * 拆完之后形状和原来完全一样（不是 “拆成两条直线”，那会让弯道突然变钝）。
     */
    private Vec3 splitLine(ServerLevel level, LineSegment original, double t) {
        Vec3 p0 = original.start();
        Vec3 p1 = original.curve();
        Vec3 p2 = original.end();

        Vec3 leftControl = lerp(p0, p1, t);
        Vec3 rightControl = lerp(p1, p2, t);
        Vec3 splitPoint = lerp(leftControl, rightControl, t);

        LineSegment left = new LineSegment(
                p0, splitPoint, leftControl,
                original.width(), original.color(),
                original.direction(), original.laneChange(), UUID.randomUUID(),
                original.speedLimit(), original.lanesPerDirection(), original.stopDistance()
        );
        LineSegment right = new LineSegment(
                splitPoint, p2, rightControl,
                original.width(), original.color(),
                original.direction(), original.laneChange(), UUID.randomUUID(),
                original.speedLimit(), original.lanesPerDirection(), original.stopDistance()
        );

        lines.remove(original.id());
        lines.put(left.id(), left);
        lines.put(right.id(), right);
        setDirty();

        ServerSyncHandler.broadcastLine(
                level, DataUpdatePayload.Operation.REMOVE, original.id(), null
        );
        ServerSyncHandler.broadcastLine(
                level, DataUpdatePayload.Operation.ADD, left.id(), left
        );
        ServerSyncHandler.broadcastLine(
                level, DataUpdatePayload.Operation.ADD, right.id(), right
        );

        return splitPoint;
    }

    public boolean splitCrossing(ServerLevel level, Vec3 point) {
        boolean changed = false;
        Vec3 node = null;

        for (LineSegment existing : List.copyOf(lines.values())) {
            RoadPicker.ClosestPoint closest = RoadPicker.closestPoint(point, existing);

            if (closest.distance() > CROSSING_SPLIT_RADIUS) {
                continue;
            }

            if (closest.t() <= ENDPOINT_EPSILON || closest.t() >= 1.0D - ENDPOINT_EPSILON) {
                if (node == null) {
                    node = closest.point();
                }

                continue;
            }

            node = splitLine(level, existing, closest.t());
            changed = true;
        }

        if (changed && node != null) {
            moveJunctionKey(level, point, node);
        }

        return changed;
    }

    private void moveJunctionKey(ServerLevel level, Vec3 from, Vec3 to) {
        String oldKey = Junction.keyOf(from);
        String newKey = Junction.keyOf(to);

        if (oldKey.equals(newKey)) {
            return;
        }

        Junction moved = junctions.remove(oldKey);

        if (moved == null) {
            for (Map.Entry<String, Junction> entry : List.copyOf(junctions.entrySet())) {
                if (entry.getValue().position().distanceToSqr(from) <= 1.0D) {
                    moved = junctions.remove(entry.getKey());
                    break;
                }
            }
        }

        if (moved == null) {
            return;
        }

        Junction rebased = new Junction(
                to,
                moved.id(),
                moved.junctionArrows(),
                moved.crosswalk(),
                moved.crosswalkWidth(),
                moved.signal(),
                moved.laneLinks(),
                moved.armCount()
        );

        junctions.put(newKey, rebased);
        setDirty();
        ServerSyncHandler.broadcastJunctions(level, this);
    }
    private static Vec3 lerp(Vec3 from, Vec3 to, double t) {
        return from.add(to.subtract(from).scale(t));
    }

    public boolean removeLine(ServerLevel level,UUID id) {
        if (lines.remove(id) == null) {
            return false;
        }

        setDirty();
        ServerSyncHandler.broadcastLine(
                level,
                DataUpdatePayload.Operation.REMOVE,
                id,
                null
        );
        removeOrphanPois(level);
        ensureJunctionPresets(level);
        return true;
    }

    public boolean updateLine(ServerLevel level,LineSegment line) {
        if (!lines.containsKey(line.id())) {
            return false;
        }

        lines.put(line.id(), line);
        setDirty();
        ServerSyncHandler.broadcastLine(
                level,
                DataUpdatePayload.Operation.UPDATE,
                line.id(),
                line
        );
        removeOrphanPois(level);
        ensureJunctionPresets(level);
        return true;
    }

    public List<LineSegment> getLines() {
        return List.copyOf(lines.values());
    }

    /**
     * 新建路口时自动套用车道走向预设。
     *
     * <p>每次道路增删改之后重算一遍路口：还没有数据的路口直接补一份预设，
     * 已经有数据（用户调过）的路口一律不动。</p>
     */
    private void ensureJunctionPresets(ServerLevel level) {
        List<RoadJunctions.Junction> shapes = RoadJunctions.find(getLines());
        boolean changed = false;

        for (RoadJunctions.Junction shape : shapes) {
            String key = Junction.keyOf(shape.position());
            int arms = shape.arms().size();
            List<String> preset = JunctionLanePreset.links(shape);
            Junction existing = junctions.get(key);

            if (existing == null) {
                if (!preset.isEmpty()) {
                    junctions.put(key, Junction.create(shape.position())
                            .withLaneLinks(preset)
                            .withArmCount(arms));
                    changed = true;
                }

                continue;
            }

            // 已经有数据（可能被玩家改过）：只给“还没挂任何走向”的来向补预设。
            List<String> links = JunctionLinkMerge.merge(existing.laneLinks(), preset, arms, existing.armCount());
            Junction updated = existing.withLaneLinks(links).withArmCount(arms);

            if (links != existing.laneLinks() || existing.armCount() != arms) {
                junctions.put(key, updated);
                changed = true;
            }
        }

        if (changed) {
            setDirty();
            ServerSyncHandler.broadcastJunctions(level, this);
        }
    }

    /** 离某个点最近的路口几何（1 格以内），用来给新建的路口补预设 */
    private RoadJunctions.Junction shapeNear(Vec3 position) {
        RoadJunctions.Junction best = null;
        double bestDistance = 1.0D;

        for (RoadJunctions.Junction shape : RoadJunctions.find(getLines())) {
            double distance = shape.position().distanceTo(position);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = shape;
            }
        }

        return best;
    }

    // -------------------- Poi --------------------

    public boolean addPoi(ServerLevel level,Poi poi) {
        if (pois.containsKey(poi.id())) {
            return false;
        }

        pois.put(poi.id(), poi);
        setDirty();
        ServerSyncHandler.broadcastPoi(
                level,
                DataUpdatePayload.Operation.ADD,
                poi.id(),
                poi
        );
        return true;
    }

    public boolean removePoi(ServerLevel level,UUID id) {
        if (pois.remove(id) == null) {
            return false;
        }

        setDirty();
        ServerSyncHandler.broadcastPoi(
                level,
                DataUpdatePayload.Operation.REMOVE,
                id,
                null
        );
        return true;
    }

    public boolean updatePoi(ServerLevel level,Poi poi) {
        if (!pois.containsKey(poi.id())) {
            return false;
        }

        pois.put(poi.id(), poi);
        setDirty();
        ServerSyncHandler.broadcastPoi(
                level,
                DataUpdatePayload.Operation.UPDATE,
                poi.id(),
                poi
        );
        return true;
    }

    public List<Poi> getPois() {
        return List.copyOf(pois.values());
    }

    // -------------------- 路口数据 --------------------

    /** 所有路口数据（key 是量化后的节点坐标） */
    public Map<String, Junction> getJunctions() {
        return Map.copyOf(junctions);
    }

    public Junction getJunction(String key) {
        return junctions.get(key);
    }

    /**
     * 写入 / 覆盖某个路口的数据；传 null 等于删掉这个路口。
     *
     * 路口一旦存在就带着附属物（停止线距离、斑马线、箭头），有没有红绿灯只是其中一个字段。
     */
    public void setJunction(ServerLevel level, String key, Junction junction) {
        if (junction == null) {
            removeJunction(level, key);
            return;
        }

        Junction value = junction;

        // 第一次打开某个路口时，按车道数自动套一份走向预设；之后用户改过的配置原样保留。
        if (junctions.get(key) == null && value.laneLinks().isEmpty()) {
            RoadJunctions.Junction shape = shapeNear(value.position());

            if (shape != null) {
                List<String> links = JunctionLanePreset.links(shape);

                if (!links.isEmpty()) {
                    value = value.withLaneLinks(links).withArmCount(shape.arms().size());
                }
            }
        }

        junctions.put(key, value);
        setDirty();
        ServerSyncHandler.broadcastJunctions(level, this);
    }

    /** 删掉某个路口的数据，同步给客户端 */
    public void removeJunction(ServerLevel level, String key) {
        if (junctions.remove(key) == null) {
            return;
        }

        setDirty();
        ServerSyncHandler.broadcastJunctions(level, this);
    }

    /**
     * 删掉已经不属于任何道路端点的 POI，并同步给客户端。
     *
     * POI 是挂在道路节点上的（见 PoiPlacement）；节点所在的道路被删掉 / 移到别处后，
     * 这个 POI 既不会出现在导航图里，也没法再用 POI 工具点开，留着只会变成幽灵数据。
     * 所以每次线段变化后顺手清一遍。
     */
    private void removeOrphanPois(ServerLevel level) {
        for (UUID id : orphanPoiIds()) {
            removePoi(level, id);
        }
    }

    /** 没有道路端点支撑的 POI 的 ID */
    private List<UUID> orphanPoiIds() {
        Map<NodeCell, List<Vec3>> nodes = endpointBuckets();
        List<UUID> orphans = new ArrayList<>();

        for (Poi poi : pois.values()) {
            if (!hasEndpointNear(poi.position(), nodes)) {
                orphans.add(poi.id());
            }
        }

        return orphans;
    }

    /** 读档时用：直接丢掉孤儿 POI，这时还没有玩家在线，不需要广播 */
    private void dropOrphanPois() {
        Map<NodeCell, List<Vec3>> nodes = endpointBuckets();

        pois.entrySet().removeIf(
                entry -> !hasEndpointNear(entry.getValue().position(), nodes)
        );
    }

    /** 把所有道路端点按 {@link #POI_NODE_RADIUS} 大小的格子分桶，避免 POI 和端点两两比较 */
    private Map<NodeCell, List<Vec3>> endpointBuckets() {
        Map<NodeCell, List<Vec3>> buckets = new HashMap<>();

        for (LineSegment line : lines.values()) {
            addEndpoint(buckets, line.start());
            addEndpoint(buckets, line.end());
        }

        return buckets;
    }

    private static void addEndpoint(Map<NodeCell, List<Vec3>> buckets, Vec3 point) {
        buckets.computeIfAbsent(NodeCell.of(point), ignored -> new ArrayList<>()).add(point);
    }

    /** 这个位置附近（同一个桶 + 相邻 26 个桶）有没有道路端点 */
    private static boolean hasEndpointNear(Vec3 point, Map<NodeCell, List<Vec3>> buckets) {
        NodeCell base = NodeCell.of(point);
        double radiusSqr = POI_NODE_RADIUS * POI_NODE_RADIUS;

        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    List<Vec3> bucket = buckets.get(
                            new NodeCell(base.x() + dx, base.y() + dy, base.z() + dz)
                    );

                    if (bucket == null) {
                        continue;
                    }

                    for (Vec3 endpoint : bucket) {
                        if (endpoint.distanceToSqr(point) <= radiusSqr) {
                            return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    /** 端点分桶用的格子坐标 */
    private record NodeCell(int x, int y, int z) {

        static NodeCell of(Vec3 position) {
            return new NodeCell(
                    (int) Math.floor(position.x / POI_NODE_RADIUS),
                    (int) Math.floor(position.y / POI_NODE_RADIUS),
                    (int) Math.floor(position.z / POI_NODE_RADIUS)
            );
        }
    }

    // -------------------- 序列化 --------------------

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag lineList = new ListTag();

        for (LineSegment line : lines.values()) {
            CompoundTag entry = new CompoundTag();

            entry.putDouble("startX", line.start().x);
            entry.putDouble("startY", line.start().y);
            entry.putDouble("startZ", line.start().z);

            entry.putDouble("endX", line.end().x);
            entry.putDouble("endY", line.end().y);
            entry.putDouble("endZ", line.end().z);

            entry.putDouble("curveX", line.curve().x);
            entry.putDouble("curveY", line.curve().y);
            entry.putDouble("curveZ", line.curve().z);

            entry.putFloat("width", line.width());
            entry.putInt("color", line.color());
            entry.putString("direction", line.direction().name());
            entry.putBoolean("laneChange", line.laneChange());
            entry.putUUID("id", line.id());
            entry.putFloat("speedLimit", line.speedLimit());
            entry.putInt("lanes", line.lanesPerDirection());
            entry.putDouble("stopDistance", line.stopDistance());

            lineList.add(entry);
        }

        ListTag poiList = new ListTag();

        for (Poi poi : pois.values()) {
            CompoundTag entry = new CompoundTag();

            entry.putDouble("x", poi.position().x);
            entry.putDouble("y", poi.position().y);
            entry.putDouble("z", poi.position().z);

            entry.putString("type", poi.type().name());
            entry.putString("label", poi.label());
            entry.putInt("color", poi.color());
            entry.putUUID("id", poi.id());
            entry.putBoolean("navigable", poi.navigable());
            entry.putInt("residents", poi.residents());

            poiList.add(entry);
        }

        ListTag junctionList = new ListTag();

        for (Map.Entry<String, Junction> entry : junctions.entrySet()) {
            CompoundTag junctionTag = new CompoundTag();
            Junction junction = entry.getValue();

            junctionTag.putString("key", entry.getKey());
            junctionTag.putDouble("x", junction.position().x);
            junctionTag.putDouble("y", junction.position().y);
            junctionTag.putDouble("z", junction.position().z);
            junctionTag.putUUID("id", junction.id());
            junctionTag.putBoolean("junctionArrows", junction.junctionArrows());
            junctionTag.putBoolean("crosswalk", junction.crosswalk());
            junctionTag.putDouble("crosswalkWidth", junction.crosswalkWidth());
            junctionTag.putBoolean("hasSignal", junction.hasSignal());
            junctionTag.putInt("armCount", junction.armCount());

            if (!junction.laneLinks().isEmpty()) {
                ListTag linkList = new ListTag();

                for (String link : junction.laneLinks()) {
                    linkList.add(StringTag.valueOf(link));
                }

                junctionTag.put("laneLinks", linkList);
            }

            if (junction.hasSignal()) {
                SignalConfig signal = junction.signal();

                junctionTag.putDouble("green", signal.greenSeconds());
                junctionTag.putDouble("yellow", signal.yellowSeconds());
                junctionTag.putDouble("offset", signal.offsetSeconds());
                junctionTag.putDouble("lateral", signal.lateralOffset());
                junctionTag.putDouble("along", signal.alongOffset());
                junctionTag.putDouble("pole", signal.poleHeight());
                junctionTag.putBoolean("flip", signal.flipPhases());
            }

            junctionList.add(junctionTag);
        }

        tag.put("lines", lineList);
        tag.put("pois", poiList);
        tag.put("junctions", junctionList);

        return tag;
    }

    // -------------------- 反序列化 --------------------

    public static CinesDataManager load(
            CompoundTag tag,
            HolderLookup.Provider registries
    ) {
        CinesDataManager manager = new CinesDataManager();

        ListTag lineList = tag.getList("lines", Tag.TAG_COMPOUND);

        for (int i = 0; i < lineList.size(); i++) {
            CompoundTag entry = lineList.getCompound(i);

            if (!entry.hasUUID("id")) {
                continue;
            }

            try {
                Vec3 start = new Vec3(
                        entry.getDouble("startX"),
                        entry.getDouble("startY"),
                        entry.getDouble("startZ")
                );

                Vec3 end = new Vec3(
                        entry.getDouble("endX"),
                        entry.getDouble("endY"),
                        entry.getDouble("endZ")
                );

                // 老存档没有 curve 字段：当成直线（控制点取中点）
                Vec3 curve = entry.contains("curveX")
                        ? new Vec3(
                                entry.getDouble("curveX"),
                                entry.getDouble("curveY"),
                                entry.getDouble("curveZ")
                        )
                        : start.add(end).scale(0.5D);

                // 老存档没有方向 / 可变道 / 限速 / 车道数字段：按双向、可变道、不限速、每方向 1 条读入
                LineSegment line = new LineSegment(
                        start,
                        end,
                        curve,
                        entry.getFloat("width"),
                        entry.getInt("color"),
                        LineSegment.Direction.byName(entry.getString("direction")),
                        !entry.contains("laneChange") || entry.getBoolean("laneChange"),
                        entry.getUUID("id"),
                        entry.contains("speedLimit")
                                ? entry.getFloat("speedLimit")
                                : LineSegment.DEFAULT_SPEED_LIMIT,
                        entry.contains("lanes")
                                ? entry.getInt("lanes")
                                : LineSegment.DEFAULT_LANES_PER_DIRECTION,
                        entry.contains("stopDistance")
                                ? entry.getDouble("stopDistance")
                                : LineSegment.DEFAULT_STOP_DISTANCE
                );

                manager.lines.put(line.id(), line);
            } catch (IllegalArgumentException ignored) {
                // 跳过无效的线段数据
            }
        }

        ListTag poiList = tag.getList("pois", Tag.TAG_COMPOUND);

        for (int i = 0; i < poiList.size(); i++) {
            CompoundTag entry = poiList.getCompound(i);

            if (!entry.hasUUID("id")) {
                continue;
            }

            try {
                Vec3 position = new Vec3(
                        entry.getDouble("x"),
                        entry.getDouble("y"),
                        entry.getDouble("z")
                );

                Poi.Type type = Poi.Type.byName(entry.getString("type"));

                // 老存档没有 navigable 字段：默认不可导航；
                // 没有 residents 字段：住宅按默认人数补齐，其它类型 0
                Poi poi = new Poi(
                        position,
                        type,
                        entry.getString("label"),
                        entry.getInt("color"),
                        entry.getUUID("id"),
                        entry.getBoolean("navigable"),
                        entry.contains("residents")
                                ? entry.getInt("residents")
                                : Poi.defaultResidents(type)
                );

                manager.pois.put(poi.id(), poi);
            } catch (IllegalArgumentException ignored) {
                // 跳过无效的 POI 数据
            }
        }

        // 节点所在的道路已经没了的 POI 直接丢掉，不要留成点不开的幽灵 POI
        manager.dropOrphanPois();

        ListTag junctionList = tag.getList("junctions", Tag.TAG_COMPOUND);

        for (int i = 0; i < junctionList.size(); i++) {
            CompoundTag entry = junctionList.getCompound(i);
            String key = entry.getString("key");

            if (key.isEmpty()) {
                continue;
            }

            try {
                Vec3 position = new Vec3(
                        entry.getDouble("x"),
                        entry.getDouble("y"),
                        entry.getDouble("z")
                );

                UUID id = entry.hasUUID("id") ? entry.getUUID("id") : UUID.randomUUID();

                SignalConfig signal = entry.getBoolean("hasSignal")
                        ? new SignalConfig(
                                entry.getDouble("green"),
                                entry.getDouble("yellow"),
                                entry.getDouble("offset"),
                                entry.getDouble("lateral"),
                                entry.getDouble("along"),
                                entry.getDouble("pole"),
                                entry.getBoolean("flip")
                        )
                        : null;

                manager.junctions.put(key, new Junction(
                        position,
                        id,
                        !entry.contains("junctionArrows") || entry.getBoolean("junctionArrows"),
                        !entry.contains("crosswalk") || entry.getBoolean("crosswalk"),
                        entry.contains("crosswalkWidth")
                                ? entry.getDouble("crosswalkWidth")
                                : Junction.DEFAULT_CROSSWALK_WIDTH,
                        signal,
                        readLaneLinks(entry),
                        entry.contains("armCount") ? entry.getInt("armCount") : 0
                ));
            } catch (IllegalArgumentException ignored) {
                // 跳过无效的路口数据
            }
        }

        // 老存档只有 signals：把每条信号灯配置升级成"带灯的路口"
        if (manager.junctions.isEmpty() && tag.contains("signals")) {
            ListTag signalList = tag.getList("signals", Tag.TAG_COMPOUND);

            for (int i = 0; i < signalList.size(); i++) {
                CompoundTag entry = signalList.getCompound(i);
                String key = entry.getString("key");
                Vec3 position = Junction.positionOf(key);

                if (position == null) {
                    continue;
                }

                try {
                    SignalConfig signal = new SignalConfig(
                            entry.getDouble("green"),
                            entry.getDouble("yellow"),
                            entry.getDouble("offset"),
                            entry.getDouble("lateral"),
                            entry.getDouble("along"),
                            entry.getDouble("pole"),
                            entry.getBoolean("flip")
                    );

                    manager.junctions.put(key, new Junction(
                            position,
                            UUID.randomUUID(),
                            !entry.contains("junctionArrows") || entry.getBoolean("junctionArrows"),
                            !entry.contains("crosswalk") || entry.getBoolean("crosswalk"),
                            entry.contains("crosswalkWidth")
                                    ? entry.getDouble("crosswalkWidth")
                                    : Junction.DEFAULT_CROSSWALK_WIDTH,
                            signal,
                            readLaneLinks(entry),
                            entry.contains("armCount") ? entry.getInt("armCount") : 0
                    ));
                } catch (IllegalArgumentException ignored) {
                    // 跳过无效的信号灯配置
                }
            }
        }

        return manager;
    }
    /** 读路口的车道走向表；老存档没有这个字段时返回空表（= 全部允许） */
    private static List<String> readLaneLinks(CompoundTag entry) {
        if (!entry.contains("laneLinks", Tag.TAG_LIST)) {
            return List.of();
        }

        ListTag list = entry.getList("laneLinks", Tag.TAG_STRING);
        List<String> links = new ArrayList<>(list.size());

        for (int i = 0; i < list.size(); i++) {
            links.add(list.getString(i));
        }

        return links;
    }
}