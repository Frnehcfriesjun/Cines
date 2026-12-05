package com.gy.cines.client;

import com.gy.cines.item.RoadManager;

/**
 * 客户端保存的 “默认宽度 / 颜色”，只用于界面显示。
 *
 * 真正的值在服务端（RoadEditSettings），这里的值来自服务端下发的
 * EditDefaultsSyncPayload，客户端绝不自己修改它去影响建路结果。
 */
public final class ClientEditDefaults {

    private static float width = RoadManager.DEFAULT_WIDTH;
    private static int color = RoadManager.DEFAULT_COLOR;

    private ClientEditDefaults() {
    }

    public static float getWidth() {
        return width;
    }

    public static int getColor() {
        return color;
    }

    public static void update(float newWidth, int newColor) {
        width = newWidth;
        color = newColor;
    }

    public static void reset() {
        width = RoadManager.DEFAULT_WIDTH;
        color = RoadManager.DEFAULT_COLOR;
    }
}
