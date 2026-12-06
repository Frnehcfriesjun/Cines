package com.gy.cines.client;

import com.gy.cines.item.RoadManager;
import com.gy.cines.util.RoadUtil;

/**
 * 客户端保存的 “默认宽度 / 颜色 / 每侧车道数”，只用于界面显示和批量预览。
 *
 * 真正的值在服务端（RoadEditSettings），这里的值来自服务端下发的
 * EditDefaultsSyncPayload，客户端绝不自己修改它去影响建路结果。
 */
public final class ClientEditDefaults {

    private static float width = RoadManager.DEFAULT_WIDTH;
    private static int color = RoadManager.DEFAULT_COLOR;
    private static int lanesPerSide = RoadUtil.DEFAULT_LANES_PER_SIDE;

    private ClientEditDefaults() {
    }

    public static float getWidth() {
        return width;
    }

    public static int getColor() {
        return color;
    }

    /** 批量车道时每侧放几条（0 = 只放中间那一条） */
    public static int getLanesPerSide() {
        return lanesPerSide;
    }

    public static void update(float newWidth, int newColor, int newLanesPerSide) {
        width = newWidth;
        color = newColor;
        lanesPerSide = newLanesPerSide;
    }

    public static void reset() {
        width = RoadManager.DEFAULT_WIDTH;
        color = RoadManager.DEFAULT_COLOR;
        lanesPerSide = RoadUtil.DEFAULT_LANES_PER_SIDE;
    }
}
