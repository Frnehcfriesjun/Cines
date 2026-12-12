package com.gy.cines.traffic;

/**
 * 单个路口红绿灯的相位与灯位配置。
 *
 * 只是 {@link com.gy.cines.data.Junction} 的一个可选字段：没有红绿灯的路口这一项为 null。
 * 停止线距离、斑马线、路口箭头这些附属物不在这里，归路口自己管。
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

    /** 是不是全默认值（全默认就不必单独存盘） */
    public boolean isDefault() {
        return greenSeconds == DEFAULT.greenSeconds()
                && yellowSeconds == DEFAULT.yellowSeconds()
                && offsetSeconds == 0.0D
                && lateralOffset == 0.0D
                && alongOffset == 0.0D
                && poleHeight == DEFAULT.poleHeight()
                && !flipPhases;
    }
}
