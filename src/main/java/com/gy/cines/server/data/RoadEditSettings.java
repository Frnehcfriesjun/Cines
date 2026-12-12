package com.gy.cines.server.data;

import com.gy.cines.data.LineSegment;
import com.gy.cines.item.RoadManager;
import com.gy.cines.util.RoadUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;

/**
 * 每个玩家的道路默认设置（新道路用什么宽度、颜色，批量车道每侧几条）。
 *
 * 存在玩家的 persistentData 里：
 * - 会跟着玩家存档一起保存，重启后还在；
 * - 每个玩家各自一份，联机时不会互相覆盖。
 *
 * 注意这里存的是 “服务端认为的值”。客户端也要显示这份数据，
 * 所以修改后会通过 EditDefaultsSyncPayload 回传给客户端。
 */
public final class RoadEditSettings {

    private static final String WIDTH_KEY = "cines.default_width";
    private static final String COLOR_KEY = "cines.default_color";
    private static final String LANES_KEY = "cines.default_lanes";
    private static final String CENTER_LINE_KEY = "cines.default_center_line";
    private static final String ONE_WAY_KEY = "cines.default_one_way";
    private static final String LANE_CHANGE_KEY = "cines.default_lane_change";
    private static final String LANES_PER_DIRECTION_KEY = "cines.default_lanes_per_direction";
    private static final String LANE_GAP_KEY = "cines.default_lane_gap";

    private RoadEditSettings() {
    }

    public static float getWidth(Player player) {
        CompoundTag data = player.getPersistentData();

        return data.contains(WIDTH_KEY)
                ? data.getFloat(WIDTH_KEY)
                : RoadManager.DEFAULT_WIDTH;
    }

    public static int getColor(Player player) {
        CompoundTag data = player.getPersistentData();

        return data.contains(COLOR_KEY)
                ? data.getInt(COLOR_KEY)
                : RoadManager.DEFAULT_COLOR;
    }

    /** 批量车道时每侧放几条；老存档没有这个键时用默认值 */
    public static int getLanesPerSide(Player player) {
        CompoundTag data = player.getPersistentData();

        return data.contains(LANES_KEY)
                ? data.getInt(LANES_KEY)
                : RoadUtil.DEFAULT_LANES_PER_SIDE;
    }

    /** 批量车道是否带中间那条；老存档没有这个键时默认带（和改动前行为一致） */
    public static boolean hasCenterLine(Player player) {
        CompoundTag data = player.getPersistentData();

        return !data.contains(CENTER_LINE_KEY) || data.getBoolean(CENTER_LINE_KEY);
    }

    /** 新建道路默认是不是单向；老存档没有这个键时默认双向 */
    public static boolean isOneWay(Player player) {
        CompoundTag data = player.getPersistentData();

        return data.contains(ONE_WAY_KEY)
                ? data.getBoolean(ONE_WAY_KEY)
                : LineSegment.DEFAULT_DIRECTION == LineSegment.Direction.ONE_WAY;
    }

    /** 新建道路默认允不允许变道；老存档没有这个键时默认允许 */
    public static boolean hasLaneChange(Player player) {
        CompoundTag data = player.getPersistentData();

        return !data.contains(LANE_CHANGE_KEY)
                || data.getBoolean(LANE_CHANGE_KEY);
    }

    /** 单条道路每个方向几条车道；老存档没有时是 1 */
    public static int getLanesPerDirection(Player player) {
        CompoundTag data = player.getPersistentData();

        return data.contains(LANES_PER_DIRECTION_KEY)
                ? data.getInt(LANES_PER_DIRECTION_KEY)
                : 1;
    }

    /** 批量放置时相邻道路之间的空隙（格）；老存档默认 0，也就是紧贴 */
    public static float getLaneGap(Player player) {
        CompoundTag data = player.getPersistentData();

        return data.contains(LANE_GAP_KEY) ? data.getFloat(LANE_GAP_KEY) : 0.0F;
    }

    public static void set(
            Player player,
            float width,
            int color,
            int lanesPerSide,
            int lanesPerDirection,
            float laneGap,
            boolean centerLine,
            boolean oneWay,
            boolean laneChange
    ) {
        CompoundTag data = player.getPersistentData();

        data.putFloat(WIDTH_KEY, width);
        data.putInt(COLOR_KEY, color);
        data.putInt(LANES_KEY, lanesPerSide);
        data.putInt(LANES_PER_DIRECTION_KEY, lanesPerDirection);
        data.putFloat(LANE_GAP_KEY, laneGap);
        data.putBoolean(CENTER_LINE_KEY, centerLine);
        data.putBoolean(ONE_WAY_KEY, oneWay);
        data.putBoolean(LANE_CHANGE_KEY, laneChange);
    }
}
