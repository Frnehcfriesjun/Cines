package com.gy.cines.client.gui;

import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.Junction;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.RoadJunctions;
import com.lowdragmc.lowdraglib2.gui.holder.ModularUIScreen;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Button;
import com.lowdragmc.lowdraglib2.gui.ui.elements.Label;
import com.lowdragmc.lowdraglib2.gui.ui.style.StylesheetManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 路口“车道 → 车道”走向矩阵。
 *
 * <p>行是每条进口车道，列是每条出口车道；点一下切换“这条进口车道能不能走那条出口车道”。
 * 保存后写回 {@link Junction#laneLinks()}，路口里的走向弧线和服务端交通模拟都按它走。</p>
 *
 * <p>矩阵左侧的行标签和上方的列标签形如 {@code 来向:车道}，来向下标就是路口来向的顺序。
 * 行 / 列都最多显示 8 个，超出的部分不会画在界面上（实际允许的组合仍然按完整矩阵存）。</p>
 */
public final class JunctionLinksScreen {

    private static final int MAX_ROWS = 8;
    private static final int MAX_COLUMNS = 8;

    private static final int LABEL_WIDTH = 108;
    private static final int CELL_WIDTH = 38;
    private static final int CELL_HEIGHT = 18;
    private static final int HEADER_HEIGHT = 18;
    private static final int PADDING = 8;

    private JunctionLinksScreen() {
    }

    public static void open(Junction junction) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        List<RoadJunctions.Arm> arms = armsOf(junction);

        if (arms.isEmpty()) {
            return;
        }

        List<LaneSlot> rows = slots(arms, MAX_ROWS);
        List<LaneSlot> columns = slots(arms, MAX_COLUMNS);

        int width = LABEL_WIDTH + columns.size() * CELL_WIDTH + PADDING * 2;
        int height = PADDING * 2 + HEADER_HEIGHT + rows.size() * (CELL_HEIGHT + 2) + 40;

        UIElement root = EditorGui.panel(width, height);
        EditorGui.fitToScreen(root, width, height);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.junction.links_title"),
                PADDING, PADDING, width - PADDING * 2, 10
        ));

        int gridTop = PADDING + 14;
        int gridLeft = PADDING + LABEL_WIDTH;

        // 列标签：出口车道
        for (int column = 0; column < columns.size(); column++) {
            LaneSlot slot = columns.get(column);

            root.addChild(EditorGui.at(
                    label(slot.label()),
                    gridLeft + column * CELL_WIDTH, gridTop,
                    CELL_WIDTH, HEADER_HEIGHT
            ));
        }

        boolean[][] allowed = new boolean[rows.size()][columns.size()];

        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            final int row = rowIndex;
            LaneSlot from = rows.get(row);

            root.addChild(EditorGui.at(
                    label(from.label()),
                    PADDING, gridTop + HEADER_HEIGHT + row * (CELL_HEIGHT + 2),
                    LABEL_WIDTH, CELL_HEIGHT
            ));

            for (int columnIndex = 0; columnIndex < columns.size(); columnIndex++) {
                final int column = columnIndex;
                LaneSlot to = columns.get(column);
                boolean sameArm = from.armIndex() == to.armIndex();
                boolean initial = sameArm
                        ? false
                        : junction.isLinkAllowed(from.armIndex(), from.lane(), to.armIndex(), to.lane());

                allowed[row][column] = initial;

                Button cell = EditorGui.textButton(
                        Component.literal(initial ? "●" : "·"),
                        () -> {
                        }
                );

                cell.setOnClick(event -> {
                    allowed[row][column] = !allowed[row][column];
                    cell.setText(Component.literal(allowed[row][column] ? "●" : "·"));
                });

                root.addChild(EditorGui.at(
                        cell,
                        gridLeft + column * CELL_WIDTH,
                        gridTop + HEADER_HEIGHT + row * (CELL_HEIGHT + 2),
                        CELL_WIDTH - 2, CELL_HEIGHT
                ));
            }
        }

        int buttonY = height - 30;

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.links_save", () -> {
                    List<String> links = new ArrayList<>();
                    boolean anyDisabled = false;

                    for (int row = 0; row < rows.size(); row++) {
                        for (int column = 0; column < columns.size(); column++) {
                            LaneSlot from = rows.get(row);
                            LaneSlot to = columns.get(column);

                            // 同一条路自己的车道之间本来就要过滤，不算“被关掉”
                            if (from.armIndex() != to.armIndex() && !allowed[row][column]) {
                                anyDisabled = true;
                            }

                            if (!allowed[row][column]) {
                                continue;
                            }

                            links.add(Junction.formatLink(
                                    from.armIndex(), from.lane(), to.armIndex(), to.lane()
                            ));
                        }
                    }

                    // 全部允许时存空表，老路口和“从未配置过”的行为一致
                    Junction updated = junction.withLaneLinks(
                            anyDisabled ? links : List.of()
                    );
                    CinesClientRequests.updateJunction(Junction.keyOf(junction.position()), updated);
                    Minecraft.getInstance().setScreen(null);
                }),
                PADDING, buttonY, 96, 18
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.links_allow_all", () -> {
                    Junction updated = junction.withLaneLinks(List.of());
                    CinesClientRequests.updateJunction(Junction.keyOf(junction.position()), updated);
                    Minecraft.getInstance().setScreen(null);
                }),
                PADDING + 104, buttonY, 96, 18
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.junction.close", () -> Minecraft.getInstance().setScreen(null)),
                width - PADDING - 76, buttonY, 76, 18
        ));

        UI ui = UI.of(
                root,
                StylesheetManager.INSTANCE.getStylesheetSafe(StylesheetManager.MC_MERGED)
        );

        minecraft.setScreen(new ModularUIScreen(
                ModularUI.of(ui, minecraft.player),
                Component.translatable("cines.gui.junction.links_title")
        ));
    }

    private static Label label(String text) {
        Label label = new Label();
        label.setText(Component.literal(text));

        return label;
    }

    /** 一条“来向 + 车道”的下标 */
    private record LaneSlot(int armIndex, int lane) {

        String label() {
            return (armIndex + 1) + ":" + (lane + 1);
        }
    }

    private static List<LaneSlot> slots(List<RoadJunctions.Arm> arms, int limit) {
        List<LaneSlot> slots = new ArrayList<>();

        for (int arm = 0; arm < arms.size() && slots.size() < limit; arm++) {
            int lanes = Math.max(1, Math.min(16, arms.get(arm).lanesPerDirection()));

            for (int lane = 0; lane < lanes && slots.size() < limit; lane++) {
                slots.add(new LaneSlot(arm, lane));
            }
        }

        return slots;
    }

    /** 从当前道路网络重新推出这个路口的来向；算不出来就返回空表 */
    private static List<RoadJunctions.Arm> armsOf(Junction junction) {
        List<LineSegment> lines = ClientDataCache.getLines();

        for (RoadJunctions.Junction found : RoadJunctions.find(lines)) {
            if (found.position().distanceToSqr(junction.position()) < 0.25D) {
                return found.arms();
            }
        }

        return List.of();
    }
}
