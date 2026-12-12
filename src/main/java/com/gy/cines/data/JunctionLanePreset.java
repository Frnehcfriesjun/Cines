package com.gy.cines.data;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.world.phys.Vec3;

/**
 * 新建路口时自动生成的车道走向预设。
 *
 * <p>规则（车道号 0 = 最靠路中心的那条）：</p>
 * <ul>
 *   <li>1 条车道：左、直、右都走；</li>
 *   <li>2 条车道：内侧车道左 + 直，外侧车道直 + 右；</li>
 *   <li>3 条车道：内左、中直、外右，一条一个方向；</li>
 *   <li>3 条以上：最内左转、最外右转，中间每条车道都直行。</li>
 * </ul>
 *
 * <p>出口车道：左转连出口最内侧（车道 0），右转连出口最外侧，直行保持同一个车道号，
 * 因此直行不会跨到同向的另一条车道上。</p>
 */
public final class JunctionLanePreset {

    /** 端点算“在路口上”的距离平方容差：0.5 格 */
    private static final double NODE_EPSILON_SQR = 0.25D;

    /** 方向匹配的最小余弦；低于这个值说明没有对应出口，跳过 */
    private static final double MIN_DIRECTION_MATCH = 0.35D;

    /** 判断节点是否落在路中段时的采样数 */
    private static final int CLOSEST_SAMPLES = 24;

    private static final int TURN_LEFT = 0;
    private static final int TURN_STRAIGHT = 1;
    private static final int TURN_RIGHT = 2;

    private JunctionLanePreset() {
    }

    /**
     * 给一个路口生成默认的车道走向表。
     *
     * @param junction {@link RoadJunctions#find} 算出来的路口（来向顺序就是下标顺序）
     * @return {@code 进口:车道>出口:车道} 列表，可直接塞进 {@link Junction#withLaneLinks}
     */
    public static List<String> links(RoadJunctions.Junction junction) {
        List<RoadJunctions.Arm> arms = junction.arms();
        int count = arms.size();

        if (count < 2) {
            return List.of();
        }

        boolean[] inlet = new boolean[count];
        boolean[] outlet = new boolean[count];

        for (int i = 0; i < count; i++) {
            boolean[] roles = roles(junction.position(), arms.get(i));
            inlet[i] = roles[0];
            outlet[i] = roles[1];
        }

        Set<String> links = new LinkedHashSet<>();

        for (int from = 0; from < count; from++) {
            if (!inlet[from]) {
                continue;
            }

            RoadJunctions.Arm incoming = arms.get(from);
            int lanes = Math.max(1, incoming.lanesPerDirection());
            Vec3 travel = horizontal(incoming.outward()).scale(-1.0D);

            if (travel.lengthSqr() < 1.0E-6D) {
                continue;
            }

            travel = travel.normalize();

            for (int lane = 0; lane < lanes; lane++) {
                for (int turn : turnsOf(lane, lanes)) {
                    Vec3 target = switch (turn) {
                        case TURN_LEFT -> leftOf(travel);
                        case TURN_RIGHT -> rightOf(travel);
                        default -> travel;
                    };

                    int bestArm = -1;
                    double bestDot = MIN_DIRECTION_MATCH;

                    for (int to = 0; to < count; to++) {
                        if (to == from || !outlet[to]) {
                            continue;
                        }

                        Vec3 direction = horizontal(arms.get(to).outward());

                        if (direction.lengthSqr() < 1.0E-6D) {
                            continue;
                        }

                        double dot = direction.normalize().dot(target);

                        if (dot > bestDot) {
                            bestDot = dot;
                            bestArm = to;
                        }
                    }

                    if (bestArm < 0) {
                        continue;
                    }

                    int toLanes = Math.max(1, arms.get(bestArm).lanesPerDirection());
                    int toLane = switch (turn) {
                        case TURN_LEFT -> 0;
                        case TURN_RIGHT -> toLanes - 1;
                        default -> Math.min(lane, toLanes - 1);
                    };

                    links.add(Junction.formatLink(from, lane, bestArm, toLane));
                }
            }
        }

        // 兜底：任何一条进口车道都不能“一条合法走向都没有”。
        // 缺了的话引擎会判定这条车道无处可去，于是干脆忽略走向表直接按路线开——
        // 表现出来就是“一部分车并线、一部分车无视”。
        for (int from = 0; from < count; from++) {
            if (!inlet[from]) {
                continue;
            }

            RoadJunctions.Arm incoming = arms.get(from);
            int lanes = Math.max(1, incoming.lanesPerDirection());
            Vec3 travel = horizontal(incoming.outward()).scale(-1.0D);

            for (int lane = 0; lane < lanes; lane++) {
                String prefix = from + ":" + lane + ">";
                boolean has = false;

                for (String link : links) {
                    if (link.startsWith(prefix)) {
                        has = true;
                        break;
                    }
                }

                if (has) {
                    continue;
                }

                int fallbackArm = -1;
                double fallbackDot = Double.NEGATIVE_INFINITY;

                for (int to = 0; to < count; to++) {
                    if (to == from || !outlet[to]) {
                        continue;
                    }

                    Vec3 direction = horizontal(arms.get(to).outward());

                    if (direction.lengthSqr() < 1.0E-6D) {
                        continue;
                    }

                    double dot = direction.normalize().dot(travel);

                    if (dot > fallbackDot) {
                        fallbackDot = dot;
                        fallbackArm = to;
                    }
                }

                if (fallbackArm < 0) {
                    continue;
                }

                int toLanes = Math.max(1, arms.get(fallbackArm).lanesPerDirection());
                links.add(Junction.formatLink(from, lane, fallbackArm, Math.min(lane, toLanes - 1)));
            }
        }

        return links.isEmpty() ? List.of() : List.copyOf(links);
    }

    /**
     * 某条车道能走的方向。
     *
     * <p>1 条车道左直右全走；2 条车道内侧左 + 直、外侧直 + 右；3 条车道一条一个方向；
     * 3 条以上最内左、最外右、中间全部直行。</p>
     */
    private static int[] turnsOf(int lane, int lanes) {
        if (lanes <= 1) {
            return new int[]{TURN_LEFT, TURN_STRAIGHT, TURN_RIGHT};
        }

        if (lanes == 2) {
            return lane == 0
                    ? new int[]{TURN_LEFT, TURN_STRAIGHT}
                    : new int[]{TURN_STRAIGHT, TURN_RIGHT};
        }

        if (lanes == 3) {
            return switch (lane) {
                case 0 -> new int[]{TURN_LEFT};
                case 2 -> new int[]{TURN_RIGHT};
                default -> new int[]{TURN_STRAIGHT};
            };
        }

        if (lane == 0) {
            return new int[]{TURN_LEFT};
        }

        if (lane == lanes - 1) {
            return new int[]{TURN_RIGHT};
        }

        return new int[]{TURN_STRAIGHT};
    }

    /**
     * 一条来向是进口、出口还是两者都是。
     *
     * <p>和渲染器判定一致：终点落在节点上 = 进口，起点落在节点上 = 出口，
     * 节点落在路中段时两个方向都有。</p>
     */
    private static boolean[] roles(Vec3 node, RoadJunctions.Arm arm) {
        // 双向路的来向永远是“既能进、也能出”：路口里画的走向要覆盖两个方向，
        // 只按端点判断会把双向路的一侧当成纯进口，另一半方向就永远没有走向。
        for (LineSegment source : arm.sources()) {
            if (!source.isOneWay()) {
                return new boolean[]{true, true};
            }
        }

        boolean inlet = false;
        boolean outlet = false;

        for (LineSegment source : arm.sources()) {
            if (source.end().distanceToSqr(node) <= NODE_EPSILON_SQR) {
                inlet = true;
            }

            if (source.start().distanceToSqr(node) <= NODE_EPSILON_SQR) {
                outlet = true;
            }

            if (!inlet || !outlet) {
                double[] closest = closestFraction(source, node);

                if (closest[1] <= NODE_EPSILON_SQR && closest[0] > 0.05D && closest[0] < 0.95D) {
                    inlet = true;
                    outlet = true;
                }
            }
        }

        if (!inlet && !outlet) {
            inlet = true;
            outlet = true;
        }

        return new boolean[]{inlet, outlet};
    }

    /** 节点在道路上的最近点：{@code {t, 距离平方}}，采样近似 */
    private static double[] closestFraction(LineSegment line, Vec3 node) {
        double bestT = 0.5D;
        double bestDistance = Double.MAX_VALUE;

        for (int i = 0; i <= CLOSEST_SAMPLES; i++) {
            double t = (double) i / CLOSEST_SAMPLES;
            double distance = line.pointAt(t).distanceToSqr(node);

            if (distance < bestDistance) {
                bestDistance = distance;
                bestT = t;
            }
        }

        return new double[]{bestT, bestDistance};
    }

    private static Vec3 horizontal(Vec3 vector) {
        return new Vec3(vector.x, 0.0D, vector.z);
    }

    /** 行驶方向的左手边（绕 Y 轴 +90°） */
    private static Vec3 leftOf(Vec3 travel) {
        return new Vec3(travel.z, 0.0D, -travel.x);
    }

    /** 行驶方向的右手边（绕 Y 轴 −90°） */
    private static Vec3 rightOf(Vec3 travel) {
        return new Vec3(-travel.z, 0.0D, travel.x);
    }
}
