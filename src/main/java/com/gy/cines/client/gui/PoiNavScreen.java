package com.gy.cines.client.gui;

import com.gy.cines.client.Navigation;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.Poi;
import com.lowdragmc.lowdraglib2.gui.holder.ModularUIScreen;
import com.lowdragmc.lowdraglib2.gui.ui.ModularUI;
import com.lowdragmc.lowdraglib2.gui.ui.UI;
import com.lowdragmc.lowdraglib2.gui.ui.UIElement;
import com.lowdragmc.lowdraglib2.gui.ui.style.StylesheetManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.Comparator;
import java.util.List;

/**
 * POI 导航列表（按 N 打开，见 ClientKeyMappings）。
 *
 * 列出当前维度里所有 “可导航” 的 POI，按离玩家的距离排序；
 * 点一个就会让 {@link Navigation} 算路线并在世界里高亮显示。
 *
 * 列表用分页而不是滚动条：道路编辑器是低频操作，一页 7 个已经够用，
 * 分页按钮也比自己实现滚动视图稳。
 */
public final class PoiNavScreen {

    private static final int PANEL_WIDTH = 260;
    private static final int PAGE_SIZE = 7;

    private PoiNavScreen() {
    }

    public static void open() {
        openPage(0);
    }

    private static void openPage(int page) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null) {
            return;
        }

        List<Poi> navigable = ClientDataCache.getPois().stream()
                .filter(Poi::navigable)
                .sorted(Comparator.comparingDouble(
                        poi -> poi.position().distanceToSqr(minecraft.player.position())
                ))
                .toList();

        int pages = Math.max(1, (navigable.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int current = Mth.clamp(page, 0, pages - 1);

        UI ui = UI.of(
                buildRoot(navigable, current, pages, minecraft),
                StylesheetManager.INSTANCE.getStylesheetSafe(StylesheetManager.MC_MERGED)
        );

        minecraft.setScreen(new ModularUIScreen(
                ModularUI.of(ui, minecraft.player),
                Component.translatable("cines.gui.nav.title")
        ));
    }

    private static UIElement buildRoot(
            List<Poi> navigable,
            int page,
            int pages,
            Minecraft minecraft
    ) {
        List<Poi> visible = navigable.subList(
                page * PAGE_SIZE,
                Math.min(navigable.size(), (page + 1) * PAGE_SIZE)
        );

        int rows = Math.max(1, visible.size());
        int bottom = 24 + rows * 18 + 4;

        UIElement root = EditorGui.panel(PANEL_WIDTH, bottom + 22);

        root.addChild(EditorGui.at(
                EditorGui.text("cines.gui.nav.title"),
                8, 6, PANEL_WIDTH - 16, 12
        ));

        if (navigable.isEmpty()) {
            root.addChild(EditorGui.at(
                    EditorGui.text("cines.gui.nav.empty"),
                    8, 24, PANEL_WIDTH - 16, 12
            ));
        }

        for (int i = 0; i < visible.size(); i++) {
            Poi poi = visible.get(i);
            double distance = minecraft.player == null
                    ? 0.0D
                    : poi.position().distanceTo(minecraft.player.position());

            Component label = Component.literal(
                    poi.label() + "   " + Math.round(distance) + "m"
            );

            root.addChild(EditorGui.at(
                    EditorGui.textButton(label, () -> {
                        Navigation.start(poi);
                        close();
                    }),
                    8, 24 + i * 18, PANEL_WIDTH - 16, 16
            ));
        }

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.nav.stop", () -> {
                    Navigation.stop();
                    close();
                }),
                8, bottom, 80, 16
        ));

        root.addChild(EditorGui.at(
                EditorGui.button("cines.gui.road.close", PoiNavScreen::close),
                94, bottom, 60, 16
        ));

        if (pages > 1) {
            root.addChild(EditorGui.at(
                    EditorGui.button("cines.gui.nav.prev", () -> openPage(page - 1)),
                    160, bottom, 44, 16
            ));
            root.addChild(EditorGui.at(
                    EditorGui.button("cines.gui.nav.next", () -> openPage(page + 1)),
                    208, bottom, 44, 16
            ));
        }

        return root;
    }

    private static void close() {
        Minecraft.getInstance().setScreen(null);
    }
}
