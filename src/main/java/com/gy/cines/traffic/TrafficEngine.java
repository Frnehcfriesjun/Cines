package com.gy.cines.traffic;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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

    /** 每个维度的车辆上限 */
    static final int MAX_VEHICLES = 96;

    /** 每个模拟步最多新生成几辆，避免读档瞬间一次性刷满 */
    static final int MAX_SPAWNS_PER_STEP = 2;

    /** 跟车距离：前车在这个距离内就开始减速 */
    static final double FOLLOW_DISTANCE = 6.0D;

    /** 最小车距：再近就完全停住 */
    static final double MIN_GAP = 1.5D;

    /** 加速度 / 减速度（格 / 秒²） */
    static final double MAX_ACCEL = 4.0D;
    static final double MAX_DECEL = 10.0D;

    /** 路口占用判定半径（格） */
    static final double BLOCK_RADIUS = 2.5D;

    /** 生成车辆时，离已有车辆至少这么远 */
    static final double SPAWN_CLEARANCE = 4.0D;

    /** 掉头 / 让行后的停顿步数 */
    static final int TURN_PAUSE_STEPS = 8;

    /** 离停车线多远开始按信号灯减速；太远就不管，免得整条路都提前刹车 */
    static final double SIGNAL_LOOKAHEAD = 8.0D;

    /** 黄灯时离停车线还有这么远就停下；已经贴近的直接过去 */
    static final double YELLOW_CLEAR_DISTANCE = 3.0D;

    /** 转向前后的限速（格 / 秒）：缓弯和急弯分开，车不会全速拐直角 */
    static final double TURN_SPEED_GENTLE = 8.0D;
    static final double TURN_SPEED_SHARP = 5.0D;

    /** 离终点这么近才开始看下一个路口该怎么转（占整段的比例） */
    static final double TURN_LOOKAHEAD_T = 0.6D;

    private final Random random;

    /** 交通总开关与密度，由服务端每 tick 从配置同步进来 */
    private volatile boolean enabled = true;
    private volatile int densityPercent = 100;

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

        for (Dimension dimension : dimensions.values()) {
            vehicles.addAll(dimension.export());
        }

        return new TrafficFrame(steps, elapsedSeconds, vehicles);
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
        this.densityPercent = Math.max(0, Math.min(400, value));
    }

    boolean isEnabled() {
        return enabled;
    }

    int densityPercent() {
        return densityPercent;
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
            Dimension dimension = new Dimension(snapshot.dimension(), network, snapshot.pois());
            Dimension old = previous.get(snapshot.dimension());

            if (old != null) {
                dimension.carryOver(old);
            }

            dimensions.put(snapshot.dimension(), dimension);
        }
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

        private Dimension(ResourceLocation id, TrafficNetwork network, List<Poi> pois) {
            this.id = id;
            this.network = network;
            this.totalLength = network.totalLength();

            List<Poi> homeList = new ArrayList<>();
            List<Poi> destinationList = new ArrayList<>();

            for (Poi poi : pois) {
                if (poi.type() == Poi.Type.HOUSE) {
                    homeList.add(poi);
                } else {
                    destinationList.add(poi);
                }
            }

            this.homes = List.copyOf(homeList);
            this.destinations = List.copyOf(destinationList);

            for (TrafficNetwork.Lane lane : network.lanes()) {
                lanesByKey.put(laneKey(lane.line(), lane.forward()), lane);
            }
        }

        /** 当前配置下这个维度应该有多少辆车 */
        private int targetVehicles() {
            if (!enabled || densityPercent <= 0 || totalLength <= 0.0D) {
                return 0;
            }

            double spacing = SPAWN_SPACING * 100.0D / densityPercent;

            return (int) Math.min(
                    MAX_VEHICLES,
                    Math.max(4.0D, totalLength / spacing)
            );
        }

        private String laneKey(LineSegment line, boolean forward) {
            return line.id() + (forward ? "+" : "-");
        }

        private void carryOver(Dimension old) {
            for (Vehicle vehicle : old.vehicles) {
                TrafficNetwork.Lane lane = lanesByKey.get(
                        laneKey(vehicle.lane.line(), vehicle.lane.forward())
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
                            laneKey(oldLane.line(), oldLane.forward())
                    );

                    if (mapped == null) {
                        routeOk = false;
                        break;
                    }

                    remapped.add(mapped);
                }

                vehicle.route = routeOk ? remapped : new ArrayDeque<>();

                if (!routeOk) {
                    vehicle.trip = false;
                }

                vehicles.add(vehicle);
            }
        }

        private void tick(double seconds, double clock) {
            int target = targetVehicles();

            // 密度调低或者关掉交通时，多出来的车逐步清掉，不会一下子全消失
            while (vehicles.size() > target) {
                vehicles.remove(vehicles.size() - 1);
            }

            for (int i = 0; i < MAX_SPAWNS_PER_STEP; i++) {
                spawn(target);
            }

            for (int i = vehicles.size() - 1; i >= 0; i--) {
                Vehicle vehicle = vehicles.get(i);

                if (!advance(vehicle, seconds, clock)) {
                    vehicles.remove(i);
                }
            }
        }

        /** 生成一辆车：有住宅 POI 就从住宅出发去别的 POI，否则在任意路段随机生成 */
        private void spawn(int target) {
            if (vehicles.size() >= target) {
                return;
            }

            if (!homes.isEmpty()) {
                spawnTrip();
            } else {
                spawnWanderer();
            }
        }

        /**
         * 从住宅 POI 生成一辆“出门”的车：随机挑一个非住宅 POI 作为目的地，
         * 用最短路算出要走的车道。算不出路或者离别的车太近时，这一步先不生成。
         */
        private void spawnTrip() {
            if (destinations.isEmpty()) {
                spawnWanderer();
                return;
            }

            Poi home = homes.get(random.nextInt(homes.size()));
            Poi destination = destinations.get(random.nextInt(destinations.size()));

            int from = network.nearestNode(home.position());
            int to = network.nearestNode(destination.position());

            if (from < 0 || to < 0) {
                return;
            }

            List<TrafficNetwork.Lane> route = network.route(from, to);

            if (route.isEmpty()) {
                // 家和目的地之间走不通（例如 POI 在断开的路上）：随机游走，不要整条路空着
                spawnWanderer();
                return;
            }

            TrafficNetwork.Lane lane = route.get(0);

            if (tooClose(lane.pointAt(0.05D))) {
                return;
            }

            Vehicle vehicle = new Vehicle(
                    UUID.randomUUID(),
                    lane,
                    0.05D,
                    (7.0D + random.nextDouble() * 5.0D)
            );

            vehicle.route = new ArrayDeque<>(route.subList(1, route.size()));
            vehicle.trip = true;
            vehicles.add(vehicle);
        }

        /** 没有住宅 POI 时，仍然在任意路段上随机生成（保持以前的行为） */
        private void spawnWanderer() {
            List<TrafficNetwork.Lane> lanes = network.lanes();

            if (lanes.isEmpty()) {
                return;
            }

            TrafficNetwork.Lane lane = lanes.get(random.nextInt(lanes.size()));
            double t = 0.05D + random.nextDouble() * 0.9D;

            if (tooClose(lane.pointAt(t))) {
                return;
            }

            vehicles.add(new Vehicle(
                    UUID.randomUUID(),
                    lane,
                    t,
                    (7.0D + random.nextDouble() * 5.0D)
            ));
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
                return true;
            }

            double length = vehicle.lane.length();
            double desired = vehicle.cruiseSpeed;

            double gap = gapAhead(vehicle);

            if (gap < FOLLOW_DISTANCE) {
                desired = Math.min(desired, Math.max(0.0D, (gap - MIN_GAP) * 2.5D));
            }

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

            vehicle.t += vehicle.speed * seconds / length;

            // 别蹭过停车线：这一步多走出来的距离直接退回线前
            if (signalStopT >= 0.0D && vehicle.t > signalStopT) {
                vehicle.t = signalStopT;
                vehicle.speed = 0.0D;
            }

            while (vehicle.t >= 1.0D) {
                if (!crossNode(vehicle)) {
                    return false;
                }
            }

            return true;
        }

        /**
         * 这个路口现在对当前来向是不是红灯。
         *
         * @return 需要停车时返回停车线所在的 t；不用停（绿灯 / 黄灯 / 不是路口 / 已经过线）返回 -1
         */
        private double signalStopT(Vehicle vehicle, double clock) {
            if (!network.isIntersection(vehicle.lane.to())) {
                return -1.0D;
            }

            double length = vehicle.lane.length();
            double stopT = 1.0D - TrafficSignals.STOP_DISTANCE / length;

            if (stopT <= 0.0D || vehicle.t >= stopT) {
                return -1.0D;
            }

            if ((stopT - vehicle.t) * length > SIGNAL_LOOKAHEAD) {
                return -1.0D;
            }

            int state = TrafficSignals.state(
                    network.node(vehicle.lane.to()),
                    vehicle.lane.directionAt(0.99D),
                    clock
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
         * 根据下一个路口的转向角度限制车速；直行、掉头以外的情况都按缓 / 急弯处理。
         *
         * 只在快走到终点时才看，避免整段路都提前减速。
         */
        private double turnSpeedLimit(Vehicle vehicle) {
            if (vehicle.t < TURN_LOOKAHEAD_T) {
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
                // 到目的地 POI 了，像“进楼”一样消失
                return false;
            } else {
                next = chooseNext(current);
            }

            if (next == null) {
                if (current.line().isOneWay()) {
                    return false;
                }

                // 双向断头路：原地掉头，停一下再走
                vehicle.lane = current.reversed();
                vehicle.t = 0.0D;
                vehicle.pauseSteps = TURN_PAUSE_STEPS;
                vehicle.speed = 0.0D;

                return true;
            }

            vehicle.lane = next;
            vehicle.t = Math.min(overflow / next.length(), 0.999D);

            return true;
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

        /** 同一条路、同一方向上最近的前车距离；没有前车时返回正无穷 */
        private double gapAhead(Vehicle vehicle) {
            double length = vehicle.lane.length();
            double best = Double.MAX_VALUE;

            for (Vehicle other : vehicles) {
                if (other == vehicle
                        || !other.lane.line().id().equals(vehicle.lane.line().id())
                        || other.lane.forward() != vehicle.lane.forward()) {
                    continue;
                }

                double ahead = (other.t - vehicle.t) * length;

                if (ahead > 0.05D && ahead < best) {
                    best = ahead;
                }
            }

            return best;
        }

        /**
         * 前面路口是不是被别的车占着。
         *
         * 只有 ID 较大的一方让行：两辆车同时到路口时不会互相等死。
         */
        private boolean nodeBlocked(Vehicle vehicle) {
            // 用真实的节点位置，不是车道偏移后的停车点
            Vec3 node = network.node(vehicle.lane.to());

            for (Vehicle other : vehicles) {
                if (other == vehicle
                        || other.lane.line().id().equals(vehicle.lane.line().id())) {
                    continue;
                }

                if (other.id.compareTo(vehicle.id) > 0) {
                    continue;
                }

                if (other.lane.pointAt(other.t).distanceTo(node) < BLOCK_RADIUS) {
                    return true;
                }
            }

            return false;
        }

        private List<TrafficVehicle> export() {
            List<TrafficVehicle> result = new ArrayList<>(vehicles.size());

            for (Vehicle vehicle : vehicles) {
                Vec3 position = vehicle.lane.pointAt(vehicle.t);
                Vec3 direction = vehicle.lane.directionAt(vehicle.t);

                result.add(new TrafficVehicle(
                        vehicle.id,
                        id,
                        position,
                        vehicle.speed,
                        Math.atan2(direction.x, direction.z)
                ));
            }

            return result;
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

        /** 去 POI 的剩余路线；空 = 没有固定目的地（随机游走） */
        private ArrayDeque<TrafficNetwork.Lane> route = new ArrayDeque<>();

        /** 这辆车是不是从住宅出发、要去某个 POI 的“行程车” */
        private boolean trip;

        private Vehicle(UUID id, TrafficNetwork.Lane lane, double t, double cruiseSpeed) {
            this.id = id;
            this.lane = lane;
            this.t = t;
            this.cruiseSpeed = cruiseSpeed;
            this.speed = 0.0D;
        }
    }
}
