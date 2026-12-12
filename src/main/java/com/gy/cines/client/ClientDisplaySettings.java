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
    private static boolean showVehicleDebug;
    private static boolean loaded;

    public static final double DEFAULT_PATH_SECONDS = 3.0D;
    public static final double MIN_PATH_SECONDS = 0.5D;
    public static final double MAX_PATH_SECONDS = 30.0D;

    public static final double DEFAULT_PATH_STEP = 0.08D;
    public static final double MIN_PATH_STEP = 0.02D;
    public static final double MAX_PATH_STEP = 2.0D;

    /** 调试轨迹保留多久（秒）：调大看更长的历史，调小只看最近一小段 */
    private static double pathSeconds = DEFAULT_PATH_SECONDS;
    /** 调试轨迹的采样步长（格）：每走过这么远记一个点，越小越密 */
    private static double pathStep = DEFAULT_PATH_STEP;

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

    public static boolean showVehicleDebug() {
        ensureLoaded();

        return showVehicleDebug;
    }

    public static void setShowVehicleDebug(boolean value) {
        showVehicleDebug = value;
        save();
    }

    public static void setShowVehiclePaths(boolean value) {
        ensureLoaded();
        showVehiclePaths = value;
        save();
    }

    /** 调试轨迹保留时长（秒） */
    public static double pathSeconds() {
        ensureLoaded();

        return pathSeconds;
    }

    public static void setPathSeconds(double value) {
        ensureLoaded();
        pathSeconds = clampPathSeconds(value);
        save();
    }

    /** 调试轨迹采样步长（格） */
    public static double pathStep() {
        ensureLoaded();

        return pathStep;
    }

    public static void setPathStep(double value) {
        ensureLoaded();
        pathStep = clampPathStep(value);
        save();
    }

    /** 夹到合法范围；NaN / Infinity 退回默认值 */
    public static double clampPathSeconds(double value) {
        if (!Double.isFinite(value)) {
            return DEFAULT_PATH_SECONDS;
        }

        return Math.max(MIN_PATH_SECONDS, Math.min(MAX_PATH_SECONDS, value));
    }

    public static double clampPathStep(double value) {
        if (!Double.isFinite(value)) {
            return DEFAULT_PATH_STEP;
        }

        return Math.max(MIN_PATH_STEP, Math.min(MAX_PATH_STEP, value));
    }

    /** 测试 / 退出登录时恢复默认（不会写文件） */
    public static void reset() {
        showRoads = true;
        showSignals = true;
        showTraffic = true;
        curvedRoads = true;
        showVehiclePaths = false;
        showVehicleDebug = false;
        pathSeconds = DEFAULT_PATH_SECONDS;
        pathStep = DEFAULT_PATH_STEP;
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

            if (json.has("showVehicleDebug")) {
                showVehicleDebug = json.get("showVehicleDebug").getAsBoolean();
            }

            if (json.has("showVehiclePaths")) {
                showVehiclePaths = json.get("showVehiclePaths").getAsBoolean();
            }

            if (json.has("pathSeconds")) {
                pathSeconds = clampPathSeconds(json.get("pathSeconds").getAsDouble());
            }

            if (json.has("pathStep")) {
                pathStep = clampPathStep(json.get("pathStep").getAsDouble());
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
        json.addProperty("showVehicleDebug", showVehicleDebug);
            json.addProperty("pathSeconds", pathSeconds);
            json.addProperty("pathStep", pathStep);

            writer.write(json.toString());
        } catch (Exception ignored) {
            // 写不进去也不影响本次游戏内的显示
        }
    }

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }
}
