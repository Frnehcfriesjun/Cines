package com.gy.cines.traffic;

import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * 单个路口信号灯的配置。
 *
 * 以前绿灯 / 黄灯时长是全局配置，所有路口一模一样；现在每个路口可以单独存一份，
 * 包括相位（绿灯、黄灯、相位偏移、两组相位是否互换）、灯的位置（横向 / 纵向偏移、杆高），
 * 以及路口附属物（停止线距离、路口内箭头、人行道）。
 *
 * 以路口节点坐标作为 key（{@link #keyOf(Vec3)}），存进 {@code cines_data}。
 *
 * @param greenSeconds   绿灯时长（秒）
 * @param yellowSeconds  黄灯时长（秒）
 * @param offsetSeconds  相位偏移（秒），让相邻路口错开变灯
 * @param lateralOffset  灯杆相对默认位置的横向偏移（沿来向右手边为正，可负）
 * @param alongOffset    灯杆沿来向的偏移（正 = 更靠近路口外的车辆一侧）
 * @param poleHeight     灯杆高度（格）
 * @param flipPhases     两组相位是否互换（南北 / 东西对调）
 * @param stopDistance   停止线离路口中心的距离（格），同时决定车辆停在哪
 * @param junctionArrows 路口内是否画车道走向箭头
 * @param crosswalk      是否画人行道（斑马线）
 * @param crosswalkWidth 人行道沿行车方向的宽度（格）
 */
public record SignalConfig(
        double greenSeconds,
        double yellowSeconds,
        double offsetSeconds,
        double lateralOffset,
        double alongOffset,
        double poleHeight,
        boolean flipPhases,
        double stopDistance,
        boolean junctionArrows,
        boolean crosswalk,
        double crosswalkWidth
) {

    /** 人行道默认宽度（格） */
    public static final double DEFAULT_CROSSWALK_WIDTH = 2.0D;

    /** 默认值：跟原来全局配置一样 */
    public static final SignalConfig DEFAULT = new SignalConfig(
            TrafficSignals.GREEN_SECONDS,
            TrafficSignals.YELLOW_SECONDS,
            0.0D,
            0.0D,
            0.0D,
            2.1D,
            false,
            TrafficSignals.STOP_DISTANCE,
            true,
            true,
            DEFAULT_CROSSWALK_WIDTH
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
    public static final double MIN_STOP_DISTANCE = 0.5D;
    public static final double MAX_STOP_DISTANCE = 12.0D;
    public static final double MIN_CROSSWALK_WIDTH = 0.5D;
    public static final double MAX_CROSSWALK_WIDTH = 6.0D;

    /** 只改相位 / 位置时用：附属物全部取默认值 */
    public SignalConfig(
            double greenSeconds,
            double yellowSeconds,
            double offsetSeconds,
            double lateralOffset,
            double alongOffset,
            double poleHeight,
            boolean flipPhases
    ) {
        this(
                greenSeconds,
                yellowSeconds,
                offsetSeconds,
                lateralOffset,
                alongOffset,
                poleHeight,
                flipPhases,
                TrafficSignals.STOP_DISTANCE,
                true,
                true,
                DEFAULT_CROSSWALK_WIDTH
        );
    }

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

    /** 是不是全默认值（全默认就不必存盘，可以直接删掉这条记录） */
    public boolean isDefault() {
        return greenSeconds == DEFAULT.greenSeconds()
                && yellowSeconds == DEFAULT.yellowSeconds()
                && offsetSeconds == 0.0D
                && lateralOffset == 0.0D
                && alongOffset == 0.0D
                && poleHeight == DEFAULT.poleHeight()
                && !flipPhases
                && stopDistance == DEFAULT.stopDistance()
                && junctionArrows
                && crosswalk
                && crosswalkWidth == DEFAULT.crosswalkWidth();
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
