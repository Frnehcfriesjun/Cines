package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.client.JunctionPlacement;
import com.gy.cines.data.Junction;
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
 * 单个路口的配置界面。
 *
 * 用路口配置器右键点一个路口时打开，可以改两组东西：
 * - 路口附属物：停止线离路口多远、斑马线开关与宽度、路口内的走向标开关；
 * - 红绿灯：这个路口有没有灯、灯的相位 / 位置 / 高度。
 *
 * 红绿灯只是路口数据里的一个可选字段，不放灯的路口同样有停止线和斑马线。
 * 保存后把整条路口数据发给服务端，服务端校验并广播，所有玩家和交通模拟都会用新数据。
 */
public final class JunctionScreen {

    private static final int PANEL_WIDTH = 250;
    private static final int PANEL_HEIGHT = 344;
    private static final int LABEL_WIDTH = 94;
    private static final int FIELD_WIDTH = 80;

    private JunctionScreen() {
    }

    public static void open(Vec3 node, Junction junction) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        UIElement panelRoot = buildRoot(node, junction);
        EditorGui.fitToScreen(panelRoot, PANEL_WIDTH, PANEL_HEIGHT);

        UI ui = UI.of(
                panelRoot,
                StylesheetManager.INSTANCE.getStylesheetSafe(StylesheetManager.MC_MERGED)
        );

        minecraft.setScreen(new ModularUIScreen(
                ModularUI.of(ui, minecraft.player),
                Component.translatable("cines.gui.junction.title")
        ));
    }

    private static UIElement buildRoot(Vec3 node, Junction junction) {
        UIElement root = EditorGui.panel(PANEL_WIDTH, PANEL_HEIGHT);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.junction.title"),
                8, 6, PANEL_WIDTH - 16, 12
        ));

        // ---------------- 路口附属物 ----------------

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.junction.furniture"),
                8, 22, PANEL_WIDTH - 16, 10
        ));

        TextField crosswalkWidth = EditorGui.doubleField(
                String.format("%.1f", junction.crosswalkWidth()),
                Junction.MIN_CROSSWALK_WIDTH,
                Junction.MAX_CROSSWALK_WIDTH
        );

        addRow(root, "cines.gui.junction.crosswalk_width", crosswalkWidth, 38);

        boolean[] crosswalk = {junction.crosswalk()};
        boolean[] junctionArrows = {junction.junctionArrows()};

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.junction.crosswalk", crosswalk),
                8, 60, PANEL_WIDTH - 16, 16
        ));

        root.addChild(EditorGui.at(
                EditorGui.toggleButton("cines.gui.junction.arrows", junctionArrows),
                8, 80, 152, 16
        ));

        // 车道 → 车道走向矩阵：允许 / 禁止某个进口车道去某个出口车道
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.links", () -> JunctionLinksScreen.open(
                        junction.withFurniture(
                                junctionArrows[0],
                                crosswalk[0],
                                junction.crosswalkWidth()
                        )
                )),
                166, 80, PANEL_WIDTH - 174, 16
        ));

        // ---------------- 红绿灯 ----------------

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.junction.signal_section"),
                8, 104, PANEL_WIDTH - 16, 10
        ));

        if (!junction.hasSignal()) {
            root.addChild(EditorGui.at(
                    EditorGui.button("cines.gui.junction.signal_add", () -> {
                        CinesClientRequests.updateJunction(
                                Junction.keyOf(node),
                                junction.withSignal(JunctionPlacement.defaultSignal(Minecraft.getInstance()))
                        );
                        reopen(node, junction.withSignal(JunctionPlacement.defaultSignal(Minecraft.getInstance())));
                    }),
                    8, 118, PANEL_WIDTH - 16, 16
            ));
        } else {
            SignalConfig signal = junction.signal();

            TextField green = EditorGui.doubleField(
                    String.format("%.1f", signal.greenSeconds()),
                    SignalConfig.MIN_GREEN,
                    SignalConfig.MAX_GREEN
            );

            TextField yellow = EditorGui.doubleField(
                    String.format("%.1f", signal.yellowSeconds()),
                    SignalConfig.MIN_YELLOW,
                    SignalConfig.MAX_YELLOW
            );

            TextField offset = EditorGui.doubleField(
                    String.format("%.1f", signal.offsetSeconds()),
                    SignalConfig.MIN_OFFSET,
                    SignalConfig.MAX_OFFSET
            );

            TextField lateral = EditorGui.doubleField(
                    String.format("%.1f", signal.lateralOffset()),
                    SignalConfig.MIN_LATERAL,
                    SignalConfig.MAX_LATERAL
            );

            TextField along = EditorGui.doubleField(
                    String.format("%.1f", signal.alongOffset()),
                    SignalConfig.MIN_ALONG,
                    SignalConfig.MAX_ALONG
            );

            TextField pole = EditorGui.doubleField(
                    String.format("%.1f", signal.poleHeight()),
                    SignalConfig.MIN_POLE_HEIGHT,
                    SignalConfig.MAX_POLE_HEIGHT
            );

            addRow(root, "cines.gui.signal.green", green, 118);
            addRow(root, "cines.gui.signal.yellow", yellow, 136);
            addRow(root, "cines.gui.signal.offset", offset, 154);
            addRow(root, "cines.gui.signal.lateral", lateral, 172);
            addRow(root, "cines.gui.signal.along", along, 190);
            addRow(root, "cines.gui.signal.pole_height", pole, 208);

            boolean[] flip = {signal.flipPhases()};

            root.addChild(EditorGui.at(
                    EditorGui.toggleButton("cines.gui.signal.flip", flip),
                    8, 230, PANEL_WIDTH - 16, 16
            ));

            root.addChild(EditorGui.at(
                    EditorGui.button("cines.gui.junction.signal_remove", () -> {
                        CinesClientRequests.updateJunction(
                                Junction.keyOf(node),
                                junction.withSignal(null)
                        );
                        reopen(node, junction.withSignal(null));
                    }),
                    8, 250, PANEL_WIDTH - 16, 16
            ));

            root.addChild(EditorGui.at(
                    EditorGui.button("cines.gui.junction.save", () -> save(
                            node, junction, crosswalkWidth, crosswalk, junctionArrows,
                            green, yellow, offset, lateral, along, pole, flip
                    )),
                    8, 272, 72, 16
            ));
        }

        if (!junction.hasSignal()) {
            root.addChild(EditorGui.at(
                    EditorGui.button("cines.gui.junction.save", () -> save(
                            node, junction, crosswalkWidth, crosswalk, junctionArrows,
                            null, null, null, null, null, null, null
                    )),
                    8, 272, 72, 16
            ));
        }

        // 恢复默认：斑马线 / 走向标回到默认值，灯保持不变
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.reset", () -> {
                    Junction reset = Junction.create(node);
                    Junction updated = junction.hasSignal()
                            ? reset.withSignal(junction.signal())
                            : reset;
                    CinesClientRequests.updateJunction(Junction.keyOf(node), updated);
                    reopen(node, updated);
                }),
                86, 272, 72, 16
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.close", JunctionScreen::close),
                164, 272, 72, 16
        ));

        // 删除整条路口数据：附属物和灯一起消失
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.remove", () -> {
                    CinesClientRequests.removeJunction(Junction.keyOf(node));
                    close();
                }),
                8, 294, PANEL_WIDTH - 16, 16
        ));

        // 交叉口（两条路相交、但没有共同节点）：拆成真正的节点路口后，
        // 两侧停止线可以分别配置，寻路与车流也能通过。
        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.split", () -> {
                    CinesClientRequests.splitJunction(node);
                    close();
                }),
                8, 316, PANEL_WIDTH - 16, 16
        ));
        return root;
    }
    private static void reopen(Vec3 node, Junction junction) {
        Minecraft.getInstance().setScreen(null);
        JunctionScreen.open(node, junction);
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
            Junction junction,
            TextField crosswalkWidth,
            boolean[] crosswalk,
            boolean[] junctionArrows,
            TextField green,
            TextField yellow,
            TextField offset,
            TextField lateral,
            TextField along,
            TextField pole,
            boolean[] flip
    ) {
        Junction updated;

        try {
            updated = junction.withFurniture(
                    junctionArrows[0],
                    crosswalk[0],
                    EditorGui.parseDouble(
                            crosswalkWidth.getValue(),
                            junction.crosswalkWidth(),
                            Junction.MIN_CROSSWALK_WIDTH,
                            Junction.MAX_CROSSWALK_WIDTH
                    )
            );

            if (junction.hasSignal()) {
                SignalConfig original = junction.signal();
                SignalConfig signal = new SignalConfig(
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
                        flip[0]
                );
                updated = updated.withSignal(signal);
            }
        } catch (IllegalArgumentException ignored) {
            return;
        }

        CinesClientRequests.updateJunction(Junction.keyOf(node), updated);
        close();
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }
}
