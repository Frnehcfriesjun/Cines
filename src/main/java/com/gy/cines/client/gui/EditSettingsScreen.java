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
 * 编辑器设置界面：调整 “新建道路的默认宽度 / 颜色”、“批量车道每侧几条”
 * 以及 “要不要中间那条”（关掉就是偶数车道）。
 *
 * 手持道路管理器按 G 打开（见 ClientKeyMappings）。
 *
 * 数据流：点保存 -> 发给服务端 -> 服务端夹到合法范围并保存 -> 回传 ->
 * ClientEditDefaults 更新。界面显示的值永远等于服务端实际会用的值。
 * 车道数也走同一条路，所以进游戏 / 重登之后还是上次设置的那个数。
 */
public final class EditSettingsScreen {

    private static final int PANEL_WIDTH = 200;
    private static final int PANEL_HEIGHT = 278;
    private static final int LABEL_WIDTH = 46;
    private static final int FIELD_WIDTH = 90;

    private EditSettingsScreen() {
    }

    public static void open() {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        UIElement panelRoot = buildRoot();
        EditorGui.fitToScreen(panelRoot, PANEL_WIDTH, PANEL_HEIGHT);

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
                8, 6, PANEL_WIDTH - 16, 12
        ));

        // ----- 默认宽度 -----
        TextField widthField = EditorGui.widthField(
                String.valueOf(ClientEditDefaults.getWidth())
        );

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.width"),
                8, 30, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                widthField,
                8 + LABEL_WIDTH, 28, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));

        // ----- 默认颜色 -----
        TextField colorField = EditorGui.field(
                String.format("%08X", ClientEditDefaults.getColor())
        );
        colorField.setAnyString();

        UIElement preview = EditorGui.colorPreview(ClientEditDefaults.getColor());

        colorField.setTextResponder(raw -> EditorGui.setPreviewColor(
                preview,
                EditorGui.parseColor(raw, ClientEditDefaults.getColor())
        ));

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.color"),
                8, 50, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                colorField,
                8 + LABEL_WIDTH, 48, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                preview,
                8 + LABEL_WIDTH + FIELD_WIDTH + 6, 48, 24, EditorGui.ROW_HEIGHT
        ));

        // ----- 每侧车道数 -----
        TextField lanesField = EditorGui.field(
                String.valueOf(ClientEditDefaults.getLanesPerSide())
        );
        lanesField.setAnyString();

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.settings.lanes"),
                8, 70, LABEL_WIDTH + 20, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                lanesField,
                8 + LABEL_WIDTH + 20, 68, FIELD_WIDTH - 20, EditorGui.ROW_HEIGHT
        ));

        // ----- 中间线开关（关掉就是 2 × 每侧车道数，偶数车道） -----
        boolean[] centerLine = {ClientEditDefaults.hasCenterLine()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton(centerLine),
                8, 90, 150, 16
        ));

        // ----- 默认行驶方向（单向 / 双向） -----
        boolean[] oneWay = {ClientEditDefaults.isOneWay()};

        root.addChild(EditorGui.at(
                EditorGui.directionButton(oneWay),
                8, 110, 150, 16
        ));

        // ----- 默认是否可变道 -----
        boolean[] laneChange = {ClientEditDefaults.hasLaneChange()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.road.lane_change", laneChange),
                8, 130, 150, 16
        ));

        // ----- 显示开关（只影响客户端渲染，立刻生效） -----
        boolean[] showRoads = {ClientDisplaySettings.showRoads()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_roads",
                        showRoads,
                        ClientDisplaySettings::setShowRoads
                ),
                8, 150, 150, 16
        ));

        // 道路附属物：红绿灯、停止线、人行道、路口箭头
        boolean[] showSignals = {ClientDisplaySettings.showSignals()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_signals",
                        showSignals,
                        ClientDisplaySettings::setShowSignals
                ),
                8, 170, 150, 16
        ));

        boolean[] showTraffic = {ClientDisplaySettings.showTraffic()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_traffic",
                        showTraffic,
                        ClientDisplaySettings::setShowTraffic
                ),
                8, 190, 150, 16
        ));

        // ----- 道路模式：曲线 / 直线（只影响新建道路，立刻生效） -----
        boolean[] curved = {ClientDisplaySettings.curvedRoads()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.road_mode",
                        curved,
                        ClientDisplaySettings::setCurvedRoads
                ),
                8, 210, 150, 16
        ));

        // ----- 调试：车辆行驶轨迹 -----
        boolean[] showPaths = {ClientDisplaySettings.showVehiclePaths()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton(
                        "cines.gui.settings.show_paths",
                        showPaths,
                        ClientDisplaySettings::setShowVehiclePaths
                ),
                8, 230, 150, 16
        ));

        // ----- 按钮 -----
        root.addChild(EditorGui.at(
                EditorGui.button(
                        "cines.gui.road.save",
                        () -> save(
                                widthField, colorField, lanesField,
                                centerLine, oneWay, laneChange
                        )
                ),
                8, 252, 64, 16
        ));
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.close", EditSettingsScreen::close),
                78, 252, 64, 16
        ));

        return root;
    }

    private static void save(
            TextField widthField,
            TextField colorField,
            TextField lanesField,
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

        // 本地先改，界面看起来立刻生效；服务端回传后会被覆盖成最终值
        ClientEditDefaults.update(
                width, color, lanesPerSide, centerLine[0], oneWay[0], laneChange[0]
        );
        CinesClientRequests.saveDefaultEdit(
                width, color, lanesPerSide, centerLine[0], oneWay[0], laneChange[0]
        );

        close();
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }
}
