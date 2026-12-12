package com.gy.cines.data;

import com.gy.cines.traffic.SignalConfig;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 一个路口的数据。
 *
 * <p>路口是主体，红绿灯只是路口的一个可选字段（{@link #signal()} 为 null 表示这个路口没有灯）。
 * 城市设施（停止线、斑马线、路口内箭头）只跟路口绑定，和有没有灯无关。</p>
 *
 * <p>停止线距离不再存在路口上：每条道路的停止线距离可以单独调，
 * 存在 {@link LineSegment#stopDistance()} 里，路口渲染和车辆停车都读那条路的设置。
 * 这样同一条路两端的路口会自动共用同一个距离，改一次就够。</p>
 *
 * <p>车道走向用 {@link #laneLinks()} 描述：空列表表示“所有进口车道都能去所有出口车道”，
 * 一旦配置过就只画 / 只允许列表里的组合。元素格式 {@code 进口来向:进口车道>出口来向:出口车道}，
 * 下标都按路口来向（{@code RoadJunctions.Junction.arms()}）的顺序算，几何一稳定就不会错位。</p>
 *
 * @param position       路口中心（道路节点坐标）
 * @param id             路口唯一 id，客户端 / 存档靠它做稳定标识
 * @param junctionArrows 路口内是否画车道走向箭头
 * @param crosswalk      是否画人行道（斑马线）
 * @param crosswalkWidth 人行道沿行车方向的宽度（格）
 * @param signal         红绿灯配置；null 表示这个路口没有红绿灯
 * @param laneLinks      允许的车道走向；空 = 全部允许
 */
public record Junction(
        Vec3 position,
        UUID id,
        boolean junctionArrows,
        boolean crosswalk,
        double crosswalkWidth,
        SignalConfig signal,
        List<String> laneLinks,
        int armCount
) {

    /** 人行道默认宽度（格） */
    public static final double DEFAULT_CROSSWALK_WIDTH = 2.0D;

    public static final double MIN_CROSSWALK_WIDTH = 0.5D;
    public static final double MAX_CROSSWALK_WIDTH = 6.0D;

    /** 单个路口最多允许配置的车道走向条数（16 个来向 × 16 条车道已经是天文数字） */
    public static final int MAX_LANE_LINKS = 256;

    public Junction {
        if (position == null) {
            throw new IllegalArgumentException("position is null");
        }

        if (id == null) {
            throw new IllegalArgumentException("id is null");
        }

        if (!Double.isFinite(crosswalkWidth)
                || crosswalkWidth < MIN_CROSSWALK_WIDTH
                || crosswalkWidth > MAX_CROSSWALK_WIDTH) {
            throw new IllegalArgumentException("crosswalkWidth out of range");
        }

        laneLinks = normalizeLinks(laneLinks);

        if (armCount < 0) {
            throw new IllegalArgumentException("armCount is negative");
        }
    }

    /** 老构造：不带车道走向（等价于全部允许） */
    public Junction(
            Vec3 position,
            UUID id,
            boolean junctionArrows,
            boolean crosswalk,
            double crosswalkWidth,
            SignalConfig signal
    ) {
        this(position, id, junctionArrows, crosswalk, crosswalkWidth, signal, List.of(), 0);
    }

    /** 新建一个没有红绿灯的默认路口 */
    /** 甯﹁溅閬撹蛋鍚戙€佷笉甯?arm 鏁扮殑鏃ф瀯閫?*/
    public Junction(
            Vec3 position,
            UUID id,
            boolean junctionArrows,
            boolean crosswalk,
            double crosswalkWidth,
            SignalConfig signal,
            List<String> laneLinks
    ) {
        this(position, id, junctionArrows, crosswalk, crosswalkWidth, signal, laneLinks, 0);
    }

    public static Junction create(Vec3 position) {
        return new Junction(
                position,
                UUID.randomUUID(),
                true,
                true,
                DEFAULT_CROSSWALK_WIDTH,
                null,
                List.of(),
                0
        );
    }

    /** 同一个路口换一份红绿灯配置（null = 拆掉红绿灯） */
    public Junction withSignal(SignalConfig value) {
        return new Junction(
                position,
                id,
                junctionArrows,
                crosswalk,
                crosswalkWidth,
                value,
                laneLinks,
                armCount
        );
    }

    public Junction withFurniture(
            boolean newJunctionArrows,
            boolean newCrosswalk,
            double newCrosswalkWidth
    ) {
        return new Junction(
                position,
                id,
                newJunctionArrows,
                newCrosswalk,
                newCrosswalkWidth,
                signal,
                laneLinks,
                armCount
        );
    }

    /** 换一份车道走向表；传空列表 = 恢复“全部允许” */
    public Junction withLaneLinks(List<String> value) {
        return new Junction(
                position,
                id,
                junctionArrows,
                crosswalk,
                crosswalkWidth,
                signal,
                value,
                armCount
        );
    }

    /** 这条“进口车道 → 出口车道”的走向是否允许（没配置过 = 全允许） */
    /** 璁板綍杩欎釜璺彛鏈夊灏戞潯鏉ュ悜锛坅rm 鏁伴噺锛夛紝鐢ㄦ潵鍒ゆ柇鍝簺鏂拌矾鏄庡垰鎺ヤ笂鏉ョ殑 */
    public Junction withArmCount(int value) {
        return new Junction(
                position,
                id,
                junctionArrows,
                crosswalk,
                crosswalkWidth,
                signal,
                laneLinks,
                value
        );
    }

    public boolean isLinkAllowed(int fromArm, int fromLane, int toArm, int toLane) {
        if (laneLinks.isEmpty()) {
            return true;
        }

        return laneLinks.contains(formatLink(fromArm, fromLane, toArm, toLane));

    }

    /** 一条车道走向的字符串形式 */
    public static String formatLink(int fromArm, int fromLane, int toArm, int toLane) {
        return fromArm + ":" + fromLane + ">" + toArm + ":" + toLane;
    }

    /** 去掉空白 / 重复 / 非法项，并保证数量不超过上限 */
    private static List<String> normalizeLinks(List<String> value) {
        if (value == null || value.isEmpty()) {
            return List.of();
        }

        List<String> links = new ArrayList<>(Math.min(value.size(), MAX_LANE_LINKS));

        for (String link : value) {
            if (link == null || !LINK_PATTERN.matcher(link).matches() || links.contains(link)) {
                continue;
            }

            links.add(link);

            if (links.size() >= MAX_LANE_LINKS) {
                break;
            }
        }

        return List.copyOf(links);
    }

    private static final java.util.regex.Pattern LINK_PATTERN =
            java.util.regex.Pattern.compile("\\d{1,2}:\\d{1,2}>\\d{1,2}:\\d{1,2}");

    public boolean hasSignal() {
        return signal != null;
    }

    /** 存档 / 网络用的 key：按 0.01 格量化，保证同一个节点每次算出来一样 */
    public String key() {
        return keyOf(position);
    }

    public static String keyOf(Vec3 node) {
        return keyOf(node.x, node.y, node.z);
    }

    public static String keyOf(double x, double y, double z) {
        return String.format(
                Locale.ROOT,
                "%d:%d:%d",
                Math.round(x * 100.0D),
                Math.round(y * 100.0D),
                Math.round(z * 100.0D)
        );
    }

    /** 从存档 key 反解路口中心坐标；格式不对返回 null */
    public static Vec3 positionOf(String key) {
        String[] parts = key.split(":");

        if (parts.length != 3) {
            return null;
        }

        try {
            return new Vec3(
                    Integer.parseInt(parts[0]) / 100.0D,
                    Integer.parseInt(parts[1]) / 100.0D,
                    Integer.parseInt(parts[2]) / 100.0D
            );
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
