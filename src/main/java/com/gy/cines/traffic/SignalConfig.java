package com.gy.cines.traffic;

import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * 单个路口信号灯的配置。
 *
 * 以前绿灯 / 黄灯时长是全局配置，所有路口一模一样；现在每个路口可以单独存一份，
 * 包括相位（绿灯、黄灯、相位偏移、两组相位是否互换）和灯的位置（横向 / 纵向偏移、杆高）。
 *
 * 以路口节点坐标作为 key（{@link #keyOf(Vec3)}），存进 {@code cines_data}。
 *
 * @param greenSeconds  绿灯时长（秒）
 * @param yellowSeconds 黄灯时长（秒）
 * @param offsetSeconds 相位偏移（秒），让相邻路口错开变灯
 * @param lateralOffset 灯杆相对默认位置的横向偏移（沿来向右手边为正，可负）
 * @param alongOffset   灯杆沿来向的偏移（正 = 更靠近路口外的车辆一侧）
 * @param poleHeight    灯杆高度（格）
 * @param flipPhases    两组相位是否互换（南北 / 东西对调）
 */
public record SignalConfig(
        double greenSeconds,
        double yellowSeconds,
        double offsetSeconds,
        double lateralOffset,
        double alongOffset,
        double poleHeight,
        boolean flipPhases
) {

    /** 默认值：跟原来全局配置一样 */
    public static final SignalConfig DEFAULT = new SignalConfig(
            TrafficSignals.GREEN_SECONDS,
            TrafficSignals.YELLOW_SECONDS,
            0.0D,
            0.0D,
            0.0D,
            2.1D,
            false
    );

    public static final double MIN_GREEN = 2.0D;
    public static final double MAX_GREEN = 60.0D;
    public static final double MIN_YELLOW = 1.0D;
    public static final double MAX_YELLOW = 10.0D;
    public static final double MIN_OFFSET = -60.0D;
    public static final double MAX_OFFSET = 60.0D;
    public static final double MIN_LATERAL = -16.0D;
    public static final double MAX_LATERAL = 16.0D;
    public static final double MIN_ALONG = -8.0D;
    public static final double MAX_ALONG = 8.0D;
    public static final double MIN_POLE_HEIGHT = 1.0D;
    public static final double MAX_POLE_HEIGHT = 8.0D;

    public SignalConfig {
        if (!Double.isFinite(greenSeconds)
                || greenSeconds < MIN_GREEN
                || greenSeconds > MAX_GREEN) {
            throw new IllegalArgumentException("greenSeconds out of range");
        }

        if (!Double.isFinite(yellowSeconds)
                || yellowSeconds < MIN_YELLOW
                || yellowSeconds > MAX_YELLOW) {
            throw new IllegalArgumentException("yellowSeconds out of range");
        }

        if (!Double.isFinite(offsetSeconds)
                || offsetSeconds < MIN_OFFSET
                || offsetSeconds > MAX_OFFSET) {
            throw new IllegalArgumentException("offsetSeconds out of range");
        }

        if (!Double.isFinite(lateralOffset)
                || lateralOffset < MIN_LATERAL
                || lateralOffset > MAX_LATERAL) {
            throw new IllegalArgumentException("lateralOffset out of range");
        }

        if (!Double.isFinite(alongOffset)
                || alongOffset < MIN_ALONG
                || alongOffset > MAX_ALONG) {
            throw new IllegalArgumentException("alongOffset out of range");
        }

        if (!Double.isFinite(poleHeight)
                || poleHeight < MIN_POLE_HEIGHT
                || poleHeight > MAX_POLE_HEIGHT) {
            throw new IllegalArgumentException("poleHeight out of range");
        }
    }

    /** 是不是全默认值（全默认就不必存盘，可以直接删掉这条记录） */
    public boolean isDefault() {
        return greenSeconds == DEFAULT.greenSeconds()
                && yellowSeconds == DEFAULT.yellowSeconds()
                && offsetSeconds == 0.0D
                && lateralOffset == 0.0D
                && alongOffset == 0.0D
                && poleHeight == DEFAULT.poleHeight()
                && !flipPhases;
    }

    /**
     * 路口节点的存档 key：坐标按 0.01 格量化，保证同一个节点每次算出来一样。
     */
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
}
