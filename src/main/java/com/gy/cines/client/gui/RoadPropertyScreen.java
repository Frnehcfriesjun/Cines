package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.data.LineSegment;
import com.gy.cines.util.RoadNetwork;
import com.lowdragmc.lowdraglib2.gui.holder.ModularUIScreen;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.style.StylesheetManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * 道路属性面板（LDLib2）。
 *
 * 左键点中一条道路时打开（见 ClientRoadInteractions）。
 * 面板只负责 “编辑 + 发请求”，自己不修改数据：
 * 点保存 / 删除后调用 CinesClientRequests，服务端校验通过才会真正改，
 * 改完服务端广播回来，ClientDataCache 更新，渲染跟着变。
 *
 * 可编辑的项：
 * - 宽度：道路粗细；
 * - 颜色：ARGB，前两位是透明度；
 * - 曲率：控制点相对中点的横向偏移，0 = 直线，正负 = 往两侧弯；
 * - 行驶方向：双向，或者只从起点走向终点的单向；
 * - 可变道：寻路时能不能换到旁边同向的相邻车道。
 */
public final class RoadPropertyScreen {

    private static final int PANEL_WIDTH = 220;
    private static final int PANEL_HEIGHT = 268;
    private static final int LABEL_WIDTH = 34;
    private static final int FIELD_WIDTH = 84;

    private RoadPropertyScreen() {
    }

    public static void open(LineSegment line) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        UIElement panelRoot = buildRoot(line);
        EditorGui.fitToScreen(panelRoot, PANEL_WIDTH, PANEL_HEIGHT);

        UI ui = UI.of(
                panelRoot,
                StylesheetManager.INSTANCE.getStylesheetSafe(StylesheetManager.MC_MERGED)
        );

        minecraft.setScreen(new ModularUIScreen(
                ModularUI.of(ui, minecraft.player),
                Component.translatable("cines.gui.road.title")
        ));
    }

    private static UIElement buildRoot(LineSegment line) {
        UIElement root = EditorGui.panel(PANEL_WIDTH, PANEL_HEIGHT);

        // ----- 标题 -----
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.title"),
                8, 6, PANEL_WIDTH - 16, 12
        ));

        // ----- 起点 / 终点（只读） -----
        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.start"),
                8, 24, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                new Label().setText(formatPosition(line.start())),
                8 + LABEL_WIDTH, 24, PANEL_WIDTH - 16 - LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.end"),
                8, 40, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                new Label().setText(formatPosition(line.end())),
                8 + LABEL_WIDTH, 40, PANEL_WIDTH - 16 - LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));

        // ----- 宽度 -----
        TextField widthField = EditorGui.widthField(String.valueOf(line.width()));

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.width"),
                8, 60, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                widthField,
                8 + LABEL_WIDTH, 58, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));

        // ----- 颜色 -----
        TextField colorField = EditorGui.field(String.format("%08X", line.color()));
        colorField.setAnyString();

        UIElement preview = EditorGui.colorPreview(line.color());

        // 输入颜色时实时更新预览，输入不合法就保留原来的颜色
        colorField.setTextResponder(raw -> EditorGui.setPreviewColor(
                preview,
                EditorGui.parseColor(raw, line.color())
        ));

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.color"),
                8, 80, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                colorField,
                8 + LABEL_WIDTH, 78, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                preview,
                8 + LABEL_WIDTH + FIELD_WIDTH + 6, 78, 26, EditorGui.ROW_HEIGHT
        ));

        // ----- 曲率 -----
        TextField curveField = EditorGui.field(
                String.format("%.2f", RoadNetwork.curveOffset(line))
        );
        curveField.setNumbersOnlyDouble(
                -EditorGui.MAX_CURVE_OFFSET,
                EditorGui.MAX_CURVE_OFFSET
        );

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.curve"),
                8, 100, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                curveField,
                8 + LABEL_WIDTH, 98, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));

        // ----- 每方向车道数 / 车道宽度 -----
        TextField lanesField = EditorGui.field(
                String.valueOf(line.lanesPerDirection())
        );
        lanesField.setAnyString();

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.lanes"),
                8, 122, LABEL_WIDTH + 20, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                lanesField,
                8 + LABEL_WIDTH + 20, 120, FIELD_WIDTH - 20, EditorGui.ROW_HEIGHT
        ));

        TextField laneWidthField = EditorGui.field(
                String.format("%.2f", line.laneWidth())
        );
        laneWidthField.setNumbersOnlyDouble(0.5D, 16.0D);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.lane_width"),
                8, 142, LABEL_WIDTH + 20, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                laneWidthField,
                8 + LABEL_WIDTH + 20, 140, FIELD_WIDTH - 20, EditorGui.ROW_HEIGHT
        ));

        // ----- 限速（0 = 不限速，车辆按自己的速度开） -----
        TextField speedField = EditorGui.field(
                String.format("%.1f", line.speedLimit())
        );
        speedField.setNumbersOnlyDouble(0.0D, LineSegment.MAX_SPEED_LIMIT);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.speed_limit"),
                8, 162, LABEL_WIDTH + 20, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                speedField,
                8 + LABEL_WIDTH + 20, 160, FIELD_WIDTH - 20, EditorGui.ROW_HEIGHT
        ));

        // ----- 停止线距离：路口里这条路的车停在哪 -----
        TextField stopField = EditorGui.field(
                String.format("%.1f", line.stopDistance())
        );
        stopField.setNumbersOnlyDouble(LineSegment.MIN_STOP_DISTANCE, LineSegment.MAX_STOP_DISTANCE);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.stop_distance"),
                8, 182, LABEL_WIDTH + 20, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                stopField,
                8 + LABEL_WIDTH + 20, 180, FIELD_WIDTH - 20, EditorGui.ROW_HEIGHT
        ));

        // ----- 行驶方向（点击切换） -----
        boolean[] oneWay = {line.isOneWay()};

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.direction"),
                8, 182, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                EditorGui.directionButton(oneWay),
                8 + LABEL_WIDTH, 180, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));

        // ----- 可变道开关 -----
        boolean[] laneChange = {line.laneChange()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.road.lane_change", laneChange),
                8, 200, PANEL_WIDTH - 16, 16
        ));

        // ----- 按钮 -----
        root.addChild(EditorGui.at(
                EditorGui.button(
                        "cines.gui.road.save",
                        () -> save(
                                line, widthField, colorField, curveField,
                                lanesField, laneWidthField,
                                speedField, stopField, oneWay, laneChange
                        )
                ),
                8, 246, 64, 16
        ));
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.delete", () -> {
                    CinesClientRequests.removeLine(line.id());
                    close();
                }),
                78, 246, 64, 16
        ));
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.close", RoadPropertyScreen::close),
                148, 246, 64, 16
        ));

        return root;
    }

    // -------------------- 回调 --------------------

    private static void save(
            LineSegment original,
            TextField widthField,
            TextField colorField,
            TextField curveField,
            TextField lanesField,
            TextField laneWidthField,
            TextField speedField,
            TextField stopField,
            boolean[] oneWay,
            boolean[] laneChange
    ) {
        Float width = EditorGui.parseWidth(widthField.getValue());

        if (width == null) {
            return;
        }

        // 曲率输入非法就保持原来的弯曲程度
        Float offset = EditorGui.parseOffset(curveField.getValue());
        Vec3 curve = offset == null
                ? original.curve()
                : RoadNetwork.curveFor(original.start(), original.end(), offset);

        int lanes = EditorGui.parseLanesPerDirection(
                lanesField.getValue(),
                original.lanesPerDirection()
        );

        float laneWidth = EditorGui.parseLaneWidth(
                laneWidthField.getValue(),
                original.laneWidth()
        );

        // 车道数 / 车道宽度改过时，总宽按 车道数 × 车道宽 × 方向数 重算
        boolean lanesChanged = lanes != original.lanesPerDirection()
                || Math.abs(laneWidth - original.laneWidth()) > 1.0E-3F;

        if (lanesChanged) {
            int directions = oneWay[0] ? 1 : 2;

            width = lanes * laneWidth * directions;
        }

        float speedLimit = EditorGui.parseSpeedLimit(
                speedField.getValue(),
                original.speedLimit()
        );

        LineSegment updated = new LineSegment(
                original.start(),
                original.end(),
                curve,
                width,
                EditorGui.parseColor(colorField.getValue(), original.color()),
                oneWay[0]
                        ? LineSegment.Direction.ONE_WAY
                        : LineSegment.Direction.TWO_WAY,
                laneChange[0],
                original.id(),
                speedLimit,
                lanes,
                EditorGui.parseDouble(
                        stopField.getValue(),
                        original.stopDistance(),
                        LineSegment.MIN_STOP_DISTANCE,
                        LineSegment.MAX_STOP_DISTANCE
                )
        );

        CinesClientRequests.updateLine(updated);
        close();
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }

    private static String formatPosition(Vec3 position) {
        return String.format("%.1f, %.1f, %.1f", position.x, position.y, position.z);
    }
}
