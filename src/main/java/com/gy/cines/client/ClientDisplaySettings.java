package com.gy.cines.client;

/**
 * 客户端显示开关：是否画道路、是否画交通车辆。
 *
 * 这两个只是画面偏好，不参与服务端数据，也不影响模拟；在编辑器设置（G）里切换，
 * 本次游戏内有效（退出游戏恢复默认打开）。
 */
public final class ClientDisplaySettings {

    private static boolean showRoads = true;
    private static boolean showTraffic = true;

    private ClientDisplaySettings() {
    }

    public static boolean showRoads() {
        return showRoads;
    }

    public static void setShowRoads(boolean value) {
        showRoads = value;
    }

    public static boolean showTraffic() {
        return showTraffic;
    }

    public static void setShowTraffic(boolean value) {
        showTraffic = value;
    }

    public static void reset() {
        showRoads = true;
        showTraffic = true;
    }
}
