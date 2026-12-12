package com.gy.cines.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.loading.FMLPaths;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 客户端显示开关：是否画道路、道路附属物（红绿灯等）、是否画交通车辆。
 *
 * 这些只是画面偏好，不参与服务端数据，也不影响模拟；在编辑器设置（G）里切换，
 * 点了立即生效，并写入 {@code config/cines-client.json}，下次进游戏还是上次的选择。
 */
public final class ClientDisplaySettings {

    private static final String FILE_NAME = "cines-client.json";

    private static boolean showRoads = true;
    private static boolean showSignals = true;
    private static boolean showTraffic = true;
    private static boolean curvedRoads = true;
    private static boolean showVehiclePaths;
    private static boolean loaded;

    private ClientDisplaySettings() {
    }

    public static boolean showRoads() {
        ensureLoaded();

        return showRoads;
    }

    public static void setShowRoads(boolean value) {
        ensureLoaded();
        showRoads = value;
        save();
    }

    /** 道路附属物：红绿灯、停止线、人行道、路口箭头与白框 */
    public static boolean showSignals() {
        ensureLoaded();

        return showSignals;
    }

    public static void setShowSignals(boolean value) {
        ensureLoaded();
        showSignals = value;
        save();
    }

    public static boolean showTraffic() {
        ensureLoaded();

        return showTraffic;
    }

    public static void setShowTraffic(boolean value) {
        ensureLoaded();
        showTraffic = value;
        save();
    }

    /** 新建道路默认走曲线模式；关掉就是直线模式（斜着拖也是直的） */
    public static boolean curvedRoads() {
        ensureLoaded();

        return curvedRoads;
    }

    public static void setCurvedRoads(boolean value) {
        ensureLoaded();
        curvedRoads = value;
        save();
    }

    /** 调试：把每辆车最近走过的轨迹画出来，方便定位漂移 / 抽搐 */
    public static boolean showVehiclePaths() {
        ensureLoaded();

        return showVehiclePaths;
    }

    public static void setShowVehiclePaths(boolean value) {
        ensureLoaded();
        showVehiclePaths = value;
        save();
    }

    /** 测试 / 退出登录时恢复默认（不会写文件） */
    public static void reset() {
        showRoads = true;
        showSignals = true;
        showTraffic = true;
        curvedRoads = true;
        showVehiclePaths = false;
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }

        loaded = true;

        Path path = path();

        if (!Files.exists(path)) {
            return;
        }

        try (Reader reader = Files.newBufferedReader(path)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();

            if (json.has("showRoads")) {
                showRoads = json.get("showRoads").getAsBoolean();
            }

            if (json.has("showSignals")) {
                showSignals = json.get("showSignals").getAsBoolean();
            }

            if (json.has("showTraffic")) {
                showTraffic = json.get("showTraffic").getAsBoolean();
            }

            if (json.has("curvedRoads")) {
                curvedRoads = json.get("curvedRoads").getAsBoolean();
            }

            if (json.has("showVehiclePaths")) {
                showVehiclePaths = json.get("showVehiclePaths").getAsBoolean();
            }
        } catch (Exception ignored) {
            // 配置损坏就当没有，下次保存会覆盖成合法内容
        }
    }

    private static void save() {
        Path path = path();

        try {
            Files.createDirectories(path.getParent());
        } catch (Exception ignored) {
            return;
        }

        try (Writer writer = Files.newBufferedWriter(path)) {
            JsonObject json = new JsonObject();

            json.addProperty("showRoads", showRoads);
            json.addProperty("showSignals", showSignals);
            json.addProperty("showTraffic", showTraffic);
            json.addProperty("curvedRoads", curvedRoads);
            json.addProperty("showVehiclePaths", showVehiclePaths);

            writer.write(json.toString());
        } catch (Exception ignored) {
            // 写不进去也不影响本次游戏内的显示
        }
    }

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }
}
