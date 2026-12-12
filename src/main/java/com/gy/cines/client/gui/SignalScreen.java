package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.traffic.SignalConfig;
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
 * 单个路口的信号灯配置界面。
 *
 * 用信号灯配置器右键点一个红绿灯时打开，可以改：
 * - 相位：绿灯 / 黄灯时长、相位偏移、两组相位是否互换；
 * - 位置：灯杆的横向 / 纵向偏移和高度。
 *
 * 保存后把配置发给服务端，服务端校验并广播，所有玩家和交通模拟都会用新配置。
 */
public final class SignalScreen {

    private static final int PANEL_WIDTH = 250;
    private static final int PANEL_HEIGHT = 300;
    private static final int LABEL_WIDTH = 70;
    private static final int FIELD_WIDTH = 80;

    private SignalScreen() {
    }

    public static void open(Vec3 node, SignalConfig config) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        UI ui = UI.of(
                buildRoot(node, config),
                StylesheetManager.INSTANCE.getStylesheetSafe(StylesheetManager.MC_MERGED)
        );

        minecraft.setScreen(new ModularUIScreen(
                ModularUI.of(ui, minecraft.player),
                Component.translatable("cines.gui.signal.title")
        ));
    }

    private static UIElement buildRoot(Vec3 node, SignalConfig config) {
        UIElement root = EditorGui.panel(PANEL_WIDTH, PANEL_HEIGHT);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.signal.title"),
                8, 6, PANEL_WIDTH - 16, 12
        ));

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.signal.position"),
                8, 20, PANEL_WIDTH - 16, 10
        ));

        TextField green = EditorGui.doubleField(
                String.format("%.1f", config.greenSeconds()),
                SignalConfig.MIN_GREEN,
                SignalConfig.MAX_GREEN
        );

        TextField yellow = EditorGui.doubleField(
                String.format("%.1f", config.yellowSeconds()),
                SignalConfig.MIN_YELLOW,
                SignalConfig.MAX_YELLOW
        );

        TextField offset = EditorGui.doubleField(
                String.format("%.1f", config.offsetSeconds()),
                SignalConfig.MIN_OFFSET,
                SignalConfig.MAX_OFFSET
        );

        TextField lateral = EditorGui.doubleField(
                String.format("%.1f", config.lateralOffset()),
                SignalConfig.MIN_LATERAL,
                SignalConfig.MAX_LATERAL
        );

        TextField along = EditorGui.doubleField(
                String.format("%.1f", config.alongOffset()),
                SignalConfig.MIN_ALONG,
                SignalConfig.MAX_ALONG
        );

        TextField pole = EditorGui.doubleField(
                String.format("%.1f", config.poleHeight()),
                SignalConfig.MIN_POLE_HEIGHT,
                SignalConfig.MAX_POLE_HEIGHT
        );

        TextField stop = EditorGui.doubleField(
                String.format("%.1f", config.stopDistance()),
                SignalConfig.MIN_STOP_DISTANCE,
                SignalConfig.MAX_STOP_DISTANCE
        );

        TextField crosswalkWidth = EditorGui.doubleField(
                String.format("%.1f", config.crosswalkWidth()),
                SignalConfig.MIN_CROSSWALK_WIDTH,
                SignalConfig.MAX_CROSSWALK_WIDTH
        );

        addRow(root, "cines.gui.signal.green", green, 36);
        addRow(root, "cines.gui.signal.yellow", yellow, 56);
        addRow(root, "cines.gui.signal.offset", offset, 76);
        addRow(root, "cines.gui.signal.lateral", lateral, 96);
        addRow(root, "cines.gui.signal.along", along, 116);
        addRow(root, "cines.gui.signal.pole_height", pole, 136);
        addRow(root, "cines.gui.signal.stop_distance", stop, 156);
        addRow(root, "cines.gui.signal.crosswalk_width", crosswalkWidth, 176);

        boolean[] flip = {config.flipPhases()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.signal.flip", flip),
                8, 198, PANEL_WIDTH - 16, 16
        ));

        boolean[] junctionArrows = {config.junctionArrows()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.signal.junction_arrows", junctionArrows),
                8, 218, PANEL_WIDTH - 16, 16
        ));

        boolean[] crosswalk = {config.crosswalk()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.signal.crosswalk", crosswalk),
                8, 238, PANEL_WIDTH - 16, 16
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.signal.save", () -> save(
                        node, config, green, yellow, offset, lateral, along, pole,
                        stop, crosswalkWidth, flip, junctionArrows, crosswalk
                )),
                8, 260, 72, 16
        ));

        // 恢复默认：把相位 / 位置改回默认值，但灯还在
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.signal.reset", () -> {
                    CinesClientRequests.updateSignal(
                            SignalConfig.keyOf(node),
                            SignalConfig.DEFAULT
                    );
                    close();
                }),
                86, 260, 72, 16
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.signal.close", SignalScreen::close),
                164, 260, 72, 16
        ));

        // 移除红绿灯：把这个节点的灯整个删掉，回到普通无灯路口
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.signal.remove", () -> {
                    CinesClientRequests.removeSignal(SignalConfig.keyOf(node));
                    close();
                }),
                8, 282, PANEL_WIDTH - 16, 16
        ));

        return root;
    }

    private static void addRow(UIElement root, String key, TextField field, int y) {
        root.addChild(EditorGui.at(
                EditorGui.text(key),
                8, y + 2, LABEL_WIDTH, EditorGui.ROW_HEIGHT
        ));
        root.addChild(EditorGui.at(
                field,
                8 + LABEL_WIDTH, y, FIELD_WIDTH, EditorGui.ROW_HEIGHT
        ));
    }

    private static void save(
            Vec3 node,
            SignalConfig original,
            TextField green,
            TextField yellow,
            TextField offset,
            TextField lateral,
            TextField along,
            TextField pole,
            TextField stop,
            TextField crosswalkWidth,
            boolean[] flip,
            boolean[] junctionArrows,
            boolean[] crosswalk
    ) {
        SignalConfig updated;

        try {
            updated = new SignalConfig(
                    EditorGui.parseDouble(
                            green.getValue(),
                            original.greenSeconds(),
                            SignalConfig.MIN_GREEN,
                            SignalConfig.MAX_GREEN
                    ),
                    EditorGui.parseDouble(
                            yellow.getValue(),
                            original.yellowSeconds(),
                            SignalConfig.MIN_YELLOW,
                            SignalConfig.MAX_YELLOW
                    ),
                    EditorGui.parseDouble(
                            offset.getValue(),
                            original.offsetSeconds(),
                            SignalConfig.MIN_OFFSET,
                            SignalConfig.MAX_OFFSET
                    ),
                    EditorGui.parseDouble(
                            lateral.getValue(),
                            original.lateralOffset(),
                            SignalConfig.MIN_LATERAL,
                            SignalConfig.MAX_LATERAL
                    ),
                    EditorGui.parseDouble(
                            along.getValue(),
                            original.alongOffset(),
                            SignalConfig.MIN_ALONG,
                            SignalConfig.MAX_ALONG
                    ),
                    EditorGui.parseDouble(
                            pole.getValue(),
                            original.poleHeight(),
                            SignalConfig.MIN_POLE_HEIGHT,
                            SignalConfig.MAX_POLE_HEIGHT
                    ),
                    flip[0],
                    EditorGui.parseDouble(
                            stop.getValue(),
                            original.stopDistance(),
                            SignalConfig.MIN_STOP_DISTANCE,
                            SignalConfig.MAX_STOP_DISTANCE
                    ),
                    junctionArrows[0],
                    crosswalk[0],
                    EditorGui.parseDouble(
                            crosswalkWidth.getValue(),
                            original.crosswalkWidth(),
                            SignalConfig.MIN_CROSSWALK_WIDTH,
                            SignalConfig.MAX_CROSSWALK_WIDTH
                    )
            );
        } catch (IllegalArgumentException ignored) {
            return;
        }

        CinesClientRequests.updateSignal(SignalConfig.keyOf(node), updated);
        close();
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }
}
