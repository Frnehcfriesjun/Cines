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

    /** 有住宅 POI 时，仍然有一定比例的车只是随机游走（“随便逛逛”） */
    static final double WANDER_CHANCE = 0.2D;

    /** 到目的地后“停靠”的时长：上班约 10 秒，逛街 / 顺路兴趣点约 5 秒（20 步 = 1 秒） */
    static final int WORK_DWELL_STEPS = 200;
    static final int INTEREST_DWELL_STEPS = 100;

    /** 到目的地后继续下一趟时，回住宅的概率 */
    static final double RETURN_HOME_CHANCE = 0.4D;

    private final Random random;

    /** 交通总开关与密度，由服务端每 tick 从配置同步进来 */
    private volatile boolean enabled = true;
    private volatile int densityPercent = 100;

    /** 当前游戏内时间（0 ~ 23999，0 = 早上 6 点），用来区分早晚高峰 / 夜间 */
    private volatile long timeOfDay = 6000L;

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

    /** 服务端每 tick 同步一次游戏内时间；0 = 早上 6 点，12000 = 傍晚 */
    void setTimeOfDay(long dayTime) {
        this.timeOfDay = Math.floorMod(dayTime, 24000L);
    }

    long timeOfDay() {
        return timeOfDay;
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
            Dimension dimension = new Dimension(snapshot.dimension(), network, snapshot.pois());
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

        /** 当前已经出门、还在路上的居民 key */
        private final java.util.Set<String> residentsAway = new java.util.HashSet<>();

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
            this.residents = buildResidents(this.homes, this.destinations);

            for (TrafficNetwork.Lane lane : network.lanes()) {
                lanesByKey.put(laneKey(lane.line(), lane.forward()), lane);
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
                    MAX_VEHICLES,
                    Math.max(2.0D, scaled)
            );

            // 有人住的维度：最多同时出门这么多居民，路上不会有“凭空多出来的人”
            return residents.isEmpty()
                    ? roadTarget
                    : Math.min(roadTarget, residents.size());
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

                // 停靠节点也要按坐标映射到新路网，否则索引会错位
                ArrayDeque<Integer> remappedStops = new ArrayDeque<>();

                for (int oldNode : vehicle.remainingStops) {
                    int newNode = network.nearestNode(old.network.node(oldNode));

                    if (newNode < 0) {
                        routeOk = false;
                        break;
                    }

                    remappedStops.add(newNode);
                }

                vehicle.remainingStops = remappedStops;

                if (!routeOk) {
                    // 目的地的路没了：这个人改成随机游走，不再占着“出门”名额
                    vehicle.trip = false;
                    vehicle.residentKey = null;
                    vehicle.remainingStops.clear();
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

            // 密度调低或者关掉交通时，多出来的车逐步清掉，不会一下子全消失
            while (vehicles.size() > target) {
                releaseResident(vehicles.remove(vehicles.size() - 1));
            }

            for (int i = 0; i < MAX_SPAWNS_PER_STEP; i++) {
                spawn(target);
            }

            for (int i = vehicles.size() - 1; i >= 0; i--) {
                Vehicle vehicle = vehicles.get(i);

                if (!advance(vehicle, seconds, clock)) {
                    releaseResident(vehicle);
                    vehicles.remove(i);
                }
            }
        }

        /** 生成一辆车：有居民时大部分是居民出门，少量是随机游走 */
        private void spawn(int target) {
            if (vehicles.size() >= target) {
                return;
            }

            if (!residents.isEmpty() && random.nextDouble() >= WANDER_CHANCE) {
                spawnResidentTrip();
            } else {
                spawnWanderer();
            }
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
                spawnWanderer();
                return;
            }

            Resident resident = available.get(random.nextInt(available.size()));
            Poi first = pickStop(resident);

            if (first == null) {
                spawnWanderer();
                return;
            }

            int homeNode = network.nearestNode(resident.home().position());
            int firstNode = network.nearestNode(first.position());

            if (homeNode < 0 || firstNode < 0) {
                return;
            }

            List<TrafficNetwork.Lane> route = network.route(homeNode, firstNode);

            if (route.isEmpty()) {
                spawnWanderer();
                return;
            }

            // 到工作地点后，有一定概率顺路去常驻兴趣 POI，最后一定回家
            ArrayDeque<Integer> stops = new ArrayDeque<>();

            if (resident.workplace() != null
                    && first == resident.workplace()
                    && resident.interest() != null
                    && !resident.interest().equals(resident.workplace())
                    && random.nextDouble() < 0.3D) {
                int interestNode = network.nearestNode(resident.interest().position());

                if (interestNode >= 0 && interestNode != firstNode) {
                    stops.add(interestNode);
                }
            }

            stops.add(homeNode);

            TrafficNetwork.Lane lane = route.get(0);

            if (tooClose(lane.pointAt(0.05D))) {
                return;
            }

            UUID vehicleId = UUID.randomUUID();
            Vehicle vehicle = new Vehicle(vehicleId, lane, 0.05D, cruiseSpeed(vehicleId));

            vehicle.route = new ArrayDeque<>(route.subList(1, route.size()));
            vehicle.trip = true;
            vehicle.residentKey = resident.key();
            vehicle.remainingStops = stops;
            vehicle.firstStopAtWork = first == resident.workplace();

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

            UUID id = UUID.randomUUID();

            vehicles.add(new Vehicle(id, lane, t, cruiseSpeed(id)));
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
         * 到达一个停靠点：还有下一站就规划下一段路线并停一下；
         * 所有站都走完了就说明到家了，居民进屋、车消失。
         */
        private boolean arriveAtStop(Vehicle vehicle, int node) {
            while (!vehicle.remainingStops.isEmpty()) {
                int next = vehicle.remainingStops.peekFirst();

                // 下一站就是当前节点（比如住址和工作地点在同一个路口）
                if (next == node) {
                    vehicle.remainingStops.removeFirst();
                    continue;
                }

                List<TrafficNetwork.Lane> route = network.route(node, next);

                if (route.isEmpty()) {
                    break;
                }

                vehicle.remainingStops.removeFirst();
                vehicle.lane = route.get(0);
                vehicle.t = 0.0D;
                vehicle.route = new ArrayDeque<>(route.subList(1, route.size()));

                // 第一站是上班 / 逛街的目标，停久一点；顺路去的兴趣点停短一点
                vehicle.pauseSteps = vehicle.firstStop
                        ? (vehicle.firstStopAtWork ? WORK_DWELL_STEPS : INTEREST_DWELL_STEPS)
                        : INTEREST_DWELL_STEPS;
                vehicle.firstStop = false;
                vehicle.speed = 0.0D;

                return true;
            }

            releaseResident(vehicle);

            return false;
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

        /** 行程车对应哪个居民（到家后要把“出门”标记清掉） */
        private String residentKey;

        /** 这趟行程还要停靠的节点（目的地、兴趣点、最后的家） */
        private ArrayDeque<Integer> remainingStops = new ArrayDeque<>();

        /** 还没到过第一站？第一站是上班 / 逛街的目标，停得久一点 */
        private boolean firstStop = true;

        /** 第一站是不是工作地点 */
        private boolean firstStopAtWork;

        private Vehicle(UUID id, TrafficNetwork.Lane lane, double t, double cruiseSpeed) {
            this.id = id;
            this.lane = lane;
            this.t = t;
            this.cruiseSpeed = cruiseSpeed;
            this.speed = 0.0D;
        }
    }
}
