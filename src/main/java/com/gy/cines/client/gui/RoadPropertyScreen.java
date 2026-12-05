package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.data.LineSegment;
import com.gy.cines.server.data.DataValidator;
import com.lowdragmc.lowdraglib2.gui.holder.ModularUIScreen;
import com.lowdragmc.lowdraglib2.gui.texture.ColorRectTexture;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.style.LayoutStyle;
import com.lowdragmc.lowdraglib2.gui.ui.style.StylesheetManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.appliedenergistics.yoga.YogaPositionType;

/**
 * 道路属性面板（LDLib2）。
 *
 * 左键点中一条道路时打开（见 ClientRoadInteractions）。
 * 面板只负责 “编辑 + 发请求”，自己不修改数据：
 * 点保存 / 删除后调用 CinesClientRequests，服务端校验通过才会真正改，
 * 改完服务端广播回来，ClientDataCache 更新，面板里的数据也会跟着变。
 *
 * 布局用的是绝对定位，坐标都写死在面板内部，
 * 这样不用理解 flex 布局也能看懂每个控件在哪。
 */
public final class RoadPropertyScreen {

    private static final int PANEL_WIDTH = 220;
    private static final int PANEL_HEIGHT = 132;
    private static final int LABEL_WIDTH = 34;
    private static final int FIELD_WIDTH = 84;
    private static final int ROW_HEIGHT = 14;

    private static final int COLOR_PANEL = 0xF0181818;
    private static final int COLOR_FIELD = 0xFF2E2E2E;
    private static final int COLOR_BUTTON = 0xFF3C3C3C;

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

        ModularUI modularUI = ModularUI.of(ui, minecraft.player);

        minecraft.setScreen(new ModularUIScreen(
                modularUI,
                Component.translatable("cines.gui.road.title")
        ));
    }

    private static UIElement buildRoot(LineSegment line) {
        UIElement root = new UIElement();

        root.layout(layout -> layout
                .width(PANEL_WIDTH)
                .height(PANEL_HEIGHT)
        );
        root.style(style -> style.background(new ColorRectTexture(COLOR_PANEL)));

        // ----- 标题 -----
        root.addChild(at(
                new Label().setText(Component.translatable("cines.gui.road.title")),
                8, 6, PANEL_WIDTH - 16, 12
        ));

        // ----- 起点 / 终点（只读） -----
        root.addChild(at(text("cines.gui.road.start"), 8, 24, LABEL_WIDTH, ROW_HEIGHT));
        root.addChild(at(
                new Label().setText(formatPosition(line.start())),
                8 + LABEL_WIDTH, 24, PANEL_WIDTH - 16 - LABEL_WIDTH, ROW_HEIGHT
        ));

        root.addChild(at(text("cines.gui.road.end"), 8, 40, LABEL_WIDTH, ROW_HEIGHT));
        root.addChild(at(
                new Label().setText(formatPosition(line.end())),
                8 + LABEL_WIDTH, 40, PANEL_WIDTH - 16 - LABEL_WIDTH, ROW_HEIGHT
        ));

        // ----- 宽度 -----
        TextField widthField = new TextField();
        widthField.setValue(String.valueOf(line.width()));
        widthField.setNumbersOnlyDouble(DataValidator.MIN_WIDTH, DataValidator.MAX_WIDTH);

        root.addChild(at(text("cines.gui.road.width"), 8, 60, LABEL_WIDTH, ROW_HEIGHT));
        root.addChild(at(styleField(widthField), 8 + LABEL_WIDTH, 58, FIELD_WIDTH, ROW_HEIGHT));

        // ----- 颜色 -----
        TextField colorField = new TextField();
        colorField.setValue(String.format("%08X", line.color()));
        colorField.setAnyString();

        UIElement colorPreview = new UIElement();
        colorPreview.style(style -> style.background(new ColorRectTexture(line.color())));

        // 输入颜色时实时更新预览，输入不合法就保留原来的颜色
        colorField.setTextResponder(raw -> colorPreview.style(style -> style.background(
                new ColorRectTexture(parseColor(raw, line.color()))
        )));

        root.addChild(at(text("cines.gui.road.color"), 8, 80, LABEL_WIDTH, ROW_HEIGHT));
        root.addChild(at(styleField(colorField), 8 + LABEL_WIDTH, 78, FIELD_WIDTH, ROW_HEIGHT));
        root.addChild(at(colorPreview, 8 + LABEL_WIDTH + FIELD_WIDTH + 6, 78, 26, ROW_HEIGHT));

        // ----- 按钮 -----
        root.addChild(at(button("cines.gui.road.save", () -> save(line, widthField, colorField)), 8, 104, 64, 16));
        root.addChild(at(button("cines.gui.road.delete", () -> {
            CinesClientRequests.removeLine(line.id());
            close();
        }), 78, 104, 64, 16));
        root.addChild(at(button("cines.gui.road.close", RoadPropertyScreen::close), 148, 104, 64, 16));

        return root;
    }

    // -------------------- 回调 --------------------

    private static void save(LineSegment original, TextField widthField, TextField colorField) {
        Float width = parseWidth(widthField.getValue());
        if (width == null) {
            return;
        }

        LineSegment updated = new LineSegment(
                original.start(),
                original.end(),
                width,
                parseColor(colorField.getValue(), original.color()),
                original.id()
        );

        CinesClientRequests.updateLine(updated);
        close();
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }

    // -------------------- 解析 --------------------

    private static Float parseWidth(String raw) {
        try {
            float width = Float.parseFloat(raw.trim());
            if (!Float.isFinite(width)
                    || width < DataValidator.MIN_WIDTH
                    || width > DataValidator.MAX_WIDTH) {
                return null;
            }
            return width;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 支持 "FF808080" 和 "808080" 两种写法；解析失败返回 fallback */
    private static int parseColor(String raw, int fallback) {
        String text = raw.trim();

        if (text.startsWith("#")) {
            text = text.substring(1);
        }

        try {
            if (text.length() == 8) {
                return (int) Long.parseLong(text, 16);
            }
            if (text.length() == 6) {
                return 0xFF000000 | (int) Long.parseLong(text, 16);
            }
        } catch (NumberFormatException ignored) {
            // 落到 fallback
        }

        return fallback;
    }

    // -------------------- 控件工具 --------------------

    private static TextElement text(String translationKey) {
        return new Label().setText(Component.translatable(translationKey));
    }

    private static TextField styleField(TextField field) {
        field.style(style -> style.background(new ColorRectTexture(COLOR_FIELD)));
        return field;
    }

    private static Button button(String translationKey, Runnable action) {
        Button button = new Button();
        button.setText(Component.translatable(translationKey));
        button.style(style -> style.background(new ColorRectTexture(COLOR_BUTTON)));
        button.setOnClick(event -> action.run());
        return button;
    }

    private static <T extends UIElement> T at(T element, int x, int y, int width, int height) {
        element.layout((LayoutStyle layout) -> layout
                .positionType(YogaPositionType.ABSOLUTE)
                .left(x)
                .top(y)
                .width(width)
                .height(height)
        );
        return element;
    }

    private static String formatPosition(net.minecraft.world.phys.Vec3 position) {
        return String.format("%.1f, %.1f, %.1f", position.x, position.y, position.z);
    }
}
