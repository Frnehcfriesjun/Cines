package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.client.ClientDisplaySettings;
import com.gy.cines.client.ClientEditDefaults;
import com.lowdragmc.lowdraglib2.gui.holder.ModularUIScreen;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.style.StylesheetManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 编辑器设置界面（右半屏，双列）：
 *
 * <p>左列 = 新建道路的默认值：宽度、颜色、每侧车道数、每方向车道数、批量间距、
 * 中间线、单向 / 双向、是否可变道。</p>
 *
 * <p>右列 = 客户端显示开关：道路、道路附属物、车辆、道路模式、车辆轨迹。</p>
 *
 * <p>手持道路管理器按 G 打开（见 ClientKeyMappings）。</p>
 *
 * <p>数据流：点保存 -> 发给服务端 -> 服务端夹到合法范围并保存 -> 回传 ->
 * ClientEditDefaults 更新。界面显示的值永远等于服务端实际会用的值。</p>
 */
public final class EditSettingsScreen {

    private static final int PANEL_WIDTH = 416;
    private static final int PANEL_HEIGHT = 268;

    /** 左列（道路默认值）起点；右列再往右挪一栏 */
    private static final int LEFT_X = 8;
    private static final int RIGHT_X = 214;
    private static final int LABEL_WIDTH = 96;
    private static final int FIELD_WIDTH = 96;
    private static final int ROW = EditorGui.ROW_HEIGHT;
    private static final int STEP = 22;

    private EditSettingsScreen() {
    }

    public static void open() {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        UIElement panelRoot = buildRoot();
        EditorGui.fitToScreenRight(panelRoot, PANEL_WIDTH, PANEL_HEIGHT);

        UI ui = UI.of(
                panelRoot,
                StylesheetManager.INSTANCE.getStylesheetSafe(StylesheetManager.MC_MERGED)
        );

        minecraft.setScreen(new ModularUIScreen(
                ModularUI.of(ui, minecraft.player),
                Component.translatable("cines.gui.settings.title")
        ));
    }

    private static UIElement buildRoot() {
        UIElement root = EditorGui.panel(PANEL_WIDTH, PANEL_HEIGHT);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.title"),
                8, 4, PANEL_WIDTH - 16, 14
        ));

        // ================= 左列：新建道路默认值 =================
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.group_road"),
                LEFT_X, 22, 196, ROW
        ));

        TextField widthField = EditorGui.widthField(
                String.valueOf(ClientEditDefaults.getWidth())
        );
        int row = 42;
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.width"),
                LEFT_X, row, LABEL_WIDTH, ROW
        ));
        root.addChild(EditorGui.at(
                widthField,
                LEFT_X + LABEL_WIDTH, row - 2, FIELD_WIDTH, ROW
        ));

        TextField colorField = EditorGui.field(
                String.format("%08X", ClientEditDefaults.getColor())
        );
        colorField.setAnyString();

        UIElement preview = EditorGui.colorPreview(ClientEditDefaults.getColor());
        colorField.setTextResponder(raw -> EditorGui.setPreviewColor(
                preview,
                EditorGui.parseColor(raw, ClientEditDefaults.getColor())
        ));

        row += STEP;
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.color"),
                LEFT_X, row, LABEL_WIDTH, ROW
        ));
        root.addChild(EditorGui.at(
                colorField,
                LEFT_X + LABEL_WIDTH, row - 2, FIELD_WIDTH - 30, ROW
        ));
        root.addChild(EditorGui.at(
                preview,
                LEFT_X + LABEL_WIDTH + FIELD_WIDTH - 24, row - 2, 24, ROW
        ));

        // 批量放置：每侧放几条
        TextField lanesField = EditorGui.field(
                String.valueOf(ClientEditDefaults.getLanesPerSide())
        );
        lanesField.setAnyString();

        row += STEP;
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.lanes"),
                LEFT_X, row, LABEL_WIDTH, ROW
        ));
        root.addChild(EditorGui.at(
                lanesField,
                LEFT_X + LABEL_WIDTH, row - 2, FIELD_WIDTH, ROW
        ));

        // 单条道路：每个方向几条车道
        TextField lanesPerDirectionField = EditorGui.field(
                String.valueOf(ClientEditDefaults.getLanesPerDirection())
        );
        lanesPerDirectionField.setAnyString();

        row += STEP;
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.lanes_per_direction"),
                LEFT_X, row, LABEL_WIDTH, ROW
        ));
        root.addChild(EditorGui.at(
                lanesPerDirectionField,
                LEFT_X + LABEL_WIDTH, row - 2, FIELD_WIDTH, ROW
        ));

        // 批量放置：相邻道路之间的空隙
        TextField gapField = EditorGui.doubleField(
                String.format("%.2f", ClientEditDefaults.getLaneGap()),
                0.0D,
                8.0D
        );

        row += STEP;
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.lane_gap"),
                LEFT_X, row, LABEL_WIDTH, ROW
        ));
        root.addChild(EditorGui.at(
                gapField,
                LEFT_X + LABEL_WIDTH, row - 2, FIELD_WIDTH, ROW
        ));

        boolean[] centerLine = {ClientEditDefaults.hasCenterLine()};
        row += STEP;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton(centerLine),
                LEFT_X, row, 196, 16
        ));

        boolean[] oneWay = {ClientEditDefaults.isOneWay()};
        row += STEP;
        root.addChild(EditorGui.at(
                EditorGui.directionButton(oneWay),
                LEFT_X, row, 196, 16
        ));

        boolean[] laneChange = {ClientEditDefaults.hasLaneChange()};
        row += STEP;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.road.lane_change", laneChange),
                LEFT_X, row, 196, 16
        ));

        // ================= 右列：客户端显示开关 =================
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.group_display"),
                RIGHT_X, 22, 196, ROW
        ));

        boolean[] showRoads = {ClientDisplaySettings.showRoads()};
        int rightRow = 42;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_roads",
                        showRoads,
                        ClientDisplaySettings::setShowRoads
                ),
                RIGHT_X, rightRow, 196, 16
        ));

        boolean[] showSignals = {ClientDisplaySettings.showSignals()};
        rightRow += STEP;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_signals",
                        showSignals,
                        ClientDisplaySettings::setShowSignals
                ),
                RIGHT_X, rightRow, 196, 16
        ));

        boolean[] showTraffic = {ClientDisplaySettings.showTraffic()};
        rightRow += STEP;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_traffic",
                        showTraffic,
                        ClientDisplaySettings::setShowTraffic
                ),
                RIGHT_X, rightRow, 196, 16
        ));

        boolean[] curved = {ClientDisplaySettings.curvedRoads()};
        rightRow += STEP;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.road_mode",
                        curved,
                        ClientDisplaySettings::setCurvedRoads
                ),
                RIGHT_X, rightRow, 196, 16
        ));

        boolean[] showPaths = {ClientDisplaySettings.showVehiclePaths()};
        rightRow += STEP;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_paths",
                        showPaths,
                        ClientDisplaySettings::setShowVehiclePaths
                ),
                RIGHT_X, rightRow, 196, 16
        ));

        // 调试轨迹采样：保留多久、每走多远记一个点（改完立刻生效，并写入客户端配置）
        boolean[] showDebug = {ClientDisplaySettings.showVehicleDebug()};
        rightRow += STEP;
        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.vehicle_debug",
                        showDebug,
                        ClientDisplaySettings::setShowVehicleDebug
                ),
                RIGHT_X, rightRow, 196, 16
        ));

        TextField pathSecondsField = EditorGui.doubleField(
                String.format("%.1f", ClientDisplaySettings.pathSeconds()),
                ClientDisplaySettings.MIN_PATH_SECONDS,
                ClientDisplaySettings.MAX_PATH_SECONDS
        );
        pathSecondsField.setTextResponder(raw -> {
            try {
                ClientDisplaySettings.setPathSeconds(Double.parseDouble(raw.trim()));
            } catch (RuntimeException ignored) {
                // 输入到一半（比如只有一个减号）时先不生效
            }
        });

        rightRow += STEP;
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.path_seconds"),
                RIGHT_X, rightRow, 118, ROW
        ));
        root.addChild(EditorGui.at(
                pathSecondsField,
                RIGHT_X + 122, rightRow - 2, 74, ROW
        ));

        TextField pathStepField = EditorGui.doubleField(
                String.format("%.2f", ClientDisplaySettings.pathStep()),
                ClientDisplaySettings.MIN_PATH_STEP,
                ClientDisplaySettings.MAX_PATH_STEP
        );
        pathStepField.setTextResponder(raw -> {
            try {
                ClientDisplaySettings.setPathStep(Double.parseDouble(raw.trim()));
            } catch (RuntimeException ignored) {
                // 同上
            }
        });

        rightRow += STEP;
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.path_step"),
                RIGHT_X, rightRow, 118, ROW
        ));
        root.addChild(EditorGui.at(
                pathStepField,
                RIGHT_X + 122, rightRow - 2, 74, ROW
        ));
        // ================= 底部按钮 =================
        int buttonRow = PANEL_HEIGHT - 24;

        root.addChild(EditorGui.at(
                EditorGui.button(
                        "cines.gui.road.save",
                        () -> save(
                                widthField,
                                colorField,
                                lanesField,
                                lanesPerDirectionField,
                                gapField,
                                centerLine,
                                oneWay,
                                laneChange
                        )
                ),
                LEFT_X, buttonRow, 96, 16
        ));
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.close", EditSettingsScreen::close),
                LEFT_X + 104, buttonRow, 96, 16
        ));

        return root;
    }

    private static void save(
            TextField widthField,
            TextField colorField,
            TextField lanesField,
            TextField lanesPerDirectionField,
            TextField gapField,
            boolean[] centerLine,
            boolean[] oneWay,
            boolean[] laneChange
    ) {
        Float width = EditorGui.parseWidth(widthField.getValue());

        if (width == null) {
            return;
        }

        int color = EditorGui.parseColor(
                colorField.getValue(),
                ClientEditDefaults.getColor()
        );

        int lanesPerSide = EditorGui.parseLanes(
                lanesField.getValue(),
                ClientEditDefaults.getLanesPerSide()
        );

        int lanesPerDirection = EditorGui.parseLanesPerDirection(
                lanesPerDirectionField.getValue(),
                ClientEditDefaults.getLanesPerDirection()
        );

        float laneGap = parseGap(gapField.getValue());

        // 本地先改，界面看起来立刻生效；服务端回传后会被覆盖成最终值
        ClientEditDefaults.update(
                width,
                color,
                lanesPerSide,
                centerLine[0],
                oneWay[0],
                laneChange[0],
                lanesPerDirection,
                laneGap
        );
        CinesClientRequests.saveDefaultEdit(
                width,
                color,
                lanesPerSide,
                centerLine[0],
                oneWay[0],
                laneChange[0],
                lanesPerDirection,
                laneGap
        );

        close();
    }

    private static float parseGap(String raw) {
        try {
            float value = Float.parseFloat(raw.trim());

            if (!Float.isFinite(value)) {
                return ClientEditDefaults.getLaneGap();
            }

            return Math.max(0.0F, Math.min(8.0F, value));
        } catch (RuntimeException exception) {
            return ClientEditDefaults.getLaneGap();
        }
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }
}
