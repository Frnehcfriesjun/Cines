package com.gy.cines;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 服务端配置（跟着存档走，文件在 {@code serverconfig/cines-server.toml}）。
 *
 * 目前只有交通模拟的开关和密度：车太多挡路、或者根本不想要车的时候，
 * 不用改代码，改配置就行，改了下一 tick 就生效。
 */
public final class CinesConfig {

    public static final ModConfigSpec SPEC;

    /** 是否启用交通模拟；关掉后已有的车会逐步清空 */
    public static final ModConfigSpec.BooleanValue TRAFFIC_ENABLED;

    /** 车辆密度百分比：100 = 默认（约每 45 格一辆），0 = 没有车，上限 400 */
    public static final ModConfigSpec.IntValue TRAFFIC_DENSITY_PERCENT;

    /** Per-dimension vehicle cap (residents + intercity). Clamped to 8..4000. */
    public static final ModConfigSpec.IntValue TRAFFIC_MAX_VEHICLES;

    /** 红绿灯：绿灯、黄灯各亮多久（秒） */
    public static final ModConfigSpec.IntValue SIGNAL_GREEN_SECONDS;
    public static final ModConfigSpec.IntValue SIGNAL_YELLOW_SECONDS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        builder.push("traffic");

        TRAFFIC_ENABLED = builder
                .comment("Whether the traffic simulation spawns vehicles at all.")
                .define("enabled", true);

        TRAFFIC_DENSITY_PERCENT = builder
                .comment(
                        "Vehicle density in percent. 100 means roughly one vehicle per 45 blocks of road.",
                        "0 disables spawning; values above 100 pack the roads tighter (capped per dimension)."
                )
                .defineInRange("densityPercent", 100, 0, 800);

        TRAFFIC_MAX_VEHICLES = builder
                .comment(
                        "Hard cap on simulated vehicles per dimension (residents + intercity).",
                        "Raise it for big servers, lower it if the simulation thread or bandwidth becomes the bottleneck.",
                        "Range 8 ~ 4000; default 400."
                )
                .defineInRange("maxVehicles", 400, 8, 4000);

        SIGNAL_GREEN_SECONDS = builder
                .comment("How long the green phase of every traffic light lasts, in seconds.")
                .defineInRange("signalGreenSeconds", 10, 2, 60);

        SIGNAL_YELLOW_SECONDS = builder
                .comment("How long the yellow phase of every traffic light lasts, in seconds.")
                .defineInRange("signalYellowSeconds", 2, 1, 10);

        builder.pop();

        SPEC = builder.build();
    }

    private CinesConfig() {
    }
}
