package com.gy.cines.server.data;

import com.gy.cines.item.RoadManager;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;

/**
 * 每个玩家的道路默认设置（新道路用什么宽度和颜色）。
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

    public static void set(Player player, float width, int color) {
        CompoundTag data = player.getPersistentData();

        data.putFloat(WIDTH_KEY, width);
        data.putInt(COLOR_KEY, color);
    }
}
