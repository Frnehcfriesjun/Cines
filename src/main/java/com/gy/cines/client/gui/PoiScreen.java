package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.client.Navigation;
import com.gy.cines.data.Poi;
import com.lowdragmc.lowdraglib2.gui.holder.ModularUIScreen;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.TextField;
import com.lowdragmc.lowdraglib2.gui.ui.style.StylesheetManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.UUID;

/**
 * POI 界面：新建或编辑一个节点上的 POI。
 *
 * 由 POI 工具右键打开（见 PoiPlacement）：
 * 节点上没有 POI 就是新建，已经有了就带出原来的值。
 *
 * 可编辑：
 * - 名称：显示在导航列表里的名字；
 * - 颜色：圆形图标的颜色；
 * - 类型：点击按钮在路口 / 车站 / 住宅 / 办公 / 工厂之间循环；
 * - 可导航：打开之后这个 POI 才会出现在导航列表里。
 *
 * 保存和删除都发请求给服务端，本地不直接改缓存。
 */
public final class PoiScreen {

    private static final int PANEL_WIDTH = 250;
    private static final int PANEL_HEIGHT = 190;
    private static final int LABEL_WIDTH = 64;
    private static final int FIELD_WIDTH = 100;

    /** 新 POI 的默认颜色（琥珀色） */
    private static final int DEFAULT_COLOR = 0xFFFFB300;

    /** 新 POI 的默认名称 */
    private static final String DEFAULT_LABEL = "POI";

    private PoiScreen() {
    }

    /**
     * @param position 放 POI 的节点位置；编辑已有 POI 时以 POI 自己的位置为准
     * @param existing 已有的 POI；null 表示新建
     */
    public static void open(Vec3 position, Poi existing) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        UIElement panelRoot = buildRoot(existing != null ? existing.position() : position, existing);
        EditorGui.fitToScreen(panelRoot, PANEL_WIDTH, PANEL_HEIGHT);

        UI ui = UI.of(
                panelRoot,
                StylesheetManager.INSTANCE.getStylesheetSafe(StylesheetManager.MC_MERGED)
        );

        minecraft.setScreen(new ModularUIScreen(
                ModularUI.of(ui, minecraft.player),
                Component.translatable("cines.gui.poi.title")
        ));
    }

    private static UIElement buildRoot(Vec3 position, Poi existing) {
        UIElement root = EditorGui.panel(PANEL_WIDTH, PANEL_HEIGHT);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.poi.title"),
                8, 6, PANEL_WIDTH - 16, 12
        ));

        // ----- 名称 -----
        TextField nameField = EditorGui.field(
                existing != null ? existing.label() : DEFAULT_LABEL
        );
        nameField.setAnyString();

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.poi.name"),
                8, 30, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                nameField,
                8 + LABEL_WIDTH, 28, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));

        // ----- 颜色 -----
        int initialColor = existing != null ? existing.color() : DEFAULT_COLOR;

        TextField colorField = EditorGui.field(String.format("%08X", initialColor));
        colorField.setAnyString();

        UIElement preview = EditorGui.colorPreview(initialColor);

        colorField.setTextResponder(raw -> EditorGui.setPreviewColor(
                preview,
                EditorGui.parseColor(raw, initialColor)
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

        // ----- 类型（点击循环） -----
        Poi.Type[] types = Poi.Type.values();
        int[] typeIndex = {existing != null ? existing.type().ordinal() : 0};

        Button[] typeButton = new Button[1];
        typeButton[0] = EditorGui.textButton(typeName(types[typeIndex[0]]), () -> {
            typeIndex[0] = (typeIndex[0] + 1) % types.length;
            typeButton[0].setText(typeName(types[typeIndex[0]]));
        });

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.poi.type"),
                8, 70, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                typeButton[0],
                8 + LABEL_WIDTH, 68, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));

        // ----- 居住人数（只对住宅有意义） -----
        TextField residentsField = EditorGui.field(String.valueOf(
                existing != null ? existing.residents() : Poi.defaultResidents(types[typeIndex[0]])
        ));
        residentsField.setAnyString();

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.poi.residents"),
                8, 90, LABEL_WIDTH + 20, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                residentsField,
                8 + LABEL_WIDTH + 20, 88, FIELD_WIDTH - 20, EditorGui.ROW_HEIGHT
        ));

        // 换类型时居住人数保持用户填的值，不自动改，避免把输入覆盖掉

        // ----- 可导航开关 -----
        boolean[] navigable = {existing != null && existing.navigable()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.poi.navigable", navigable),
                8, 110, FIELD_WIDTH + LABEL_WIDTH, 16
        ));

        // ----- 按钮 -----
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.save", () -> {
                    Poi poi = build(
                            position, existing, nameField, colorField,
                            types[typeIndex[0]], navigable[0], residentsField
                    );

                    if (poi == null) {
                        return;
                    }

                    if (existing != null) {
                        CinesClientRequests.updatePoi(poi);
                    } else {
                        CinesClientRequests.addPoi(poi);
                    }

                    close();
                }),
                8, 160, 54, 16
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.delete", () -> {
                    if (existing != null) {
                        CinesClientRequests.removePoi(existing.id());
                        Navigation.stop();
                    }

                    close();
                }),
                68, 160, 54, 16
        ));

        // 导航用的是界面上当前填的值，不必先保存
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.poi.navigate", () -> {
                    Poi poi = build(
                            position, existing, nameField, colorField,
                            types[typeIndex[0]], navigable[0], residentsField
                    );

                    if (poi == null) {
                        return;
                    }

                    Navigation.start(poi);
                    close();
                }),
                128, 160, 54, 16
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.close", PoiScreen::close),
                188, 160, 54, 16
        ));

        return root;
    }

    /** 由界面上的值拼一个 POI；名称为空返回 null（不保存空名字） */
    private static Poi build(
            Vec3 position,
            Poi existing,
            TextField nameField,
            TextField colorField,
            Poi.Type type,
            boolean navigable,
            TextField residentsField
    ) {
        String label = nameField.getValue().trim();

        if (label.isEmpty()) {
            return null;
        }

        int color = EditorGui.parseColor(
                colorField.getValue(),
                existing != null ? existing.color() : DEFAULT_COLOR
        );

        int defaultResidents = existing != null && existing.type() == type
                ? existing.residents()
                : Poi.defaultResidents(type);

        int residents = EditorGui.parseResidents(
                residentsField.getValue(),
                defaultResidents
        );

        return new Poi(
                position,
                type,
                label,
                color,
                existing != null ? existing.id() : UUID.randomUUID(),
                navigable,
                residents
        );
    }

    private static Component typeName(Poi.Type type) {
        return Component.translatable("cines.poi.type." + type.name().toLowerCase(Locale.ROOT));
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }
}
