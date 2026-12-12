package com.gy.cines.data;

import com.gy.cines.traffic.SignalConfig;
import com.gy.cines.traffic.TrafficSignals;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.UUID;

/**
 * 一个路口的数据。
 *
 * 以前路口附属物（停止线距离、斑马线、路口内箭头）和红绿灯混在同一个
 * {@link SignalConfig} 里，红绿灯成了路口数据的“宿主”。现在反过来：
 * 路口是主体，红绿灯只是路口的一个可选字段（{@link #signal()} 为 null 表示这个路口没有灯）。
 *
 * 这样停止线、斑马线、路口箭头这些附属物只跟路口绑定，和有没有灯无关；
 * 数据也不再被“只有放过灯的路口”限制。
 *
 * @param position       路口中心（道路节点坐标）
 * @param id             路口唯一 id，客户端 / 存档靠它做稳定标识
 * @param stopDistance   停止线离路口中心的距离（格），同时决定车辆停在哪
 * @param junctionArrows 路口内是否画车道走向箭头
 * @param crosswalk      是否画人行道（斑马线）
 * @param crosswalkWidth 人行道沿行车方向的宽度（格）
 * @param signal         红绿灯配置；null 表示这个路口没有红绿灯
 */
public record Junction(
        Vec3 position,
        UUID id,
        double stopDistance,
        boolean junctionArrows,
        boolean crosswalk,
        double crosswalkWidth,
        SignalConfig signal
) {

    /** 人行道默认宽度（格） */
    public static final double DEFAULT_CROSSWALK_WIDTH = 2.0D;

    public static final double MIN_STOP_DISTANCE = 0.5D;
    public static final double MAX_STOP_DISTANCE = 12.0D;
    public static final double MIN_CROSSWALK_WIDTH = 0.5D;
    public static final double MAX_CROSSWALK_WIDTH = 6.0D;

    /** 新路口的默认数据：有附属物、没有红绿灯 */
    public static final double DEFAULT_STOP_DISTANCE = TrafficSignals.STOP_DISTANCE;

    public Junction {
        if (position == null) {
            throw new IllegalArgumentException("position is null");
        }

        if (id == null) {
            throw new IllegalArgumentException("id is null");
        }

        if (!Double.isFinite(stopDistance)
                || stopDistance < MIN_STOP_DISTANCE
                || stopDistance > MAX_STOP_DISTANCE) {
            throw new IllegalArgumentException("stopDistance out of range");
        }

        if (!Double.isFinite(crosswalkWidth)
                || crosswalkWidth < MIN_CROSSWALK_WIDTH
                || crosswalkWidth > MAX_CROSSWALK_WIDTH) {
            throw new IllegalArgumentException("crosswalkWidth out of range");
        }
    }

    /** 新建一个没有红绿灯的默认路口 */
    public static Junction create(Vec3 position) {
        return new Junction(
                position,
                UUID.randomUUID(),
                DEFAULT_STOP_DISTANCE,
                true,
                true,
                DEFAULT_CROSSWALK_WIDTH,
                null
        );
    }

    /** 同一个路口换一份红绿灯配置（null = 拆掉红绿灯） */
    public Junction withSignal(SignalConfig value) {
        return new Junction(
                position,
                id,
                stopDistance,
                junctionArrows,
                crosswalk,
                crosswalkWidth,
                value
        );
    }

    public Junction withFurniture(
            double newStopDistance,
            boolean newJunctionArrows,
            boolean newCrosswalk,
            double newCrosswalkWidth
    ) {
        return new Junction(
                position,
                id,
                newStopDistance,
                newJunctionArrows,
                newCrosswalk,
                newCrosswalkWidth,
                signal
        );
    }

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
