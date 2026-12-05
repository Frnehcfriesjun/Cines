package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.data.LineSegment;
import com.lowdragmc.lowdraglib2.gui.holder.ModularUIScreen;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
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
 */
public final class RoadPropertyScreen {

    private static final int PANEL_WIDTH = 220;
    private static final int PANEL_HEIGHT = 132;
    private static final int LABEL_WIDTH = 34;
    private static final int FIELD_WIDTH = 84;

    private RoadPropertyScreen() {
    }

    public static void open(LineSegment line) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        UI ui = UI.of(
                buildRoot(line),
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
                new com.lowdragmc.lowdraglib2.gui.ui.elements.Label()
                        .setText(formatPosition(line.start())),
                8 + LABEL_WIDTH, 24, PANEL_WIDTH - 16 - LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.road.end"),
                8, 40, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                new com.lowdragmc.lowdraglib2.gui.ui.elements.Label()
                        .setText(formatPosition(line.end())),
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

        // ----- 按钮 -----
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.save", () -> save(line, widthField, colorField)),
                8, 104, 64, 16
        ));
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.delete", () -> {
                    CinesClientRequests.removeLine(line.id());
                    close();
                }),
                78, 104, 64, 16
        ));
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.close", RoadPropertyScreen::close),
                148, 104, 64, 16
        ));

        return root;
    }

    // -------------------- 回调 --------------------

    private static void save(LineSegment original, TextField widthField, TextField colorField) {
        Float width = EditorGui.parseWidth(widthField.getValue());

        if (width == null) {
            return;
        }

        LineSegment updated = new LineSegment(
                original.start(),
                original.end(),
                width,
                EditorGui.parseColor(colorField.getValue(), original.color()),
                original.id()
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
