package com.gy.cines.client.gui;

import com.gy.cines.data.Poi;
import com.gy.cines.server.data.DataValidator;
import com.gy.cines.util.RoadUtil;
import com.lowdragmc.lowdraglib2.gui.texture.ColorRectTexture;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.style.LayoutStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.appliedenergistics.yoga.YogaPositionType;

/**
 * 两个编辑界面共用的 LDLib2 小工具。
 *
 * 布局统一用绝对定位（左上角为 0,0，单位是 GUI 像素），
 * 这样不用理解 flex 布局也能直接看出每个控件在哪。
 */
public final class EditorGui {

    public static final int COLOR_PANEL = 0xF0181818;
    public static final int COLOR_FIELD = 0xFF2E2E2E;
    public static final int COLOR_BUTTON = 0xFF3C3C3C;
    public static final int ROW_HEIGHT = 14;

    /** 曲率偏移输入允许的最大绝对值（方块） */
    public static final double MAX_CURVE_OFFSET = 512.0D;

    private EditorGui() {
    }

    /** 面板根节点：固定大小 + 深色背景 */
    public static UIElement panel(int width, int height) {
        UIElement root = new UIElement();

        root.layout(layout -> layout
                .width(width)
                .height(height)
        );
        root.style(style -> style.background(new ColorRectTexture(COLOR_PANEL)));

        return root;
    }

    /**
     * 面板比窗口还大时整体缩小（以面板中心为轴），
     * 这样把游戏窗口拉小 / GUI 缩放调大时界面也能完整看到，而不是被裁掉。
     */
    public static void fitToScreen(UIElement root, int width, int height) {
        fitToScreen(root, width, height, 0.0F);
    }

    /**
     * 把面板摆到屏幕右半边：面板中心从 50% 挪到 75% 处，
     * 同时照旧在窗口太小时整体缩小。
     */
    public static void fitToScreenRight(UIElement root, int width, int height) {
        Minecraft minecraft = Minecraft.getInstance();

        int guiWidth = Math.max(64, minecraft.getWindow().getGuiScaledWidth());
        fitToScreen(root, width, height, guiWidth * 0.25F);
    }

    public static void fitToScreen(
            UIElement root, int width, int height, float shiftX
    ) {
        Minecraft minecraft = Minecraft.getInstance();

        int availableWidth = Math.max(64, minecraft.getWindow().getGuiScaledWidth() - 8);
        int availableHeight = Math.max(64, minecraft.getWindow().getGuiScaledHeight() - 8);

        float scale = (float) Math.min(1.0D, Math.min(
                availableWidth / (double) width,
                availableHeight / (double) height
        ));

        float applied = scale;

        if (scale >= 0.999F && shiftX == 0.0F) {
            return;
        }

        root.transform(transform -> transform
                .pivot(width / 2.0F, height / 2.0F)
                .translate(shiftX, 0.0F)
                .scale(applied));
    }

    /** 绝对定位到面板内的 (x, y) */
    public static <T extends UIElement> T at(T element, int x, int y, int width, int height) {
        element.layout((LayoutStyle layout) -> layout
                .positionType(YogaPositionType.ABSOLUTE)
                .left(x)
                .top(y)
                .width(width)
                .height(height)
        );

        return element;
    }

    public static TextElement text(String translationKey) {
        return new Label().setText(Component.translatable(translationKey));
    }

    /** 带深色背景的输入框 */
    public static TextField field(String value) {
        TextField field = new TextField();

        field.setValue(value);
        field.style(style -> style.background(new ColorRectTexture(COLOR_FIELD)));

        return field;
    }

    /** 宽度输入框：只允许输入 DataValidator 范围内的浮点数 */
    public static TextField widthField(String value) {
        TextField field = field(value);

        field.setNumbersOnlyDouble(DataValidator.MIN_WIDTH, DataValidator.MAX_WIDTH);

        return field;
    }

    /** 浮点数输入框：只允许输入 [min, max] 范围内的数字（信号灯配置用） */
    public static TextField doubleField(String value, double min, double max) {
        TextField field = field(value);

        field.setNumbersOnlyDouble(min, max);

        return field;
    }

    /** 读取浮点数，非法或越界时返回 fallback */
    public static double parseDouble(String raw, double fallback, double min, double max) {
        try {
            double value = Double.parseDouble(raw.trim());

            if (!Double.isFinite(value) || value < min || value > max) {
                return fallback;
            }

            return value;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static Button button(String translationKey, Runnable action) {
        return textButton(Component.translatable(translationKey), action);
    }

    /** 自定义文字的按钮（例如列表里的 POI 名称） */
    public static Button textButton(Component text, Runnable action) {
        Button button = new Button();

        button.setText(text);
        button.style(style -> style.background(new ColorRectTexture(COLOR_BUTTON)));
        button.setOnClick(event -> action.run());

        return button;
    }

    /**
     * 开关按钮：点一下把 state[0] 取反，按钮文字同步变成 “开 / 关”。
     *
     * 用数组而不是 boolean，是因为点击回调是 lambda，需要能改到外部的值。
     */
    public static Button toggleButton(boolean[] state) {
        return toggleButton("cines.gui.settings.centerline", state);
    }

    /**
     * 通用开关按钮：点一下取反，文字是 “<翻译键>: 开 / 关”。
     */
    public static Button toggleButton(String translationKey, boolean[] state) {
        return toggleButton(translationKey, state, ignored -> { });
    }

    /** 带回调的开关按钮：切换后立刻把新值交给调用方（例如即时生效的显示开关） */
    public static Button toggleButton(
            String translationKey,
            boolean[] state,
            java.util.function.Consumer<Boolean> onChange
    ) {
        Button button = new Button();

        button.style(style -> style.background(new ColorRectTexture(COLOR_BUTTON)));
        setToggleText(button, translationKey, state[0]);
        button.setOnClick(event -> {
            state[0] = !state[0];
            setToggleText(button, translationKey, state[0]);
            onChange.accept(state[0]);
        });

        return button;
    }

    /**
     * 行驶方向按钮：点一下在单向 / 双向之间切换，文字同步更新。
     *
     * 和开关一样用数组传值，因为点击回调是 lambda，需要能改到外部的状态。
     */
    public static Button directionButton(boolean[] oneWay) {
        Button button = new Button();

        button.style(style -> style.background(new ColorRectTexture(COLOR_BUTTON)));
        setDirectionText(button, oneWay[0]);
        button.setOnClick(event -> {
            oneWay[0] = !oneWay[0];
            setDirectionText(button, oneWay[0]);
        });

        return button;
    }

    private static void setDirectionText(Button button, boolean oneWay) {
        button.setText(
                Component.translatable("cines.gui.road.direction")
                        .append(Component.literal(": "))
                        .append(Component.translatable(
                                oneWay
                                        ? "cines.gui.road.one_way"
                                        : "cines.gui.road.two_way"
                        ))
        );
    }

    private static void setToggleText(Button button, String translationKey, boolean value) {
        button.setText(
                Component.translatable(translationKey)
                        .append(Component.literal(": "))
                        .append(Component.translatable(
                                value ? "cines.gui.toggle.on" : "cines.gui.toggle.off"
                        ))
        );
    }

    /** 颜色小方块预览 */
    public static UIElement colorPreview(int color) {
        UIElement preview = new UIElement();

        preview.style(style -> style.background(new ColorRectTexture(color)));

        return preview;
    }

    public static void setPreviewColor(UIElement preview, int color) {
        preview.style(style -> style.background(new ColorRectTexture(color)));
    }

    // -------------------- 文本解析 --------------------

    /** 曲率偏移：允许正负，解析失败返回 null */
    public static Float parseOffset(String raw) {
        try {
            float offset = Float.parseFloat(raw.trim());

            if (!Float.isFinite(offset) || Math.abs(offset) > MAX_CURVE_OFFSET) {
                return null;
            }

            return offset;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * 每侧车道数：0 ~ {@link RoadUtil#MAX_LANES_PER_SIDE} 的整数。
     * 输入非法（不是整数 / 超范围）时返回 fallback，也就是保留原来的设置。
     */
    public static int parseLanes(String raw, int fallback) {
        try {
            int lanes = Integer.parseInt(raw.trim());

            if (lanes < 0 || lanes > RoadUtil.MAX_LANES_PER_SIDE) {
                return fallback;
            }

            return lanes;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 预计居住人数：0 ~ {@link Poi#MAX_RESIDENTS} 的整数。
     * 输入非法时返回 fallback，也就是保留原来的值。
     */
    public static int parseResidents(String raw, int fallback) {
        try {
            int residents = Integer.parseInt(raw.trim());

            if (residents < 0 || residents > Poi.MAX_RESIDENTS) {
                return fallback;
            }

            return residents;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 每个方向的车道数：1 ~ {@link com.gy.cines.data.LineSegment#MAX_LANES_PER_DIRECTION}，
     * 非法时返回 fallback。
     */
    public static int parseLanesPerDirection(String raw, int fallback) {
        try {
            int lanes = Integer.parseInt(raw.trim());

            if (lanes < 1
                    || lanes > com.gy.cines.data.LineSegment.MAX_LANES_PER_DIRECTION) {
                return fallback;
            }

            return lanes;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /** 车道宽度：0.5 ~ 16 格，非法时返回 fallback */
    public static float parseLaneWidth(String raw, float fallback) {
        try {
            float value = Float.parseFloat(raw.trim());

            if (!Float.isFinite(value) || value < 0.5F || value > 16.0F) {
                return fallback;
            }

            return value;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 道路限速：0 ~ {@link com.gy.cines.data.LineSegment#MAX_SPEED_LIMIT} 的浮点数，
     * 非法时返回 fallback（保留原来的限速）。
     */
    public static float parseSpeedLimit(String raw, float fallback) {
        try {
            float value = Float.parseFloat(raw.trim());

            if (!Float.isFinite(value)
                    || value < 0.0F
                    || value > com.gy.cines.data.LineSegment.MAX_SPEED_LIMIT) {
                return fallback;
            }

            return value;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /** @return 合法宽度，非法时返回 null */
    public static Float parseWidth(String raw) {        try {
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
    public static int parseColor(String raw, int fallback) {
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
}
