package com.gy.cines.traffic;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.data.RoadJunctions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 交通模拟的核心：在 {@link TrafficWorld} 快照上生成车辆、跟车、路口让行。
 *
 * 只跑在模拟线程里（见 {@link TrafficSimulation}），不碰任何存档数据：
 * 每次 {@link #step} 读一份不可变快照，算完把不可变的 {@link TrafficFrame} 返回。
 *
 * 这一版刻意保持简单，但三条最基本的交通行为都是真的：
 * - **生成**：按路网总长决定目标车辆数（大约每 45 格一辆，最多 {@value #MAX_VEHICLES} 辆）；
 * - **跟车**：同一条路、同一方向上的前车距离小于 {@value #FOLLOW_DISTANCE} 格时减速，
 *   距离 {@value #MIN_GAP} 格时停住，不会互相穿模；
 * - **路口让行**：快走到终点时如果路口里已经有别的车，按车辆 ID 排优先级，
 *   只有优先级低的那辆等待，避免两辆车面对面死等；
 * - **选路**：到终点时在路口的出边里挑走向最接近的一条，不走回头路；
 *   单向道路到断头就消失，双向道路到断头才允许原地掉头。
 *
 * 道路数据一改（快照换了），路网重建；同一条路的车按线段 ID 保留，被删掉的路上的车直接移除。
 */
final class TrafficEngine {

    /** 目标车辆数：大约每这么多格路放一辆车 */
    static final double SPAWN_SPACING = 45.0D;

    /** 每个维度的车辆上限（默认值，服务端配置可以覆盖） */
    static final int MAX_VEHICLES = 400;

    /** 每个模拟步最多新生成几辆，避免读档瞬间一次性刷满 */
    static final int MAX_SPAWNS_PER_STEP = 4;

    /** 跟车距离：前车在这个距离内就开始减速 */
    static final double FOLLOW_DISTANCE = 8.0D;

    /** 最小车距：再近就完全停住 */
    static final double MIN_GAP = 3.6D;

    /** Inter-city cars only use roads with this speed limit or higher. */
    static final double INTERCITY_FAST_SPEED = 16.0D;

    /** Inter-city trips must span at least this distance (blocks). */
    static final double INTERCITY_MIN_DISTANCE = 200.0D;

    /** Upper bound of inter-city cars per dimension. */
    static final int MAX_INTERCITY = 96;

    /** One inter-city car per this many blocks of highway. */
    static final double INTERCITY_SPACING = 260.0D;

    /** Pause (steps) when an inter-city car turns around. */
    static final int INTERCITY_TURNAROUND_STEPS = 30;

    /** 加速度 / 减速度（格 / 秒²） */
    static final double MAX_ACCEL = 2.8D;
    static final double MAX_DECEL = 6.0D;

    /** 路口让行：看向导车多久到路口，提前这么长时间开始放慢 */
    static final double YIELD_LOOKAHEAD_SECONDS = 1.8D;

    /** 让行时再留出的安全余量（秒） */
    static final double YIELD_MARGIN_SECONDS = 1.2D;

    /** 路口占用判定半径（格） */
    static final double BLOCK_RADIUS = 2.5D;

    /** 生成车辆时，离已有车辆至少这么远 */
    static final double SPAWN_CLEARANCE = 8.0D;

    /** 掉头 / 让行后的停顿步数 */
    static final int TURN_PAUSE_STEPS = 8;

    /** 离停车线多远开始按信号灯减速；太远就不管，免得整条路都提前刹车 */
    static final double SIGNAL_LOOKAHEAD = 8.0D;

    /** 车头离停止线的余量：停车时车头刚好在停止线前，而不是车身中心压线 */
    static final double SIGNAL_STOP_OFFSET = 1.2D;

    /** 黄灯时离停车线还有这么远就停下；已经贴近的直接过去 */
    static final double YELLOW_CLEAR_DISTANCE = 3.0D;

    /** 转向前后的限速（格 / 秒）：缓弯和急弯分开，车不会全速拐直角 */
    static final double TURN_SPEED_GENTLE = 8.0D;
    static final double TURN_SPEED_SHARP = 5.0D;

    /** 过弯时至少按这个速度推进曲线进度，免得车停住后卡在转弯里 */
    static final double MIN_TURN_SPEED = 3.0D;

    /** 离路口还有这么多格就开始拐：曲线长一点，车才是“拐过去”而不是原地瞬转 */
    static final double TURN_APPROACH = 12.0D;

    /** 转弯曲线拐进新车道后，至少走过这么多格才算挂好 */
    static final double TURN_EXIT_DISTANCE = 1.2D;

    /** 车头每秒最多转多少度：转弯时像过弯一样慢慢摆过去，不在节点上瞬间调头 */
    static final double TURN_RATE_DEGREES = 140.0D;

    /** 掉头时的最大转向角速度（度/秒）：比正常转弯快，但也不是瞬间翻转 */
    static final double TURN_RATE_REVERSE_DEGREES = 360.0D;

    /** 离终点这么近才开始看下一个路口该怎么转（占整段的比例） */
    static final double TURN_LOOKAHEAD_T = 0.6D;

    /** 到目的地后“停靠”的时长：上班约 10 秒，逛街 / 顺路兴趣点约 5 秒（20 步 = 1 秒） */
    static final int WORK_DWELL_STEPS = 200;
    static final int INTEREST_DWELL_STEPS = 100;

    /** 超车：前车小于这么近才考虑换道 */
    /**
     * 离车道尽头还剩多远才允许开始超车（停止线越长，要求离路口越远）。
     */
    static double overtakeMinimumRemaining(double stopDistance) {
        double base = NO_OVERTAKE_DISTANCE + LANE_SHIFT_DISTANCE;
        double junction = Math.max(
                OVERTAKE_JUNCTION_MARGIN,
                stopDistance + LANE_SHIFT_DISTANCE + 2.0D
        );

        return Math.max(base, junction);
    }

    static final double OVERTAKE_TRIGGER_GAP = 12.0D;

    /** 换道时目标车道前后要空出多少（格） */
    static final double OVERTAKE_CLEAR_AHEAD = 14.0D;
    static final double OVERTAKE_CLEAR_BEHIND = 8.0D;

    /** 换道后的冷却步数（40 步 = 2 秒），避免来回横跳 */
    static final int LANE_CHANGE_COOLDOWN_STEPS = 60;

    /** 离路口这么近就不再换道 */
    static final double NO_OVERTAKE_DISTANCE = 3.0D;

    /**
     * 距离车道终点（也就是路口）这么近时，既不超车也不并回原车道。
     *
     * <p>超车只该发生在路段中间：路口前几格换道，车会带着横向偏移进入路口，
     * 看起来就是在路口里变道、压着走向箭头拐弯。</p>
     */
    static final double OVERTAKE_JUNCTION_MARGIN = 16.0D;

    /**
     * 路口内“车体占用”的判定半径。
     *
     * <p>只在“谁先到路口”的时间上错开还不够：对方已经在路口里过弯时，
     * 它在我眼里根本不在同一个节点上（时间估算也不适用），直接冲进去就会撞上它的车体。</p>
     */
    static final double JUNCTION_BODY_RADIUS = 6.5D;

    /** 通行优先级：直行 &gt; 左转 &gt; 右转（数值越大越优先） */
    static final int PRIORITY_STRAIGHT = 3;
    static final int PRIORITY_LEFT = 2;
    static final int PRIORITY_RIGHT = 1;

    /** 与来向夹角小于约 37° 算直行 */
    static final double STRAIGHT_ANGLE_COS = 0.80D;

    /** 超车道并回原车道时，原车道前面至少要有这么长的空当 */
    static final double OVERTAKE_RETURN_GAP = 22.0D;

    /** 超车道并回原车道时，原车道后面至少要有这么长的空当 */
    static final double OVERTAKE_RETURN_BEHIND = 10.0D;

    /** 连续停这么多步就兜底解卡（20 步/秒时约 10 秒） */
    static final int STUCK_UNSTICK_STEPS = 200;

    /**
     * 变道时横向挪过去的距离（格）。
     *
     * <p>0 就是瞬间平移；设成 3~4 格时车会在小半个车道的长度里斜着并过去，
     * 看起来像真的打了方向，而不是被“推”到隔壁车道。</p>
     */
    static final double LANE_SHIFT_DISTANCE = 10.0D;

    /** 到目的地后继续下一趟时，回住宅的概率 */
    static final double RETURN_HOME_CHANCE = 0.4D;

    private final Random random;

    /** 交通总开关与密度，由服务端每 tick 从配置同步进来 */
    private volatile boolean enabled = true;
    private volatile int densityPercent = 100;
    private volatile int maxVehicles = MAX_VEHICLES;

    /** 当前游戏内时间（0 ~ 23999，0 = 早上 6 点），用来区分早晚高峰 / 夜间 */
    private volatile long timeOfDay = 6000L;

    /** 红绿灯的绿灯 / 黄灯时长（秒），由服务端配置同步进来 */
    private volatile double signalGreenSeconds = TrafficSignals.GREEN_SECONDS;
    private volatile double signalYellowSeconds = TrafficSignals.YELLOW_SECONDS;

    private TrafficWorld world = TrafficWorld.EMPTY;
    private final Map<ResourceLocation, Dimension> dimensions = new LinkedHashMap<>();

    private long steps;
    private double elapsedSeconds;

    TrafficEngine() {
        this(new Random());
    }

    TrafficEngine(long seed) {
        this(new Random(seed));
    }

    TrafficEngine(Random random) {
        this.random = random;
    }

    /** 走一步模拟；{@code seconds} 是这一步的时间（服务端 20tps 下是 0.05） */
    TrafficFrame step(TrafficWorld next, double seconds) {
        if (next != world) {
            rebuild(next);
            world = next;
        }

        for (Dimension dimension : dimensions.values()) {
            dimension.tick(seconds, elapsedSeconds);
        }

        steps++;
        elapsedSeconds += seconds;

        List<TrafficVehicle> vehicles = new ArrayList<>();
        List<PoiOccupancy> occupancies = new ArrayList<>();

        for (Dimension dimension : dimensions.values()) {
            dimension.export(vehicles, occupancies);
        }

        return new TrafficFrame(steps, elapsedSeconds, vehicles, occupancies);
    }

    /** 停掉模拟时清空状态 */
    void reset() {
        dimensions.clear();
        world = TrafficWorld.EMPTY;
        steps = 0L;
        elapsedSeconds = 0.0D;
    }

    /** 开关交通；关掉后已有的车会在后续几步里被清空 */
    void setEnabled(boolean value) {
        this.enabled = value;
    }

    /**
     * 车辆密度百分比：100 = 默认（约每 45 格一辆），0 = 不生成，上限 400。
     *
     * 密度调低时超出的车会被逐步移除，不会一下子全部消失。
     */
    void setDensityPercent(int value) {
        this.densityPercent = Math.max(0, Math.min(800, value));
    }

    boolean isEnabled() {
        return enabled;
    }

    int densityPercent() {
        return densityPercent;
    }

    /** 每个维度的车辆上限，服务端配置同步进来；范围 8 ~ 4000 */
    void setMaxVehicles(int value) {
        this.maxVehicles = Math.max(8, Math.min(4000, value));
    }

    int maxVehicles() {
        return maxVehicles;
    }

    /** 服务端每 tick 同步一次游戏内时间；0 = 早上 6 点，12000 = 傍晚 */
    void setTimeOfDay(long dayTime) {
        this.timeOfDay = Math.floorMod(dayTime, 24000L);
    }

    long timeOfDay() {
        return timeOfDay;
    }

    /** 服务端配置：红绿灯的绿灯 / 黄灯时长（秒） */
    void setSignalTiming(double greenSeconds, double yellowSeconds) {
        this.signalGreenSeconds = Math.max(1.0D, greenSeconds);
        this.signalYellowSeconds = Math.max(0.5D, yellowSeconds);
    }

    double signalGreenSeconds() {
        return signalGreenSeconds;
    }

    double signalYellowSeconds() {
        return signalYellowSeconds;
    }

    /** 当前是几点（0 ~ 23），Minecraft 的 0 tick 对应早上 6 点 */
    private int hourOfDay() {
        return (int) ((timeOfDay / 1000L + 6L) % 24L);
    }

    /**
     * 早晚高峰 / 夜间的车流系数。
     *
     * 早上 7~9 点、傍晚 17~19 点是高峰（1.5 倍），深夜 22~5 点只有三成车。
     */
    private double timeOfDayFactor() {
        int hour = hourOfDay();

        if ((hour >= 7 && hour < 9) || (hour >= 17 && hour < 19)) {
            return 1.5D;
        }

        if (hour >= 22 || hour < 5) {
            return 0.3D;
        }

        return 1.0D;
    }

    int vehicleCount() {
        int total = 0;

        for (Dimension dimension : dimensions.values()) {
            total += dimension.vehicles.size();
        }

        return total;
    }

    TrafficWorld world() {
        return world;
    }

    /**
     * 快照换了：重建每个维度的路网。
     *
     * 同一条线段上的车按 “线段 ID + 方向” 找回到新路网里，位置和速度都保留；
     * 找不到（道路被删 / 被合并）的车直接消失。
     */
    private void rebuild(TrafficWorld next) {
        Map<ResourceLocation, Dimension> previous = new HashMap<>(dimensions);

        dimensions.clear();

        for (TrafficSnapshot snapshot : next.dimensions()) {
            TrafficNetwork network = TrafficNetwork.build(snapshot.lines());
            Dimension dimension = new Dimension(
                    snapshot.dimension(),
                    network,
                    snapshot.pois(),
                    snapshot.junctions()
            );
            Dimension old = previous.get(snapshot.dimension());

            if (old != null) {
                dimension.carryOver(old);
            }

            dimensions.put(snapshot.dimension(), dimension);
        }
    }

    /**
     * 一个居民：住址 + 固定的工作地点 + 常驻兴趣 POI。
     *
     * 这些分配是稳定的（只由住宅 ID 和序号决定），所以重启 / 换维度后还是同一套。
     */
    private record Resident(String key, Poi home, Poi workplace, Poi interest) {
    }


    private final class Dimension {

        private final ResourceLocation id;
        private final TrafficNetwork network;
        private final List<Vehicle> vehicles = new ArrayList<>();
        private final Map<String, TrafficNetwork.Lane> lanesByKey = new HashMap<>();
        private final double totalLength;

        /** 住宅 POI：车辆从这里出门 */
        private final List<Poi> homes;

        /** 其它 POI：车辆的目的地 */
        private final List<Poi> destinations;

        /** 每个居民都有固定的住址、工作地点和常驻兴趣 POI */
        private final List<Resident> residents;

        /** 这个维度的 POI，按 ID 查（停靠点用 ID 记，方便算“里面有多少人”） */
        private final Map<UUID, Poi> poisById = new HashMap<>();

        /** 每个路口自己的数据（含可选红绿灯），key 是量化后的节点坐标 */
        private final Map<String, com.gy.cines.data.Junction> junctions = new HashMap<>();
        /** 路口几何形状（用来把车辆转向对到画出来的车道走向上），按需算一次 */
        private List<RoadJunctions.Junction> cachedShapes;

        /** 两条路交叉形成的路口（没有节点）上的红绿灯：按车道预存车辆该在哪个 t 停 */
        private final Map<TrafficNetwork.Lane, List<CrossingStop>> crossingStops = new HashMap<>();

        private record CrossingStop(double t, Vec3 node, SignalConfig config) {
        }

        /** 当前已经出门、还在路上的居民 key */
        private final java.util.Set<String> residentsAway = new java.util.HashSet<>();

        /** Length of highway-only roads, used to size inter-city traffic. */
        private final double fastLength;

        private Dimension(
                ResourceLocation id,
                TrafficNetwork network,
                List<Poi> pois,
                Map<String, com.gy.cines.data.Junction> junctions
        ) {
            this.id = id;
            this.network = network;
            this.junctions.putAll(junctions);
            this.totalLength = network.totalLength();
            java.util.Set<java.util.UUID> fastLines = new java.util.HashSet<>();
            double fast = 0.0D;

            for (TrafficNetwork.Lane fastLane : network.lanes()) {
                if (fastLane.line().speedLimit() >= INTERCITY_FAST_SPEED && fastLines.add(fastLane.line().id())) {
                    fast += fastLane.line().length();
                }
            }

            this.fastLength = fast;


            List<Poi> homeList = new ArrayList<>();
            List<Poi> destinationList = new ArrayList<>();

            for (Poi poi : pois) {
                poisById.put(poi.id(), poi);

                if (poi.type() == Poi.Type.HOUSE) {
                    homeList.add(poi);
                } else {
                    destinationList.add(poi);
                }
            }

            this.homes = List.copyOf(homeList);
            this.destinations = List.copyOf(destinationList);
            this.residents = buildResidents(this.homes, this.destinations);

            for (TrafficNetwork.Lane lane : network.lanes()) {
                lanesByKey.put(laneKey(lane.line(), lane.forward(), lane.laneIndex()), lane);
            }

            buildCrossingStops();
        }

        /**
         * 找出“没有节点、但两条路在这里交叉”的路口红绿灯。
         *
         * 这种路口在路网里没有 node，车辆会直接穿过去，所以按车道把“车辆会在哪个 t 经过路口”
         * 预先算好，红灯时在它前面停车。
         */
        private void buildCrossingStops() {
            if (junctions.isEmpty()) {
                return;
            }

            int samples = 48;

            for (Map.Entry<String, com.gy.cines.data.Junction> entry : junctions.entrySet()) {
                com.gy.cines.data.Junction junction = entry.getValue();

                if (!junction.hasSignal() || junction.signal() == null) {
                    continue;
                }

                Vec3 node = com.gy.cines.data.Junction.positionOf(entry.getKey());

                if (node == null) {
                    continue;
                }

                for (TrafficNetwork.Lane lane : network.lanes()) {
                    double bestT = -1.0D;
                    double bestDistance = Double.MAX_VALUE;

                    for (int i = 1; i < samples; i++) {
                        double candidate = i / (double) samples;
                        Vec3 point = lane.line().pointAt(lane.forward() ? candidate : 1.0D - candidate);
                        double distance = Math.hypot(point.x - node.x, point.z - node.z);

                        if (distance < bestDistance) {
                            bestDistance = distance;
                            bestT = candidate;
                        }
                    }

                    if (bestT <= 0.03D || bestT >= 0.97D) {
                        continue;
                    }

                    if (bestDistance > lane.line().halfRoadWidth() + 1.0D) {
                        continue;
                    }

                    crossingStops.computeIfAbsent(lane, key -> new ArrayList<>())
                            .add(new CrossingStop(bestT, node, junction.signal()));
                }
            }
        }

        /**
         * 给每栋住宅的每个居民分配固定的工作地点和常驻兴趣 POI。
         *
         * 分配只由（住宅 ID、第几个居民）决定，所以同一份存档读多少次结果都一样，
         * 不需要把居民表存进存档。
         */
        private List<Resident> buildResidents(List<Poi> homePois, List<Poi> otherPois) {
            List<Poi> workPois = new ArrayList<>();
            List<Poi> interestPois = new ArrayList<>();

            for (Poi poi : otherPois) {
                if (poi.type() == Poi.Type.OFFICE || poi.type() == Poi.Type.FACTORY) {
                    workPois.add(poi);
                } else {
                    interestPois.add(poi);
                }
            }

            // 没有办公 / 工厂时，其它 POI 也能当工作地点
            if (workPois.isEmpty()) {
                workPois.addAll(otherPois);
            }

            if (interestPois.isEmpty()) {
                interestPois.addAll(otherPois);
            }

            List<Resident> result = new ArrayList<>();

            for (Poi home : homePois) {
                for (int index = 0; index < home.residents(); index++) {
                    Poi workplace = pick(workPois, home, index, 1);
                    Poi interest = pick(interestPois, home, index, 2);

                    result.add(new Resident(
                            home.id() + "#" + index,
                            home,
                            workplace,
                            interest
                    ));
                }
            }

            return List.copyOf(result);
        }

        /** 按（住宅 ID、第几个居民、用途）稳定地挑一个 POI */
        private Poi pick(List<Poi> pool, Poi home, int index, int salt) {
            if (pool.isEmpty()) {
                return null;
            }

            int hash = home.id().hashCode() * 31 + index * 7 + salt * 131;

            return pool.get(Math.floorMod(hash, pool.size()));
        }

        /** 当前配置下这个维度应该有多少辆车 */
        private int targetVehicles() {
            if (!enabled || densityPercent <= 0 || totalLength <= 0.0D) {
                return 0;
            }

            double spacing = SPAWN_SPACING * 100.0D / densityPercent;
            double scaled = totalLength / spacing * timeOfDayFactor();
            int roadTarget = (int) Math.min(
                    maxVehicles,
                    Math.max(2.0D, scaled)
            );

            // 只有居民会出门：没有居民就没有车
            return Math.min(roadTarget, residents.size());
        }

        private String laneKey(LineSegment line, boolean forward, int laneIndex) {
            return line.id() + (forward ? "+" : "-") + "#" + laneIndex;
        }

        private void carryOver(Dimension old) {
            for (Vehicle vehicle : old.vehicles) {
                TrafficNetwork.Lane lane = lanesByKey.get(
                        laneKey(vehicle.lane.line(), vehicle.lane.forward(), vehicle.lane.laneIndex())
                );

                if (lane == null) {
                    continue;
                }

                vehicle.lane = lane;

                // 路线按 “线段 ID + 方向” 映射到新路网；有路段没了就改成随机游走
                ArrayDeque<TrafficNetwork.Lane> remapped = new ArrayDeque<>();
                boolean routeOk = true;

                for (TrafficNetwork.Lane oldLane : vehicle.route) {
                    TrafficNetwork.Lane mapped = lanesByKey.get(
                            laneKey(oldLane.line(), oldLane.forward(), oldLane.laneIndex())
                    );

                    if (mapped == null) {
                        routeOk = false;
                        break;
                    }

                    remapped.add(mapped);
                }

                vehicle.route = routeOk ? remapped : new ArrayDeque<>();

                if (!routeOk) {
                    // 目的地的路没了：这个人不再占着“出门”名额，车也直接消失
                    releaseResident(vehicle);
                    continue;
                }

                vehicles.add(vehicle);

                if (vehicle.residentKey != null) {
                    residentsAway.add(vehicle.residentKey);
                }
            }
        }

        private void releaseResident(Vehicle vehicle) {
            if (vehicle.residentKey != null) {
                residentsAway.remove(vehicle.residentKey);
                vehicle.residentKey = null;
            }
        }

        private void tick(double seconds, double clock) {
            int target = targetVehicles();
            int totalTarget = target + intercityTarget();

            // 密度调低或者关掉交通时，多出来的车逐步清掉，不会一下子全消失
            while (vehicles.size() > totalTarget) {
                Vehicle extra = null;

                for (int i = vehicles.size() - 1; i >= 0; i--) {
                    if (!vehicles.get(i).intercity) {
                        extra = vehicles.remove(i);
                        break;
                    }
                }

                if (extra == null) {
                    extra = vehicles.remove(vehicles.size() - 1);
                }

                releaseResident(extra);
            }

            for (int i = 0; i < MAX_SPAWNS_PER_STEP; i++) {
                spawn(target);
            }

            maintainIntercity();

            for (int i = vehicles.size() - 1; i >= 0; i--) {
                Vehicle vehicle = vehicles.get(i);

                if (!advance(vehicle, seconds, clock)) {
                    releaseResident(vehicle);
                    vehicles.remove(i);
                }
            }

            // 先把所有车都往前推，再统一做一次“最小车距”修正：
            // 分段端点、路口、超车并线这些地方前后车可能属于不同的车道对象，
            // 只按“同一条车道”查前车是查不到的，必须按实际世界坐标再兜一次底。
            separateVehicles();
        }

        /**
         * 保证任意两辆车之间至少留出 {@link #MIN_GAP} 的中心距。
         *
         * 只要 B 在 A 车头前方、横向偏差不大且距离小于 MIN_GAP，就把 A 往回夹一点。
         * 这一步很便宜（每维度最多几十辆车），但能彻底避免排队时前后穿模。
         */
        private void separateVehicles() {
            if (vehicles.size() < 2) {
                return;
            }

            // Bucket by lane: only compare cars inside the same lane, so this stays cheap when a city has many cars.
            Map<String, List<Vehicle>> byLane = new HashMap<>();

            for (Vehicle vehicle : vehicles) {
                if (vehicle.parkedPoi != null) {
                    continue;
                }

                byLane.computeIfAbsent(
                        laneKey(vehicle.lane.line(), vehicle.lane.forward(), vehicle.lane.laneIndex()),
                        key -> new ArrayList<>()
                ).add(vehicle);
            }

            for (List<Vehicle> group : byLane.values()) {
                if (group.size() < 2) {
                    continue;
                }

                for (int i = 0; i < group.size(); i++) {
                    Vehicle trailing = group.get(i);
                    Vec3 trailingPosition = trailing.lane.pointAt(trailing.t);
                    Vec3 forward = trailing.lane.directionAt(trailing.t);

                    if (forward.lengthSqr() < 1.0E-8D) {
                        continue;
                    }

                    for (int j = 0; j < group.size(); j++) {
                        if (i == j) {
                            continue;
                        }

                        Vehicle other = group.get(j);
                        Vec3 delta = other.lane.pointAt(other.t).subtract(trailingPosition);
                        double along = delta.dot(forward);

                        if (along < 0.0D || along >= MIN_GAP) {
                            continue;
                        }

                        double lateral = delta.subtract(forward.scale(along)).length();

                        if (lateral >= 1.2D) {
                            continue;
                        }

                        double pushBack = (MIN_GAP - along) / trailing.lane.length();

                        trailing.t = Math.max(0.0D, trailing.t - pushBack);
                        trailing.speed = Math.min(trailing.speed, Math.max(0.0D, other.speed));
                    }
                }
            }
        }

        /** 生成一辆车：只有居民会出门，没有居民就没有车（不再随机刷车） */
        /** How many cars currently belong to residents (inter-city cars are extra). */
        private int residentVehicles() {
            int count = 0;

            for (Vehicle vehicle : vehicles) {
                if (!vehicle.intercity) {
                    count++;
                }
            }

            return count;
        }

        /** Inter-city budget: driven by highway length only, so small towns get no traffic. */
        private int intercityTarget() {
            if (!enabled || densityPercent <= 0 || fastLength <= 0.0D) {
                return 0;
            }

            double spacing = INTERCITY_SPACING * 100.0D / densityPercent;
            double raw = fastLength / spacing;

            if (raw < 1.0D) {
                return 0;
            }

            return (int) Math.min(MAX_INTERCITY, raw);
        }

        /** Add or remove inter-city cars until the budget is met. */
        private void maintainIntercity() {
            int target = intercityTarget();
            int current = 0;

            for (Vehicle vehicle : vehicles) {
                if (vehicle.intercity) {
                    current++;
                }
            }

            while (current > target) {
                int index = -1;

                for (int i = vehicles.size() - 1; i >= 0; i--) {
                    if (vehicles.get(i).intercity) {
                        index = i;
                        break;
                    }
                }

                if (index < 0) {
                    break;
                }

                releaseResident(vehicles.remove(index));
                current--;
            }

            if (current < target) {
                spawnIntercity();
            }
        }

        /**
         * Spawn one inter-city car: pick two POIs far apart, drive there, turn around, drive back.
         * These cars do not consume residents, so highways between cities stay busy.
         */
        private void spawnIntercity() {
            if (poisById.size() < 2) {
                return;
            }

            List<Poi> all = new ArrayList<>(poisById.values());

            for (int attempt = 0; attempt < 16; attempt++) {
                Poi from = all.get(random.nextInt(all.size()));
                Poi to = all.get(random.nextInt(all.size()));

                if (from.id().equals(to.id())) {
                    continue;
                }

                if (from.position().distanceTo(to.position()) < INTERCITY_MIN_DISTANCE) {
                    continue;
                }

                int fromNode = network.nearestNode(from.position());
                int toNode = network.nearestNode(to.position());

                if (fromNode < 0 || toNode < 0 || fromNode == toNode) {
                    continue;
                }

                List<TrafficNetwork.Lane> route = network.route(fromNode, toNode);

                if (route.isEmpty()) {
                    continue;
                }

                TrafficNetwork.Lane lane = route.get(0);

                if (tooClose(lane.pointAt(0.05D))) {
                    continue;
                }

                UUID id = UUID.randomUUID();
                Vehicle vehicle = new Vehicle(id, lane, 0.05D, cruiseSpeed(id));

                vehicle.route = new ArrayDeque<>(route.subList(1, route.size()));
                vehicle.trip = true;
                vehicle.intercity = true;
                vehicle.intercityFrom = from.id();
                vehicle.intercityTo = to.id();
                vehicle.targetPoi = to.id();

                vehicles.add(vehicle);
                return;
            }
        }

        /** Inter-city car reached one end: pause briefly, then head to the other end. */
        private boolean arriveIntercity(Vehicle vehicle, int node) {
            UUID nextId = vehicle.targetPoi != null && vehicle.targetPoi.equals(vehicle.intercityTo)
                    ? vehicle.intercityFrom
                    : vehicle.intercityTo;

            Poi nextPoi = nextId == null ? null : poisById.get(nextId);

            if (nextPoi == null) {
                return false;
            }

            int nextNode = network.nearestNode(nextPoi.position());
            List<TrafficNetwork.Lane> route = nextNode == node ? List.of() : network.route(node, nextNode);

            vehicle.targetPoi = nextId;
            vehicle.pauseSteps = INTERCITY_TURNAROUND_STEPS;
            vehicle.speed = 0.0D;

            if (route.isEmpty()) {
                return true;
            }

            vehicle.lane = route.get(0);
            vehicle.t = 0.0D;
            vehicle.route = new ArrayDeque<>(route.subList(1, route.size()));

            return true;
        }
        private void spawn(int target) {
            if (residentVehicles() >= target || residents.isEmpty()) {
                return;
            }

            spawnResidentTrip();
        }

        /**
         * 让一个还宅在家的居民出门：先去上班（或去兴趣 POI），再顺路 / 直接回家。
         */
        private void spawnResidentTrip() {
            List<Resident> available = new ArrayList<>();

            for (Resident resident : residents) {
                if (!residentsAway.contains(resident.key())) {
                    available.add(resident);
                }
            }

            if (available.isEmpty()) {
                return;
            }

            Resident resident = available.get(random.nextInt(available.size()));
            Poi first = pickStop(resident);

            if (first == null) {
                return;
            }

            int homeNode = network.nearestNode(resident.home().position());
            int firstNode = network.nearestNode(first.position());

            if (homeNode < 0 || firstNode < 0) {
                return;
            }

            List<TrafficNetwork.Lane> route = network.route(homeNode, firstNode);

            if (route.isEmpty()) {
                return;
            }

            // 到工作地点后，有一定概率顺路去常驻兴趣 POI，最后一定回家
            ArrayDeque<UUID> stops = new ArrayDeque<>();

            if (resident.workplace() != null
                    && first == resident.workplace()
                    && resident.interest() != null
                    && !resident.interest().equals(resident.workplace())
                    && random.nextDouble() < 0.3D) {
                stops.add(resident.interest().id());
            }

            stops.add(resident.home().id());

            TrafficNetwork.Lane lane = route.get(0);

            if (tooClose(lane.pointAt(0.05D))) {
                return;
            }

            UUID vehicleId = UUID.randomUUID();
            Vehicle vehicle = new Vehicle(vehicleId, lane, 0.05D, cruiseSpeed(vehicleId));

            vehicle.route = new ArrayDeque<>(route.subList(1, route.size()));
            vehicle.trip = true;
            vehicle.residentKey = resident.key();
            vehicle.targetPoi = first.id();
            vehicle.remainingStops = stops;

            residentsAway.add(resident.key());
            vehicles.add(vehicle);
        }

        /** 这趟出门先去哪：早晚高峰更偏向上班，傍晚以后更偏向去兴趣点 */
        private Poi pickStop(Resident resident) {
            int hour = hourOfDay();
            double workChance = hour >= 5 && hour < 10
                    ? 0.85D
                    : hour >= 10 && hour < 16
                            ? 0.55D
                            : hour >= 16 && hour < 22
                                    ? 0.25D
                                    : 0.4D;

            boolean work = resident.workplace() != null
                    && (resident.interest() == null || random.nextDouble() < workChance);

            return work ? resident.workplace() : resident.interest();
        }

        /** 不同车型的巡航速度：货车慢、轿车快 */
        private double cruiseSpeed(UUID id) {
            return switch (TrafficVehicle.typeOf(id)) {
                case TrafficVehicle.TYPE_VAN -> 6.0D + random.nextDouble() * 3.0D;
                case TrafficVehicle.TYPE_TRUCK -> 5.0D + random.nextDouble() * 2.0D;
                default -> 8.0D + random.nextDouble() * 4.0D;
            };
        }

        private boolean tooClose(Vec3 position) {
            for (Vehicle vehicle : vehicles) {
                if (vehicle.lane.pointAt(vehicle.t).distanceTo(position) < SPAWN_CLEARANCE) {
                    return true;
                }
            }

            return false;
        }

        /**
         * 推进一辆车。
         *
         * @return false 表示这辆车应该被移除（单向断头路走到头了）
         */
        private boolean advance(Vehicle vehicle, double seconds, double clock) {
            if (vehicle.pauseSteps > 0) {
                vehicle.pauseSteps--;
                vehicle.speed = 0.0D;
                vehicle.debugReason = TrafficVehicle.REASON_PARKED;

                // 停够了就“从 POI 里开出来”，重新出现在路上；
                // 出口还堵着就先继续待着，免得一出来就和路上的车叠在一起
                if (vehicle.pauseSteps == 0) {
                    if (laneEntryBlocked(vehicle.lane, vehicle)) {
                        vehicle.pauseSteps = 1;
                        return true;
                    }

                    vehicle.parkedPoi = null;
                }

                return true;
            }

            // 正在过弯：位置沿转弯曲线走，走完再挂到新车道上。
            // 这样“看到的位置”和“逻辑位置”不会各走各的，不会出现漂移 / 抽搐。
            if (vehicle.turnNext != null) {
                vehicle.debugReason = TrafficVehicle.REASON_TURN;
                double curveSpeed = vehicle.turnSharp ? TURN_SPEED_SHARP : TURN_SPEED_GENTLE;
                double curveDelta = curveSpeed - vehicle.speed;
                double curveLimit = (curveDelta > 0.0D ? MAX_ACCEL : MAX_DECEL) * seconds;

                vehicle.speed += Math.max(-curveLimit, Math.min(curveLimit, curveDelta));

                double curveLength = Math.max(vehicle.turnLength, 0.05D);
                vehicle.turnElapsed += Math.max(vehicle.speed, MIN_TURN_SPEED) * seconds / curveLength;


                if (vehicle.turnElapsed >= 1.0D) {
                    vehicle.lane = vehicle.turnNext;
                    vehicle.t = vehicle.turnExitT;
                    vehicle.turnNext = null;
                    vehicle.turnElapsed = 0.0D;
                }

                updateHeading(vehicle, seconds);

                return true;
            }

            double length = vehicle.lane.length();

            // 被前车挡住时尝试换到相邻车道超车
            maybeOvertake(vehicle);

            // 进路口前就把走向约束套到路线头上：
            // 这样 L 在停止线之前就能算出来，不会出现“进路口才 L=2、而且已经转了不该转的方向”。
            constrainRouteAhead(vehicle);

            // 道路限速优先：设了限速就按限速开，没设才用车辆自己的速度
            float roadLimit = vehicle.lane.line().speedLimit();
            double desired = roadLimit > 0.0F ? roadLimit : vehicle.cruiseSpeed;

            double gap = gapAhead(vehicle);

            if (gap < FOLLOW_DISTANCE) {
                desired = Math.min(desired, Math.max(0.0D, (gap - MIN_GAP) * 2.5D));
            }

            // 路口让行要提前：按“谁先到路口”来配速，而不是等对方进圈再急刹
            desired = Math.min(desired, yieldPace(vehicle));

            if (vehicle.t > 0.85D && nodeBlocked(vehicle)) {
                desired = 0.0D;
            }

            // 要拐弯就提前减速，别全速过直角
            desired = Math.min(desired, turnSpeedLimit(vehicle));

            // 红灯：在停车线前减速停住
            double signalStopT = signalStopT(vehicle, clock);

            if (signalStopT >= 0.0D) {
                double distanceToStop = (signalStopT - vehicle.t) * length;

                desired = Math.min(desired, Math.max(0.0D, distanceToStop * 1.5D));
            }

            double delta = desired - vehicle.speed;
            double limit = (delta > 0.0D ? MAX_ACCEL : MAX_DECEL) * seconds;

            vehicle.speed += Math.max(-limit, Math.min(limit, delta));

            if (vehicle.speed < 0.01D) {
                vehicle.speed = 0.0D;
            }

            vehicle.debugReason = TrafficVehicle.REASON_MOVING;

            if (vehicle.speed <= 0.01D) {
                if (signalStopT >= 0.0D && vehicle.t >= signalStopT - 0.05D) {
                    vehicle.debugReason = TrafficVehicle.REASON_RED_LIGHT;
                } else if (gap < MIN_GAP + 0.5D) {
                    vehicle.debugReason = TrafficVehicle.REASON_FOLLOW;
                } else if (nodeBlocked(vehicle)) {
                    vehicle.debugReason = TrafficVehicle.REASON_NODE_YIELD;
                } else if (gap < FOLLOW_DISTANCE) {
                    vehicle.debugReason = TrafficVehicle.REASON_FOLLOW;
                } else {
                    vehicle.debugReason = TrafficVehicle.REASON_STUCK;
                }
            }

            double moved = vehicle.speed * seconds;
            vehicle.t += moved / length;

            advanceLaneShift(vehicle, moved);

            // 别蹭过停车线：这一步多走出来的距离直接退回线前
            if (signalStopT >= 0.0D && vehicle.t > signalStopT) {
                vehicle.t = signalStopT;
                vehicle.speed = 0.0D;
            }

            // 硬性最小车距：刹车再快也可能一步走过，这里直接夹住，
            // 保证排队 / 堵车时前后车不会穿模（车长 1.7~2.6 格，MIN_GAP 留了余量）
            Vehicle leader = leaderAhead(vehicle);

            if (leader != null) {
                double maxT = leader.t - MIN_GAP / length;

                if (vehicle.t > maxT) {
                    vehicle.t = Math.max(0.0D, maxT);
                    vehicle.speed = Math.min(vehicle.speed, Math.max(0.0D, leader.speed));
                }
            }

            // 兜底解卡：连续停住不动、又不是红灯 / 前面没车，就认为被“入口占用”卡死了，
            // 给一小段忽略占用的窗口让它挤过去（否则两辆车会互相等死，看起来就是停在路中间）。
            if (moved < 1.0E-4D) {
                vehicle.stuckSteps++;

                if (vehicle.stuckSteps > STUCK_UNSTICK_STEPS
                        && signalStopT < 0.0D
                        && gapAhead(vehicle) > MIN_GAP * 2.0D) {
                    vehicle.ignoreBlockSteps = 40;
                    vehicle.stuckSteps = 0;
                }
            } else {
                vehicle.stuckSteps = 0;
            }

            // 提前几格开始拐弯：曲线长一点，车才是真的“拐过去”
            if (beginTurnAhead(vehicle, signalStopT)) {
                updateHeading(vehicle, seconds);

                return true;
            }

            while (vehicle.t >= 1.0D) {
                // 下一条车道入口还堵着（刚有车开进去）就先停在线后，
                // 否则两辆车会在节点上叠在一起，看起来就是穿模。
                if (holdBeforeNode(vehicle)) {
                    vehicle.debugReason = TrafficVehicle.REASON_ENTRY_BLOCKED;
                    break;
                }

                if (!crossNode(vehicle)) {
                    return false;
                }
            }

            // 车头跟着车道切线走，但每秒最多转 TURN_RATE_DEGREES 度
            updateHeading(vehicle, seconds);

            return true;
        }

        /**
         * 平滑车头朝向。
         *
         * <p>以前 {@code TrafficVehicle.heading()} 直接取车道切线，车开过一个直角路口时
         * 朝向会在一个 tick 内跳 90°，看上去像 “原地转向”。这里改成朝目标角度
         * 以固定角速度逼近：车会先减速（{@link #turnSpeedLimit}）再拐过去，
         * 视觉上像过弯，而不是瞬间调头。</p>
         */
        private void updateHeading(Vehicle vehicle, double seconds) {
            double progress = turnProgress(vehicle);

            Vec3 direction = progress >= 0.0D
                    ? cubicTangent(
                            vehicle.turnFrom,
                            vehicle.turnControl1,
                            vehicle.turnControl2,
                            vehicle.turnTo,
                            progress
                    )
                    : vehicle.lane.directionAt(vehicle.t);

            if (direction.lengthSqr() < 1.0E-7D) {
                return;
            }

            double target = Math.atan2(direction.x, direction.z);

            // 掉头（车道方向反了）时允许转得更快一点，否则车会朝后开半秒才转过头。
            // 但仍然不是瞬间翻转，看起来是“快速掉头”而不是“原地转向”。
            boolean reversed = vehicle.headingReady
                    && vehicle.headingForward != vehicle.lane.forward();

            if (!vehicle.headingReady) {
                vehicle.heading = target;
                vehicle.headingReady = true;
                vehicle.headingForward = vehicle.lane.forward();
                return;
            }

            vehicle.headingForward = vehicle.lane.forward();

            // 归一化到 [-π, π]，避免在 ±180° 处绕远路
            double delta = Math.atan2(
                    Math.sin(target - vehicle.heading),
                    Math.cos(target - vehicle.heading)
            );
            double maxStep = Math.toRadians(reversed ? TURN_RATE_REVERSE_DEGREES : TURN_RATE_DEGREES) * seconds;

            if (Math.abs(delta) <= maxStep) {
                vehicle.heading = target;
            } else {
                vehicle.heading += Math.signum(delta) * maxStep;
            }
        }

        /**
         * 换到新车道时记下转弯轨迹：旧车道末端 → 新车道起点，用三次贝塞尔过渡。
         *
         * <p>角度很小（直行、贴着继续走）时不插值，免得直线被掰弯。</p>
         *
         * @return true 表示已经进入转弯状态，调用方不要把车直接挂到新车道上
         */
        /**
         * 提前开始过弯：离路口还有几格时，就从当前位置沿曲线拐进下一条车道。
         *
         * <p>以前要等车压到节点才开始插值，那条曲线只有一两格长，一帧就走完，
         * 看起来还是原地瞬转；现在从 8 格之前开始，曲线跨过停止线，才像真的过弯。</p>
         *
         * @return true 表示已经进入转弯状态，调用方不要再推进 t
         */
        private boolean beginTurnAhead(Vehicle vehicle, double signalStopT) {
            if (vehicle.turnNext != null) {
                return false;
            }

            // 车要走到停止线才允许开始拐：这样转弯弧的起点就是路口里那条走向箭头的起点
            double mouth = mouthT(vehicle.lane);

            if (vehicle.t < mouth - 1.0E-6D || signalStopT >= 0.0D) {
                return false;
            }

            TrafficNetwork.Lane next = peekNextLane(vehicle);

            if (next == null) {
                return false;
            }

            Vec3 from = vehicle.lane.pointAt(vehicle.t);
            Vec3 in = vehicle.lane.directionAt(Math.min(0.999D, Math.max(0.0D, vehicle.t)));

            // 关键：提前起弯这条路之前完全绕过了路口走向表（只有走到节点才算），
            // 所以画了车道走向车也不遵守。这里在起弯前先把目标车道收敛到允许的那条。
            next = constrainJunctionLane(vehicle, vehicle.lane, next, in);

            if (next == null || laneEntryBlocked(next, vehicle)) {
                return false;
            }

            // 出口就停在这条路自己的停止线上：和路口里画的走向箭头终点同一个位置，
            // 不会越过路口再往前多走几格
            double exitT = Math.min(next.line().stopDistance() / Math.max(next.length(), 1.0E-3D), 0.3D);
            Vec3 to = next.pointAt(exitT);
            Vec3 out = next.directionAt(exitT);

            if (in.lengthSqr() < 1.0E-7D || out.lengthSqr() < 1.0E-7D
                    || from.distanceTo(to) < 0.5D) {
                return false;
            }

            // 直行穿过路口：不需要拐弯曲线
            if (in.dot(out) > 0.978D) {
                return false;
            }

            if (!vehicle.route.isEmpty()
                    && vehicle.route.peekFirst().from() == vehicle.lane.to()) {
                vehicle.route.removeFirst();
            }

            // 和路口里画的走向箭头用同一条弧：二次贝塞尔，控制点是两条车道中心线的交点。
            // 二次曲线转成等价三次曲线，后面的“按距离推进 / 取切线”都还能复用。
            Vec3 control = lineIntersection(from, in, to, out.scale(-1.0D));

            if (control == null) {
                control = from.add(to).scale(0.5D);
            }

            // 开始拐弯时把变道过渡收掉，位置完全交给转弯曲线
            vehicle.laneShift = Vec3.ZERO;
            vehicle.laneShiftProgress = 1.0D;

            vehicle.turnFrom = from;
            vehicle.turnTo = to;
            vehicle.turnControl1 = from.add(control.subtract(from).scale(2.0D / 3.0D));
            vehicle.turnControl2 = to.add(control.subtract(to).scale(2.0D / 3.0D));
            vehicle.turnElapsed = 0.0D;
            vehicle.turnNext = next;
            vehicle.turnSharp = in.dot(out) <= 0.4D;
            vehicle.turnExitT = exitT;
            vehicle.t = 1.0D;
            vehicle.turnLength = 0.0D;

            Vec3 previous = from;

            for (int i = 1; i <= 16; i++) {
                Vec3 point = cubicPoint(
                        vehicle.turnFrom,
                        vehicle.turnControl1,
                        vehicle.turnControl2,
                        vehicle.turnTo,
                        i / 16.0D
                );

                vehicle.turnLength += point.distanceTo(previous);
                previous = point;
            }

            return true;
        }

        /** 停止线在车道上的位置（0..1）：距节点 stopDistance 格 */
        private static double mouthT(TrafficNetwork.Lane lane) {
            double length = Math.max(lane.length(), 1.0E-3D);
            double t = 1.0D - lane.line().stopDistance() / length;

            return Math.min(0.95D, Math.max(0.02D, t));
        }

        /** 两条水平直线（点 + 方向）的交点；平行时返回 null */
        private static Vec3 lineIntersection(Vec3 p1, Vec3 d1, Vec3 p2, Vec3 d2) {
            double denominator = d1.x * d2.z - d1.z * d2.x;

            if (Math.abs(denominator) < 1.0E-6D) {
                return null;
            }

            double ex = p2.x - p1.x;
            double ez = p2.z - p1.z;
            double t = (ex * d2.z - ez * d2.x) / denominator;

            return new Vec3(
                    p1.x + d1.x * t,
                    (p1.y + p2.y) / 2.0D,
                    p1.z + d1.z * t
            );
        }
        /**
         * 看下一条车道是什么，但不改动任何状态（不消耗路线）。
         *
         * @return 下一条车道；到站 / 路线对不上 / 断头路返回 null
         */
        private TrafficNetwork.Lane peekNextLane(Vehicle vehicle) {
            if (!vehicle.route.isEmpty()) {
                TrafficNetwork.Lane next = vehicle.route.peekFirst();

                return next.from() == vehicle.lane.to() ? next : null;
            }

            if (vehicle.trip) {
                // 到站了：要等车真正到节点再让居民下车
                return null;
            }

            return chooseNext(vehicle.lane);
        }

        private boolean startJunctionTurn(
                Vehicle vehicle,
                TrafficNetwork.Lane current,
                TrafficNetwork.Lane next
        ) {
            Vec3 in = current.directionAt(0.99D);

            // 路口画了“车道走向”的话，车辆必须在允许的车道里转，不能随便挑一条
            next = constrainJunctionLane(vehicle, current, next, in);

            // 起点也在本路自己的停止线上：画出来的走向箭头就是从停止线画到对面停止线的，
            // 车辆按同一条曲线走，看起来才会完全贴着箭头。
            double enterT = 1.0D - Math.min(
                    current.line().stopDistance() / Math.max(current.length(), 1.0E-3D),
                    0.45D
            );
            Vec3 from = current.pointAt(enterT);

            if (vehicle.laneShiftProgress < 1.0D) {
                double k = vehicle.laneShiftProgress;
                double eased = k * k * (3.0D - 2.0D * k);
                from = from.add(vehicle.laneShift.scale(1.0D - eased));
            }
            // 终点落在新路自己的停止线上，弧线跨过整个路口，又不会冲过出口
            double exitT = Math.min(next.line().stopDistance() / Math.max(next.length(), 1.0E-3D), 0.3D);
            Vec3 to = next.pointAt(exitT);

            if (from.distanceTo(to) < 0.05D) {
                return false;
            }

            Vec3 out = next.directionAt(exitT);

            if (in.lengthSqr() < 1.0E-7D || out.lengthSqr() < 1.0E-7D) {
                return false;
            }

            if (in.dot(out) > 0.978D) {
                return false;
            }

            // 把手长度和渲染走向箭头保持一致，两边画出来的才是同一条曲线
            double handle = Math.max(0.5D, Math.min(4.0D, from.distanceTo(to) * 0.55D));

            // 开始拐弯时把变道过渡收掉，位置完全交给转弯曲线
            vehicle.laneShift = Vec3.ZERO;
            vehicle.laneShiftProgress = 1.0D;

            vehicle.turnFrom = from;
            vehicle.turnTo = to;
            vehicle.turnControl1 = from.add(in.scale(handle));
            vehicle.turnControl2 = to.subtract(out.scale(handle));
            vehicle.turnElapsed = 0.0D;
            vehicle.turnNext = next;
            vehicle.turnSharp = in.dot(out) <= 0.4D;
            vehicle.turnExitT = exitT;
            // 曲线长度按采样估一下，用来把“走过的距离”换算成 0..1 的进度
            vehicle.turnLength = 0.0D;

            Vec3 previous = from;

            for (int i = 1; i <= 16; i++) {
                Vec3 point = cubicPoint(
                        vehicle.turnFrom,
                        vehicle.turnControl1,
                        vehicle.turnControl2,
                        vehicle.turnTo,
                        i / 16.0D
                );

                vehicle.turnLength += point.distanceTo(previous);
                previous = point;
            }

            return true;
        }

        /**
         * 按路口的“车道走向”（laneLinks）修正出口车道。
         *
         * <p>画出来的箭头是 (进口臂, 进口车道) → (出口臂, 出口车道)，车辆如果选了没画线的车道，
         * 就会和箭头对不上。这里把它改成同一条出口路上“被允许且最接近原选择”的车道；
         * 没有配置走向的路口（laneLinks 为空）完全不受影响。
         */
        /**
         * 把路线里“下一条车道”提前按路口走向约束一遍。
         *
         * <p>以前只在停止线 / 节点上才调用 {@link #constrainJunctionLane}，
         * 所以路线头如果是未规划过的车道，车会先拐进去、到路口里才被发现不允许。
         * 这里在每步推进前先约束路线头，既能让调试 L 值提前显示，也能保证转弯用的就是允许的那条。</p>
         */
        private void constrainRouteAhead(Vehicle vehicle) {
            if (vehicle.lane == null || vehicle.route.isEmpty() || vehicle.inConstrain) {
                return;
            }

            TrafficNetwork.Lane next = vehicle.route.peekFirst();

            if (next == null || next.from() != vehicle.lane.to()) {
                return;
            }

            Vec3 in = vehicle.lane.directionAt(0.99D);
            vehicle.inConstrain = true;

            try {
                TrafficNetwork.Lane constrained = constrainJunctionLane(
                        vehicle,
                        vehicle.lane,
                        next,
                        in,
                        false
                );

                if (constrained != null && constrained != next) {
                    vehicle.route.removeFirst();
                    vehicle.route.addFirst(constrained);

                    return;
                }

                // 当前车道根本没有通向这条出口的走向：趁离路口还远，提前换到相邻的、
                // 有这条走向的车道（相当于司机提前并到左转/右转道），而不是到了路口硬拐。
                if (!vehicle.debugExitAllowed) {
                    moveToLinkedApproachLane(vehicle, next, in);
                }
            } finally {
                vehicle.inConstrain = false;
            }
        }

        /** 提前并到相邻车道：前提是那条车道画了通往目标出口的走向，而且前后留得出空位。 */
        private void moveToLinkedApproachLane(
                Vehicle vehicle,
                TrafficNetwork.Lane next,
                Vec3 in
        ) {
            TrafficNetwork.Lane current = vehicle.lane;

            if (!current.line().laneChange() || current.line().lanesPerDirection() < 2) {
                return;
            }

            double remaining = (1.0D - vehicle.t) * current.length();

            // 太近了就别并线，免得并到一半压进路口
            if (remaining < Math.max(LANE_SHIFT_DISTANCE * 0.7D, 6.0D)) {
                return;
            }

            // 不只看左右相邻：三车道时“左转道”可能在隔一条的位置，
            // 这里先找出同向车道上离自己最近、且真的能到这个出口的那条，再朝它并一格。
            int best = -1;
            double bestDistance = Double.MAX_VALUE;

            for (int index = 0; index < current.line().lanesPerDirection(); index++) {
                if (index == current.laneIndex()) {
                    continue;
                }

                TrafficNetwork.Lane candidate = lanesByKey.get(
                        laneKey(current.line(), current.forward(), index)
                );

                if (candidate == null) {
                    continue;
                }

                vehicle.debugExitAllowed = false;
                constrainJunctionLane(vehicle, candidate, next, in, false);

                if (!vehicle.debugExitAllowed) {
                    continue;
                }

                double distance = Math.abs(index - current.laneIndex());

                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = index;
                }
            }

            if (best < 0) {
                return;
            }

            int step = Integer.signum(best - current.laneIndex());
            TrafficNetwork.Lane adjacent = lanesByKey.get(
                    laneKey(current.line(), current.forward(), current.laneIndex() + step)
            );

            if (adjacent == null
                    || !isLaneClear(vehicle, adjacent, OVERTAKE_CLEAR_AHEAD, OVERTAKE_CLEAR_BEHIND)) {
                return;
            }

            switchLane(vehicle, current, adjacent);
        }

        private TrafficNetwork.Lane constrainJunctionLane(
                Vehicle vehicle,
                TrafficNetwork.Lane current,
                TrafficNetwork.Lane next,
                Vec3 in
        ) {
            return constrainJunctionLane(vehicle, current, next, in, true);
        }

        private TrafficNetwork.Lane constrainJunctionLane(
                Vehicle vehicle,
                TrafficNetwork.Lane current,
                TrafficNetwork.Lane next,
                Vec3 in,
                boolean allowReroute
        ) {
            // 用“这条车道属于哪条路”来认来向，而不是用节点坐标去凑。
            // 立交 / 斜交路口的节点和路口中心经常差出好几格，按坐标找会直接找不到路口，
            // 表现就是“画了走向箭头但车不遵守”。

            if (vehicle.turnNext != null) {
                return next;
            }


            RoadJunctions.Junction shape = null;
            int fromArm = -1;

            // 两轮：先只认真地路口（>=3 来向），找不到再退到拐角/接缝的两臂几何。
            // 反过来会让“两臂接缝先命中 → arms<3 早退”，车就按原路线违规转弯。
            for (int pass = 0; pass < 2 && shape == null; pass++) {
                for (RoadJunctions.Junction candidate : junctionShapes()) {
                    if (pass == 0 && candidate.arms().size() < 3) {
                        continue;
                    }

                    for (int i = 0; i < candidate.arms().size(); i++) {
                        if (hasSource(candidate.arms().get(i), current.line())) {
                            shape = candidate;
                            fromArm = i;
                            break;
                        }
                    }

                    if (shape != null) {
                        break;
                    }
                }
            }

            // 兜底一：按 sources 没认出来，就按方向找最近的来向（斜交 / 批量车道常见）
            if (shape != null && fromArm < 0) {
                fromArm = armIndex(shape, in.scale(-1.0D));
            }

            // 兜底二：连路口几何都没按 sources 找到，就按节点最近的路口几何来认
            if (shape == null) {
                List<RoadJunctions.Junction> allShapes = junctionShapes();

                if (allShapes.isEmpty()) {
                    vehicle.debugLinks = -1;

                    return next;
                }

                // 路口中心有时落在两条路的交点（离节点很远），所以这里不再限制距离，
                // 直接取“停车线端点离本车最近”的那个路口几何。
                Vec3 mouth = current.pointAt(1.0D);
                double best = Double.MAX_VALUE;

                for (int pass = 0; pass < 2 && shape == null; pass++) {
                    for (RoadJunctions.Junction candidate : allShapes) {
                        if (pass == 0 && candidate.arms().size() < 3) {
                            continue;
                        }

                        double distance = candidate.position().distanceToSqr(mouth);

                        if (distance < best) {
                            best = distance;
                            shape = candidate;
                        }
                    }
                }

                if (shape == null) {
                    vehicle.debugLinks = -2;

                    return next;
                }

                fromArm = armIndex(shape, in.scale(-1.0D));
            }

            if (shape == null) {
                vehicle.debugLinks = -1;

                return next;
            }

            if (shape.arms().size() < 3) {
                vehicle.debugLinks = -3;

                return next;
            }

            if (fromArm < 0) {
                // -3 表示路口几何找到了，但“我是哪个来向”没认出来，和 -1（没找到路口）区分开
                vehicle.debugLinks = -3;

                return next;
            }

            com.gy.cines.data.Junction data = junctionNear(shape.position());

            if (data == null || data.laneLinks().isEmpty()) {
                vehicle.debugLinks = 0;

                return next;
            }

            // 用“车实际所在的车道”作进口车道。之前用 route 头（current.laneIndex()），
            // 路线在路口附近被改写时会和车所在车道错开一拍，表现就是 L 在两条车道之间反复跳。
            int fromLane = current.laneIndex();

            if (vehicle.lane != null && vehicle.lane.line() == current.line()
                    && vehicle.lane.forward() == current.forward()) {
                fromLane = vehicle.lane.laneIndex();
            }

            int matching = 0;

            for (String link : data.laneLinks()) {
                String[] parts = link.split(">");

                if (parts.length != 2) {
                    continue;
                }

                String[] from = parts[0].split(":");

                if (from.length != 2) {
                    continue;
                }

                try {
                    if (Integer.parseInt(from[0]) == fromArm
                            && Integer.parseInt(from[1]) == fromLane) {
                        matching++;
                    }
                } catch (NumberFormatException ignored) {
                    // 坏数据直接跳过
                }
            }

            vehicle.debugLinks = matching > 0 ? matching : -5;

            int toArm = armIndex(shape, next.directionAt(0.0D));

            if (fromArm < 0 || toArm < 0 || fromArm == toArm) {
                return next;
            }

            // 记住“这条进口车道到底能不能到这个出口来向”。
            // 只判断“有没有任何一条走向”是不够的：有走向不代表能去这辆车要去的那个方向。
            boolean exitAllowed = false;

            for (int lane = 0; lane < LineSegment.MAX_LANES_PER_DIRECTION; lane++) {
                if (data.isLinkAllowed(fromArm, fromLane, toArm, lane)) {
                    exitAllowed = true;
                    break;
                }
            }

            vehicle.debugExitAllowed = exitAllowed;

            if (data.isLinkAllowed(fromArm, fromLane, toArm, next.laneIndex())) {
                return next;
            }

            // 当前车道不允许拐向这条路。
            // 只在“真正起弯”时才允许换出口来向；提前约束时只修正同一出口上的车道，
            // 否则车会在离路口还很远的地方被悄悄改掉目的地，看起来就是“主动变道然后乱转”。
            if (allowReroute) {
                TrafficNetwork.Lane rerouted = rerouteAllowedArm(vehicle, shape, data, fromArm, current, next);

                if (rerouted != null) {
                    return rerouted;
                }
            }

            int best = -1;
            double bestDistance = Double.MAX_VALUE;

            for (int lane = 0; lane < LineSegment.MAX_LANES_PER_DIRECTION; lane++) {
                if (!data.isLinkAllowed(fromArm, fromLane, toArm, lane)) {
                    continue;
                }

                double distance = Math.abs(lane - next.laneIndex());

                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = lane;
                }
            }

            if (best < 0) {
                // 这个进口车道一条线都没画，宁可保持原样也不要卡住车
                return next;
            }

            for (TrafficNetwork.Lane candidate : network.lanes()) {
                if (candidate.laneIndex() == best
                        && candidate.forward() == next.forward()
                        && candidate.line() == next.line()) {
                    // 路线表里存的还是原来那条车道，换车道时必须同步替换，
                    // 否则过完路口路线头对不上当前车道，车就停在原地不动了
                    if (!vehicle.route.isEmpty() && vehicle.route.peekFirst() == next) {
                        vehicle.route.removeFirst();
                        vehicle.route.addFirst(candidate);
                    }

                    return candidate;
                }
            }

            return next;
        }

        /** 端点方向最贴近 dir 的那条来向/去向臂的序号（没有返回 -1） */
        /**
         * 当前车道不允许去原来那条路时的兜底：从画了走向的出口里挑一个“方向最接近原目标”的路，
         * 再在那条路上找一条允许对应走向的出口车道。找不到就返回 null，保持原样不卡死车。
         */
        private TrafficNetwork.Lane rerouteAllowedArm(
                Vehicle vehicle,
                RoadJunctions.Junction shape,
                com.gy.cines.data.Junction data,
                int fromArm,
                TrafficNetwork.Lane current,
                TrafficNetwork.Lane next
        ) {
            Vec3 wanted = next.directionAt(0.0D);
            int bestArm = -1;
            double bestDot = -2.0D;

            for (int arm = 0; arm < shape.arms().size(); arm++) {
                if (arm == fromArm) {
                    continue;
                }

                boolean allowed = false;

                for (int lane = 0; lane < LineSegment.MAX_LANES_PER_DIRECTION && !allowed; lane++) {
                    allowed = data.isLinkAllowed(fromArm, current.laneIndex(), arm, lane);
                }

                if (!allowed) {
                    continue;
                }

                double dot = shape.arms().get(arm).outward().dot(wanted);

                if (dot > bestDot) {
                    bestDot = dot;
                    bestArm = arm;
                }
            }

            if (bestArm < 0) {
                return null;
            }

            Vec3 node = network.node(current.to());
            Vec3 armDirection = shape.arms().get(bestArm).outward();

            for (TrafficNetwork.Lane lane : network.lanes()) {
                if (lane.pointAt(0.0D).distanceToSqr(node) > 4.0D) {
                    continue;
                }

                if (lane.directionAt(0.0D).dot(armDirection) < 0.85D) {
                    continue;
                }

                if (!data.isLinkAllowed(fromArm, current.laneIndex(), bestArm, lane.laneIndex())) {
                    continue;
                }

                if (!vehicle.route.isEmpty() && vehicle.route.peekFirst() == next) {
                    vehicle.route.removeFirst();
                    vehicle.route.addFirst(lane);
                }

                return lane;
            }

            return null;
        }

        private int armIndex(RoadJunctions.Junction shape, Vec3 dir) {
            int best = -1;
            double bestDot = 0.7D;

            for (int i = 0; i < shape.arms().size(); i++) {
                double dot = shape.arms().get(i).outward().dot(dir);

                if (dot > bestDot) {
                    bestDot = dot;
                    best = i;
                }
            }

            if (best >= 0) {
                return best;
            }

            // 兜底：弯道入口 / 短车道的方向会偏，0.7 太严会直接判成“没这个来向”。
            // 退一步只要方向大致朝外就认，取最接近的那个。
            bestDot = 0.15D;

            for (int i = 0; i < shape.arms().size(); i++) {
                double dot = shape.arms().get(i).outward().dot(dir);

                if (dot > bestDot) {
                    bestDot = dot;
                    best = i;
                }
            }

            return best;
        }

        /**
         * 找这个节点上挂的路口数据。
         *
         * <p>正常情况下按坐标字符串直接命中；但对不上的时候（老存档、坐标量化差异）
         * 退化成按距离找，避免“明明放了路口却没生效”。
         */
        private com.gy.cines.data.Junction junctionNear(Vec3 position) {
            com.gy.cines.data.Junction direct = junctions.get(com.gy.cines.data.Junction.keyOf(position));

            if (direct != null) {
                return direct;
            }

            double best = Double.MAX_VALUE;
            com.gy.cines.data.Junction found = null;

            for (com.gy.cines.data.Junction candidate : junctions.values()) {
                double distance = candidate.position().distanceToSqr(position);

                if (distance < 9.0D && distance < best) {
                    best = distance;
                    found = candidate;
                }
            }

            return found;
        }

        private com.gy.cines.data.Junction junctionAt(Vec3 node) {
            com.gy.cines.data.Junction direct = junctions.get(
                    com.gy.cines.data.Junction.keyOf(node)
            );

            if (direct != null) {
                return direct;
            }

            for (com.gy.cines.data.Junction candidate : junctions.values()) {
                if (candidate.position().distanceToSqr(node) < 9.0D) {
                    return candidate;
                }
            }

            return null;
        }

        /** 这条线是不是这个来向的来源线；按 id 比，避免不同实例导致 contains 落空 */
        private static boolean hasSource(RoadJunctions.Arm arm, LineSegment line) {
            if (arm.sources() == null || line == null) {
                return false;
            }

            for (LineSegment source : arm.sources()) {
                if (source != null && source.id().equals(line.id())) {
                    return true;
                }
            }

            return false;
        }
        private List<RoadJunctions.Junction> junctionShapes() {
            if (cachedShapes == null) {
                Set<LineSegment> unique = new LinkedHashSet<>();

                for (TrafficNetwork.Lane lane : network.lanes()) {
                    unique.add(lane.line());
                }

                cachedShapes = RoadJunctions.find(new ArrayList<>(unique));
            }

            return cachedShapes;
        }

        /** 转弯过渡的当前进度（0..1），没有过渡时返回 -1 */
        /** 当前实际位置（含变道过渡的横向偏移），保证起弯时不瞬移。 */
        private Vec3 currentPosition(Vehicle vehicle) {
            Vec3 position = vehicle.lane.pointAt(vehicle.t);

            if (vehicle.laneShiftProgress < 1.0D) {
                double k = vehicle.laneShiftProgress;
                double eased = k * k * (3.0D - 2.0D * k);
                position = position.add(vehicle.laneShift.scale(1.0D - eased));
            }

            return position;
        }

        private double turnProgress(Vehicle vehicle) {
            if (vehicle.turnNext == null || vehicle.turnFrom == null) {
                return -1.0D;
            }

            return Math.max(0.0D, Math.min(1.0D, vehicle.turnElapsed));
        }

        /** 三次贝塞尔取点 */
        private static Vec3 cubicPoint(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, double t) {
            double u = 1.0D - t;
            double a = u * u * u;
            double b = 3.0D * u * u * t;
            double c = 3.0D * u * t * t;
            double d = t * t * t;

            return new Vec3(
                    p0.x * a + p1.x * b + p2.x * c + p3.x * d,
                    p0.y * a + p1.y * b + p2.y * c + p3.y * d,
                    p0.z * a + p1.z * b + p2.z * c + p3.z * d
            );
        }

        /** 三次贝塞尔切线（用来算转弯时的车头方向） */
        private static Vec3 cubicTangent(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, double t) {
            double u = 1.0D - t;

            Vec3 a = p1.subtract(p0).scale(3.0D * u * u);
            Vec3 b = p2.subtract(p1).scale(6.0D * u * t);
            Vec3 c = p3.subtract(p2).scale(3.0D * t * t);

            return a.add(b).add(c);
        }

        /**
         * 下一条车道入口是否被占：占着就停在当前车道末端前 {@link #MIN_GAP} 格。
         *
         * @return true 表示已经拦住了这辆车（本步不再过节点）
         */
        private boolean holdBeforeNode(Vehicle vehicle) {
            if (vehicle.ignoreBlockSteps > 0) {
                vehicle.ignoreBlockSteps--;

                return false;
            }

            if (vehicle.route.isEmpty()) {
                return false;
            }

            TrafficNetwork.Lane next = vehicle.route.peekFirst();

            if (next == null || next.from() != vehicle.lane.to()) {
                return false;
            }

            if (!laneEntryBlocked(next, vehicle)) {
                return false;
            }

            vehicle.t = Math.max(0.0D, 1.0D - MIN_GAP / vehicle.lane.length());
            vehicle.speed = 0.0D;

            return true;
        }

        /** 目标车道上有没有车还堵在入口附近（离起点小于 MIN_GAP）；停着的车不算 */
        private boolean laneEntryBlocked(TrafficNetwork.Lane lane, Vehicle ignore) {
            for (Vehicle other : vehicles) {
                if (other == ignore
                        || other.parkedPoi != null
                        || !other.lane.line().id().equals(lane.line().id())
                        || other.lane.forward() != lane.forward()
                        || other.lane.laneIndex() != lane.laneIndex()) {
                    continue;
                }

                if (other.t * lane.length() < MIN_GAP) {
                    return true;
                }
            }

            return false;
        }

        /**
         * 这个路口现在对当前来向是不是红灯。
         *
         * @return 需要停车时返回停车线所在的 t；不用停（绿灯 / 黄灯 / 不是路口 / 已经过线）返回 -1
         */
        private double signalStopT(Vehicle vehicle, double clock) {
            double node = nodeSignalStopT(vehicle, clock);

            return node >= 0.0D ? node : crossingStopT(vehicle, clock);
        }

        /** 节点路口（路口数据挂在节点上）的红灯判断 */
        private double nodeSignalStopT(Vehicle vehicle, double clock) {
            Vec3 node = network.node(vehicle.lane.to());

            // 只有玩家放过的路口才有数据；没有数据的是普通节点，不会莫名停车。
            // 路口有数据但没有红绿灯时同样不停车——附属物（停止线、斑马线）跟灯无关。
            com.gy.cines.data.Junction junction = junctionAt(node);

            if (junction == null || !junction.hasSignal()) {
                return -1.0D;
            }

            double length = vehicle.lane.length();
            double stopT = 1.0D - (vehicle.lane.line().stopDistance() + SIGNAL_STOP_OFFSET) / length;

            if (stopT <= 0.0D || vehicle.t >= stopT) {
                return -1.0D;
            }

            if ((stopT - vehicle.t) * length > SIGNAL_LOOKAHEAD) {
                return -1.0D;
            }

            int state = TrafficSignals.state(
                    node,
                    vehicle.lane.directionAt(0.99D),
                    clock,
                    junction.signal()
            );

            if (state == TrafficSignals.RED) {
                return stopT;
            }

            // 黄灯：离得远就停，已经贴近停车线的继续通过
            if (state == TrafficSignals.YELLOW
                    && (stopT - vehicle.t) * length > YELLOW_CLEAR_DISTANCE) {
                return stopT;
            }

            return -1.0D;
        }

        /**
         * 两条路交叉形成的路口（没有节点）的红灯判断。
         *
         * @return 需要停车时返回停车线所在的 t；不用停返回 -1
         */
        private double crossingStopT(Vehicle vehicle, double clock) {
            List<CrossingStop> stops = crossingStops.get(vehicle.lane);

            if (stops == null || stops.isEmpty()) {
                return -1.0D;
            }

            double length = vehicle.lane.length();
            double result = -1.0D;

            for (CrossingStop stop : stops) {
                if (stop.t() <= vehicle.t) {
                    continue;
                }

                double stopT = stop.t() - (vehicle.lane.line().stopDistance() + SIGNAL_STOP_OFFSET) / length;

                if (stopT <= vehicle.t) {
                    continue;
                }

                if ((stopT - vehicle.t) * length > SIGNAL_LOOKAHEAD) {
                    continue;
                }

                int state = TrafficSignals.state(
                        stop.node(),
                        vehicle.lane.directionAt(stop.t()),
                        clock,
                        stop.config()
                );

                boolean shouldStop = state == TrafficSignals.RED
                        || (state == TrafficSignals.YELLOW
                        && (stopT - vehicle.t) * length > YELLOW_CLEAR_DISTANCE);

                if (shouldStop && (result < 0.0D || stopT < result)) {
                    result = stopT;
                }
            }

            return result;
        }

        /**
         * 根据下一个路口的转向角度限制车速；直行、掉头以外的情况都按缓 / 急弯处理。
         *
         * 只在快走到终点时才看，避免整段路都提前减速。
         */
        private double turnSpeedLimit(Vehicle vehicle) {
            if ((1.0D - vehicle.t) * vehicle.lane.length() > TURN_APPROACH) {
                return Double.MAX_VALUE;
            }

            TrafficNetwork.Lane next = vehicle.route.isEmpty()
                    ? chooseNext(vehicle.lane)
                    : vehicle.route.peekFirst();

            if (next == null) {
                return Double.MAX_VALUE;
            }

            double dot = vehicle.lane.directionAt(0.99D).dot(next.directionAt(0.01D));

            if (dot > 0.85D) {
                return Double.MAX_VALUE;
            }

            return dot > 0.4D ? TURN_SPEED_GENTLE : TURN_SPEED_SHARP;
        }

        /** 到终点：有路线就按路线走；到目的地就消失；随机游走才现场挑路 */
        private boolean crossNode(Vehicle vehicle) {
            TrafficNetwork.Lane current = vehicle.lane;
            double overflow = Math.max(0.0D, vehicle.t - 1.0D) * current.length();
            TrafficNetwork.Lane next;

            if (!vehicle.route.isEmpty()) {
                next = vehicle.route.peekFirst();

                // 路线上的边必须从当前节点出发；对不上说明数据变了，退回随机游走
                if (next.from() == current.to()) {
                    vehicle.route.removeFirst();
                } else {
                    vehicle.route.clear();
                    vehicle.trip = false;
                    next = chooseNext(current);
                }
            } else if (vehicle.trip) {
                // 到站了：去下一站（上班 -> 兴趣 -> 回家），到家后人才“进屋”
                return arriveAtStop(vehicle, current.to());
            } else {
                next = chooseNext(current);
            }

            if (next == null) {
                if (current.line().isOneWay()) {
                    return false;
                }

                // 双向断头路：原地掉头，停一下再走
                vehicle.lane = current.reversed();
                vehicle.returnLane = null;
                vehicle.t = 0.0D;
                vehicle.pauseSteps = TURN_PAUSE_STEPS;
                vehicle.speed = 0.0D;

                return true;
            }

            // 转角大就先在这条车道的末端“拐过去”，车的位置走转弯曲线；
            // 等曲线走完再正式挂到新车道上（否则位置会和逻辑打滑、看着像漂移）
            if (startJunctionTurn(vehicle, current, next)) {
                vehicle.t = 0.999D;
                return true;
            }

            vehicle.lane = next;
            vehicle.t = Math.min(overflow / next.length(), 0.999D);

            return true;
        }

        /**
         * 到达一个停靠点：车先“停进”当前 POI（停靠期间不渲染、计入人数），
         * 再规划去下一站的路线；所有站都走完了就回家，居民进屋、车消失。
         */
        private boolean arriveAtStop(Vehicle vehicle, int node) {
            if (vehicle.intercity) {
                return arriveIntercity(vehicle, node);
            }

            vehicle.parkedPoi = vehicle.targetPoi;

            while (!vehicle.remainingStops.isEmpty()) {
                UUID nextStop = vehicle.remainingStops.peekFirst();
                Poi nextPoi = poisById.get(nextStop);

                if (nextPoi == null) {
                    vehicle.remainingStops.removeFirst();
                    continue;
                }

                int nextNode = network.nearestNode(nextPoi.position());

                // 下一站就是当前节点（比如住址和工作地点在同一个路口）
                if (nextNode == node) {
                    vehicle.remainingStops.removeFirst();
                    vehicle.targetPoi = nextStop;
                    continue;
                }

                List<TrafficNetwork.Lane> route = network.route(node, nextNode);

                if (route.isEmpty()) {
                    break;
                }

                vehicle.remainingStops.removeFirst();
                vehicle.lane = route.get(0);
                vehicle.t = 0.0D;
                vehicle.route = new ArrayDeque<>(route.subList(1, route.size()));
                vehicle.targetPoi = nextStop;

                // 在当前 POI 停多久：办公 / 工厂停 10 秒，其它兴趣点停 5 秒
                vehicle.pauseSteps = dwellStepsFor(vehicle.parkedPoi);
                vehicle.speed = 0.0D;

                return true;
            }

            releaseResident(vehicle);

            return false;
        }

        /** 停在某个 POI 要待多久 */
        private int dwellStepsFor(UUID poiId) {
            Poi poi = poiId == null ? null : poisById.get(poiId);

            if (poi == null) {
                return INTEREST_DWELL_STEPS;
            }

            return poi.type() == Poi.Type.OFFICE || poi.type() == Poi.Type.FACTORY
                    ? WORK_DWELL_STEPS
                    : INTEREST_DWELL_STEPS;
        }

        /**
         * 在路口挑下一条边：走向最接近、且不原地掉头。
         *
         * 只剩反向边时（双向道路的断头或者只有一个出口的死胡同）才允许掉头。
         */
        private TrafficNetwork.Lane chooseNext(TrafficNetwork.Lane current) {
            List<TrafficNetwork.Lane> candidates = network.outgoing(current.to());

            if (candidates.isEmpty()) {
                return null;
            }

            Vec3 heading = current.directionAt(0.99D);
            TrafficNetwork.Lane best = null;
            double bestScore = Double.NEGATIVE_INFINITY;

            for (TrafficNetwork.Lane candidate : candidates) {
                if (candidate.line().id().equals(current.line().id())) {
                    continue;
                }

                double score = heading.dot(candidate.directionAt(0.01D));

                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }

            if (best != null) {
                return best;
            }

            for (TrafficNetwork.Lane candidate : candidates) {
                if (candidate.line().id().equals(current.line().id())
                        && candidate.forward() != current.forward()) {
                    return candidate;
                }
            }

            return null;
        }

        /**
         * 被同车道前车挡住时，尝试换到相邻车道超车。
         *
         * 条件：这条路允许变道、多于 1 条车道、不在冷却里、前车够近、自己确实被压慢了、
         * 目标车道前后留得出安全距离、离路口不是特别近。
         */
        private void maybeOvertake(Vehicle vehicle) {
            if (vehicle.laneChangeCooldown > 0) {
                vehicle.laneChangeCooldown--;
                return;
            }

            TrafficNetwork.Lane current = vehicle.lane;
            LineSegment line = current.line();

            if (!line.laneChange() || line.lanesPerDirection() < 2) {
                return;
            }

            double remaining = (1.0D - vehicle.t) * current.length();

            // 变道需要 10 格才能滑完，离路口太近就别开始，否则起弯时会被强制掐断而跳一下
            // 停止线本身可能离路尽头很远（可调到 12 格），所以“离路口太近”要按
            // 停止线距离一起算，不然会在停止线内侧突然变道、带着横向偏移冲进路口。
            double junctionMargin = Math.max(
                    OVERTAKE_JUNCTION_MARGIN,
                    line.stopDistance() + LANE_SHIFT_DISTANCE + 2.0D
            );

            if (remaining < Math.max(NO_OVERTAKE_DISTANCE + LANE_SHIFT_DISTANCE, junctionMargin)) {
                return;
            }

            // 路口 / 停止线就在前面：这一段不许起新的换道，也不许并回原车道，
            // 否则车会带着横向位移冲进路口，看上去就是在路口里变道。
            if (remaining < OVERTAKE_JUNCTION_MARGIN) {
                if (vehicle.returnLane != null && vehicle.returnLane != current) {
                    // 已经超完车的，尽快收掉横移偏移，别让它在路口里还挂着
                    vehicle.laneShiftProgress = 1.0D;
                    vehicle.laneShift = Vec3.ZERO;
                }

                return;
            }

            // 换到别的路上去了，原来那条“超车道”就不作数
            if (vehicle.returnLane != null
                    && !vehicle.returnLane.line().id().equals(line.id())) {
                vehicle.returnLane = null;
            }

            // 原车道空出来了就并回去；空不出来就继续在超车道上往前开
            if (vehicle.returnLane != null && vehicle.returnLane != current
                    && isLaneClear(vehicle, vehicle.returnLane, OVERTAKE_RETURN_GAP, OVERTAKE_RETURN_BEHIND)) {
                switchLane(vehicle, current, vehicle.returnLane);
                vehicle.returnLane = null;
                return;
            }

            Vehicle leader = leaderAhead(vehicle);

            if (leader == null) {
                return;
            }

            double gap = gapAhead(vehicle);

            // 前车进入触发距离就立刻判断，不等被压慢才动手
            if (gap > OVERTAKE_TRIGGER_GAP) {
                return;
            }

            // 前车只是稍微慢一点就别变道，明显更慢才值得超
            if (leader.speed > vehicle.cruiseSpeed * 0.7D) {
                return;
            }

            for (int step = -1; step <= 1; step += 2) {
                int index = current.laneIndex() + step;

                if (index < 0 || index >= line.lanesPerDirection()) {
                    continue;
                }

                TrafficNetwork.Lane target = lanesByKey.get(
                        laneKey(line, current.forward(), index)
                );

                if (target == null
                        || !isLaneClear(vehicle, target, OVERTAKE_CLEAR_AHEAD, OVERTAKE_CLEAR_BEHIND)) {
                    continue;
                }

                switchLane(vehicle, current, target);
                vehicle.returnLane = current;
                return;
            }
        }

        /** 把车挪到同一段路、同一方向上的另一条车道，横向偏移用一段过渡抹平 */
        private void switchLane(Vehicle vehicle, TrafficNetwork.Lane from, TrafficNetwork.Lane to) {
            // 只允许同一条路、同一行驶方向、相邻车道之间切换；
            // 否则 t 的含义完全不同，位移会被拉成一两百格的“漂移”。
            if (from.forward() != to.forward()
                    || !from.line().id().equals(to.line().id())
                    || Math.abs(from.laneIndex() - to.laneIndex()) != 1) {
                vehicle.returnLane = null;
                return;
            }

            Vec3 before = from.pointAt(vehicle.t);

            vehicle.lane = to;
            vehicle.laneShift = before.subtract(to.pointAt(vehicle.t));

            if (vehicle.laneShift.lengthSqr() > 64.0D) {
                vehicle.laneShift = Vec3.ZERO;
            }
            vehicle.laneShiftProgress = 0.0D;
            vehicle.laneChangeCooldown = LANE_CHANGE_COOLDOWN_STEPS;

            // 变道之后“我在哪条车道”变了，出口车道也得按新车道重新约束一遍，
            // 否则会拿着旧车道的走向去转，看起来就是“换错车道然后违规转向”。
            constrainRouteAhead(vehicle);
        }

        /** 变道横移进度按“走过的距离”推进；停着的时候不横移 */
        private static void advanceLaneShift(Vehicle vehicle, double distance) {
            if (vehicle.laneShiftProgress >= 1.0D) {
                return;
            }

            vehicle.laneShiftProgress = Math.min(
                    1.0D,
                    vehicle.laneShiftProgress + distance / LANE_SHIFT_DISTANCE
            );

            if (vehicle.laneShiftProgress >= 1.0D) {
                vehicle.laneShift = Vec3.ZERO;
            }
        }

        /** 目标车道在这个位置前后有没有车 */
        private boolean isLaneClear(Vehicle vehicle, TrafficNetwork.Lane target, double clearAhead, double clearBehind) {
            double length = target.length();

            for (Vehicle other : vehicles) {
                if (other == vehicle
                        || !other.lane.line().id().equals(target.line().id())
                        || other.lane.forward() != target.forward()
                        || other.lane.laneIndex() != target.laneIndex()) {
                    continue;
                }

                double ahead = (other.t - vehicle.t) * length;

                if (ahead > 0.0D && ahead < clearAhead) {
                    return false;
                }

                if (ahead < 0.0D && -ahead < clearBehind) {
                    return false;
                }
            }

            return true;
        }

        /** 同一条路、同一条车道、同一方向上最近的前车距离；没有前车时返回正无穷 */
        private double gapAhead(Vehicle vehicle) {
            Vehicle leader = leaderAhead(vehicle);

            if (leader == null) {
                return Double.MAX_VALUE;
            }

            return (leader.t - vehicle.t) * vehicle.lane.length();
        }

        /** 同车道最近的前车；没有就返回 null */
        private Vehicle leaderAhead(Vehicle vehicle) {
            double length = vehicle.lane.length();
            double best = Double.MAX_VALUE;
            Vehicle leader = null;

            for (Vehicle other : vehicles) {
                if (other == vehicle
                        || other.parkedPoi != null
                        || other.pauseSteps > 0
                        || !sameLane(other, vehicle)) {
                    continue;
                }

                double ahead = (other.t - vehicle.t) * length;

                if (ahead > 0.0D && ahead < best) {
                    best = ahead;
                    leader = other;
                }
            }

            return leader;
        }

        private static boolean sameLane(Vehicle first, Vehicle second) {
            return first.lane.line().id().equals(second.lane.line().id())
                    && first.lane.forward() == second.lane.forward()
                    && first.lane.laneIndex() == second.lane.laneIndex();
        }

        /**
         * 前面路口是不是被别的车占着。
         *
         * 只有 ID 较大的一方让行：两辆车同时到路口时不会互相等死。
         */
        /** 以当前速度到路口的预计时间（秒）；越慢估得越保守 */
        private double etaToNode(Vehicle vehicle, Vec3 node) {
            double distance = 0.0D;

            if (vehicle.turnNext != null) {
                distance = Math.max(0.0D, vehicle.turnLength * (1.0D - vehicle.turnElapsed));
            } else {
                distance = Math.max(0.0D, (1.0D - vehicle.t) * vehicle.lane.length());
            }

            return distance / Math.max(vehicle.speed, 0.8D);
        }

        /** 这辆车在路口里的动作类型：直行 / 左转 / 右转（决定让行优先级） */
        private int maneuverPriority(Vehicle vehicle) {
            TrafficNetwork.Lane next = vehicle.turnNext;

            if (next == null && !vehicle.route.isEmpty()) {
                TrafficNetwork.Lane peeked = vehicle.route.peekFirst();

                if (peeked.from() == vehicle.lane.to()) {
                    next = peeked;
                }
            }

            if (next == null) {
                return PRIORITY_STRAIGHT;
            }

            Vec3 in = vehicle.lane.directionAt(1.0D);
            Vec3 out = next.directionAt(0.0D);
            double dot = Math.max(-1.0D, Math.min(1.0D, in.dot(out)));

            if (dot >= STRAIGHT_ANGLE_COS) {
                return PRIORITY_STRAIGHT;
            }

            // 叉乘 y 分量 > 0 表示往左打方向（XZ 平面、Y 朝上）
            double side = in.z * out.x - in.x * out.z;

            return side > 0.0D ? PRIORITY_LEFT : PRIORITY_RIGHT;
        }

        /** 这辆车是不是正占着路口：已经进路口、还在走转弯曲线 */
        private static boolean occupiesJunction(Vehicle vehicle) {
            return vehicle.turnNext != null
                    && vehicle.turnElapsed > 0.0D
                    && vehicle.turnElapsed < 1.0D;
        }

        /**
         * 按“谁先到路口”给目标速度封顶：如果有一辆优先车会在很短时间内进路口，
         * 自己就提前放慢，让两辆车在时间上错开，而不是最后一步踩死刹车。
         */
        private double yieldPace(Vehicle vehicle) {
            Vec3 node = network.node(vehicle.lane.to());
            double myDistance = (1.0D - vehicle.t) * vehicle.lane.length();

            if (vehicle.turnNext != null) {
                myDistance = Math.max(0.0D, vehicle.turnLength * (1.0D - vehicle.turnElapsed));
            }

            // 还没接近路口就不管
            if (myDistance > YIELD_LOOKAHEAD_SECONDS * Math.max(vehicle.speed, 1.0D) + 12.0D) {
                return Double.MAX_VALUE;
            }

            double myEta = myDistance / Math.max(vehicle.speed, 0.8D);
            double otherEta = Double.MAX_VALUE;

            for (Vehicle other : vehicles) {
                if (other == vehicle
                        || other.parkedPoi != null
                        || other.pauseSteps > 0
                        || other.lane.line().id().equals(vehicle.lane.line().id())) {
                    continue;
                }

                if (other.id.compareTo(vehicle.id) > 0) {
                    continue;
                }

                if (!network.node(other.lane.to()).equals(node)) {
                    continue;
                }

                // 已经在路口里过弯的车：它不在这条车道的时间轴上，得按“车体占着路口”处理
                if (occupiesJunction(other)
                        && other.lane.pointAt(other.t).distanceTo(node) < JUNCTION_BODY_RADIUS) {
                    otherEta = -1.0D;
                    continue;
                }

                // 通行顺序：直行 > 左转 > 右转。对方优先级比我低就是对方让，我不减速
                int mine = maneuverPriority(vehicle);
                int theirs = maneuverPriority(other);

                if (mine > theirs) {
                    continue;
                }

                // 我优先级低：把对方的到达时间往前算一点，让自己更早开始让
                double eta = etaToNode(other, node);

                if (mine < theirs) {
                    eta -= 0.5D;
                }

                otherEta = Math.min(otherEta, eta);
            }

            if (otherEta > YIELD_LOOKAHEAD_SECONDS) {
                return Double.MAX_VALUE;
            }

            // 对方比我先到（或者差不多同时到）就让：压到“对方过完我再到”的速度
            if (otherEta > myEta + YIELD_MARGIN_SECONDS) {
                return Double.MAX_VALUE;
            }

            return Math.max(0.6D, myDistance / Math.max(0.6D, otherEta + YIELD_MARGIN_SECONDS));
        }

        private boolean nodeBlocked(Vehicle vehicle) {
            // 用真实的节点位置，不是车道偏移后的停车点
            Vec3 node = network.node(vehicle.lane.to());

            for (Vehicle other : vehicles) {
                if (other == vehicle
                        // 停进 POI 的车虽然不发给客户端，但还留在列表里；它们不动，
                        // 不跳过的话路过节点时会把别人永久堵死（看起来就是“自己卡住了”）
                        || other.parkedPoi != null
                        || other.pauseSteps > 0
                        || other.lane.line().id().equals(vehicle.lane.line().id())) {
                    continue;
                }

                if (other.id.compareTo(vehicle.id) > 0) {
                    continue;
                }

                // 只有“同样准备驶入这个路口”的车才算冲突。
                // 横向道路只是从节点旁边开过去（目的地不是同一个节点）时不该让行，
                // 否则每个共享节点都会变成一次莫名其妙的急停，看起来就是“车自己卡了一下”。
                if (!network.node(other.lane.to()).equals(node)) {
                    continue;
                }

                if (other.lane.pointAt(other.t).distanceTo(node) < BLOCK_RADIUS) {
                    return true;
                }

                // 对方已经进路口在过弯，车体就在路口里：别只看它“还在不在节点上”，
                // 否则会在路口中央直接撞上去
                if (occupiesJunction(other)
                        && other.lane.pointAt(other.t).distanceTo(node) < JUNCTION_BODY_RADIUS) {
                    return true;
                }
            }

            return false;
        }

        /**
         * 把这一帧的车辆 / POI 人数整理出来。
         *
         * 停进 POI 的车不发给客户端（看不见），但会折算成这个 POI 里的人数。
         */
        private void export(List<TrafficVehicle> vehiclesOut, List<PoiOccupancy> occupanciesOut) {
            Map<UUID, Integer> counts = new HashMap<>();

            for (Vehicle vehicle : vehicles) {
                if (vehicle.parkedPoi != null) {
                    counts.merge(vehicle.parkedPoi, 1, Integer::sum);
                    continue;
                }

                Vec3 position = vehicle.lane.pointAt(vehicle.t);


                // 变道过渡：还在并线的过程中就把位置往旧车道那边拉一点
                if (vehicle.laneShiftProgress < 1.0D) {
                    double k = vehicle.laneShiftProgress;
                    double eased = k * k * (3.0D - 2.0D * k);
                    position = position.add(
                            vehicle.laneShift.scale(1.0D - eased)
                    );
                }

                Vec3 direction = vehicle.lane.directionAt(vehicle.t);
                double heading = vehicle.headingReady
                        ? vehicle.heading
                        : Math.atan2(direction.x, direction.z);

                // 刚换到新车道时按转弯轨迹走，别从旧车道末端瞬移过去
                double progress = turnProgress(vehicle);

                if (progress >= 0.0D && progress < 1.0D) {
                    Vec3 curve = cubicPoint(
                            vehicle.turnFrom,
                            vehicle.turnControl1,
                            vehicle.turnControl2,
                            vehicle.turnTo,
                            progress
                    );
                    Vec3 tangent = cubicTangent(
                            vehicle.turnFrom,
                            vehicle.turnControl1,
                            vehicle.turnControl2,
                            vehicle.turnTo,
                            progress
                    );

                    if (tangent.lengthSqr() > 1.0E-7D) {
                        position = curve;
                    }
                }

                vehiclesOut.add(new TrafficVehicle(
                        vehicle.id,
                        id,
                        position,
                        vehicle.speed,
                        heading,
                        vehicle.debugReason,
                        vehicle.debugLinks,
                        buildPath(vehicle)
                ));
            }

            for (Map.Entry<UUID, Integer> entry : counts.entrySet()) {
                occupanciesOut.add(new PoiOccupancy(id, entry.getKey(), entry.getValue()));
            }
        }
    }

    /** 预测路径每 1.6 格取一点，最多 7 点（约 10 格，够看出下一步走哪条道） */
    private static final double PATH_SPACING = 1.6D;
    private static final int MAX_PATH_POINTS = 7;

    /** 这辆车接下来会经过的路：当前车道剩余 + 路线里的后续车道 */
    private static List<Vec3> buildPath(Vehicle vehicle) {
        List<Vec3> points = new ArrayList<>();

        sampleLanePath(points, vehicle.lane, vehicle.t);

        for (TrafficNetwork.Lane lane : vehicle.route) {
            if (points.size() >= MAX_PATH_POINTS) {
                break;
            }

            sampleLanePath(points, lane, 0.0D);
        }

        return points;
    }

    private static void sampleLanePath(List<Vec3> points, TrafficNetwork.Lane lane, double fromT) {
        double length = Math.max(lane.length(), 1.0E-3D);
        double step = Math.max(PATH_SPACING / length, 0.06D);

        for (double t = fromT + step; t <= 1.0D + 1.0E-6D && points.size() < MAX_PATH_POINTS; t += step) {
            points.add(lane.pointAt(Math.min(1.0D, t)));
        }
    }
    /** 模拟里的一辆车：位置用 “第几条边 + 进度 t” 表示，换边时接着走 */
    private static final class Vehicle {

        private final UUID id;
        private final double cruiseSpeed;

        private TrafficNetwork.Lane lane;
        private double t;
        private double speed;
        private int pauseSteps;

        /** 连续停着不动的步数（用来兜底解卡） */
        private int stuckSteps;
        /** 兜底解卡窗口：大于 0 时忽略“下一条车道入口被占”，先挤过去 */
        private int ignoreBlockSteps;
        /** 调试用：这一帧为什么停着 */
        private int debugReason;
        /** 调试用：过路口时找到的走向表条数（-2 还没过路口，-1 没找到路口，0 没有走向表） */
        private int debugLinks = -2;
        /** 这条进口车道画出来的走向里，有没有一条能到这个出口来向 */
        private boolean debugExitAllowed = true;
        /** 正在做“提前约束”时不要再递归进去 */
        private boolean inConstrain;

        /** 平滑后的车头朝向（弧度，绕 Y 轴，0 = +Z）；发快照时用它 */
        private double heading;
        private boolean headingReady;

        /** 平滑方向时参考的车道方向；换到反方向车道时直接对齐，不做插值 */
        private boolean headingForward;

        /** 去下一个 POI 的剩余路线 */
        private ArrayDeque<TrafficNetwork.Lane> route = new ArrayDeque<>();

        /** 这辆车是不是居民出门的行程车 */
        private boolean trip;

        /** Inter-city car: not owned by a resident, ping-pongs between two far POIs. */
        private boolean intercity;
        private UUID intercityFrom;
        private UUID intercityTo;

        /** 行程车对应哪个居民（到家后要把“出门”标记清掉） */
        private String residentKey;

        /** 这趟行程还要去的 POI（兴趣点、最后的家） */
        private ArrayDeque<UUID> remainingStops = new ArrayDeque<>();

        /** 当前这段路要去的 POI */
        private UUID targetPoi;

        /** 停进了哪个 POI（非 null 表示“停着”，不渲染、计入人数） */
        private UUID parkedPoi;

        /** 换道冷却：> 0 时不考虑超车 */
        private int laneChangeCooldown;

        /**
         * 变道的横向过渡：从旧车道位置指向新车道位置的偏移。
         *
         * <p>换道那一刻记下来，之后按“走过的距离”收缩到 0，
         * 于是车是斜着并进去的；停着不动时不会横移。</p>
         */
        private Vec3 laneShift = Vec3.ZERO;
        private double laneShiftProgress = 1.0D;

        /** 超车时记下的原车道；并回去要等它有足够空当，否则一直往前开 */
        private TrafficNetwork.Lane returnLane;

        /**
         * 路口转弯的过渡：换到新车道时车沿一段三次贝塞尔开过去，不是瞬移。
         *
         * <p>起点是旧车道末端，终点是新车道起点，两端切线分别沿“来时方向”
         * 和“去时方向”，所以车是顺着弯过去的。</p>
         */
        private Vec3 turnFrom;
        private Vec3 turnControl1;
        private Vec3 turnControl2;
        private Vec3 turnTo;
        private double turnElapsed;
        private double turnDuration;

        /** 正在拐过去的那条车道；非 null 时车的位置在转弯曲线上，不在 lane 上 */
        private TrafficNetwork.Lane turnNext;

        /** 转弯曲线的近似长度（格），用来把“走过的距离”换算成进度 */
        private double turnLength;
        private double turnExitT;
        private boolean turnSharp;

        private Vehicle(UUID id, TrafficNetwork.Lane lane, double t, double cruiseSpeed) {
            this.id = id;
            this.lane = lane;
            this.t = t;
            this.cruiseSpeed = cruiseSpeed;
            this.speed = 0.0D;
        }
    }
}
