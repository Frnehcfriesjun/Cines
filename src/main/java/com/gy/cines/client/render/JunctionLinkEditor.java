package com.gy.cines.client.render;

import com.gy.cines.Cines;
import com.gy.cines.client.CinesClientRequests;
import com.gy.cines.data.Junction;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * 路口走向的“划线式”编辑。
 *
 * <p>拿着路口配置器时：</p>
 * <ul>
 *     <li>左键先点一条<b>进口车道</b>的车道口（停止线上、驶向路口的那个点）→ 选中；</li>
 *     <li>再左键点另一条路的<b>出口车道</b>（驶离路口的那个点）→ 连一条走向；
 *         已经存在的走向再点一次就是删除。</li>
 *     <li>滚轮：瞄准某个来向时上下滚，一次性调这条来向所有道路的停止线距离
 *         （批量铺出来的平行车道是多条线，只改一条看起来像“停止线不动”）。</li>
 * </ul>
 *
 * <p>选中状态下鼠标指向哪，渲染器就把预览弧线从进口画到出口。</p>
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class JunctionLinkEditor {

    /** 能划到的最大距离（格） */
    private static final double REACH = 32.0D;

    /** 准星离车道口多近算选中（格） */
    private static final double PICK_RADIUS = 1.1D;

    /** 滚轮一次调多少格停止线 */
    private static final double STOP_STEP = 0.5D;

    private static CinesWorldRenderer.LaneMouth selected;
    private static CinesWorldRenderer.LaneMouth hovered;

    private JunctionLinkEditor() {
    }

    public static CinesWorldRenderer.LaneMouth selected() {
        return selected;
    }

    public static CinesWorldRenderer.LaneMouth hovered() {
        return hovered;
    }

    public static boolean isDrawing() {
        return selected != null;
    }

    public static void clear() {
        selected = null;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            hovered = null;

            if (minecraft.screen != null) {
                selected = null;
            }

            return;
        }

        if (!holdingTool(minecraft.player)) {
            hovered = null;
            selected = null;
            return;
        }

        // 没选中时高亮进口，选中后高亮出口：第一步就必须是“驶入路口的车道”
        hovered = pick(minecraft, selected == null ? Boolean.TRUE : Boolean.FALSE);
    }

    @SubscribeEvent
    public static void onClick(InputEvent.MouseButton.Post event) {
        if (event.getButton() != 0 || event.getAction() != 1) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            return;
        }

        if (!holdingTool(minecraft.player)) {
            return;
        }

        if (selected == null) {
            CinesWorldRenderer.LaneMouth target = pick(minecraft, Boolean.TRUE);

            if (target == null) {
                if (pick(minecraft, Boolean.FALSE) != null) {
                    message(minecraft.player, "cines.junction.link.need_inlet");
                }

                return;
            }

            selected = target;
            message(minecraft.player, "cines.junction.link.selected");
            return;
        }

        CinesWorldRenderer.LaneMouth target = pick(minecraft, Boolean.FALSE);

        if (target == null) {
            if (pick(minecraft, Boolean.TRUE) != null) {
                message(minecraft.player, "cines.junction.link.need_outlet");
            }

            return;
        }

        if (sameMouth(selected, target) || selected.arm() == target.arm()) {
            selected = null;
            message(minecraft.player, "cines.junction.link.cancel");
            return;
        }

        if (selected.shape() != target.shape()) {
            selected = target;
            message(minecraft.player, "cines.junction.link.selected");
            return;
        }

        toggleLink(minecraft.player, selected, target);
        selected = null;
    }

    /** 配置器左键只用来划线，不许顺带拆方块 */
    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() instanceof Player player && holdingTool(player)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            return;
        }

        if (!holdingTool(minecraft.player)) {
            return;
        }

        CinesWorldRenderer.LaneMouth target = pick(minecraft, null);

        if (target == null) {
            return;
        }

        double delta = event.getScrollDeltaY();

        if (delta == 0.0D) {
            return;
        }

        event.setCanceled(true);

        adjustStopDistance(minecraft.player, target, Math.signum(delta) * STOP_STEP);
    }

    // -------------------- 选中 / 划线 --------------------

    private static CinesWorldRenderer.LaneMouth pick(Minecraft minecraft, Boolean entering) {
        Vec3 eye = minecraft.player.getEyePosition(1.0F);
        Vec3 look = minecraft.player.getViewVector(1.0F);

        return CinesWorldRenderer.nearestLaneMouth(eye, look, REACH, PICK_RADIUS, entering);
    }

    private static boolean sameMouth(CinesWorldRenderer.LaneMouth a, CinesWorldRenderer.LaneMouth b) {
        return a.shape() == b.shape() && a.arm() == b.arm() && a.lane() == b.lane()
                && a.entering() == b.entering();
    }

    /**
     * 切换一条“进口车道 → 出口车道”的走向。
     *
     * <p>laneLinks 为空 = 全部允许，此时删除一条要先把“全部”展开成显式列表。</p>
     */
    private static void toggleLink(
            Player player,
            CinesWorldRenderer.LaneMouth from,
            CinesWorldRenderer.LaneMouth to
    ) {
        Minecraft minecraft = Minecraft.getInstance();
        Junction shapeData = from.shape().data();
        String key = shapeData.key();

        Junction current = ClientJunctionCache.get(
                minecraft.level.dimension().location(),
                key
        );

        if (current == null) {
            current = shapeData;
        }

        String link = Junction.formatLink(
                from.arm().index(),
                from.lane(),
                to.arm().index(),
                to.lane()
        );

        List<String> links = current.laneLinks().isEmpty()
                ? allLinks(from.shape())
                : new ArrayList<>(current.laneLinks());

        boolean existed = links.remove(link);

        if (!existed) {
            links.add(link);
        } else if (links.isEmpty()) {
            message(player, "cines.junction.link.keep_one");
            return;
        }

        if (links.size() > Junction.MAX_LANE_LINKS) {
            message(player, "cines.junction.link.too_many");
            return;
        }

        CinesClientRequests.updateJunction(key, current.withLaneLinks(links));
        message(player, existed ? "cines.junction.link.removed" : "cines.junction.link.added");
    }

    /** 这个路口所有“进口车道 → 出口车道”的组合 */
    private static List<String> allLinks(CinesWorldRenderer.JunctionShape shape) {
        List<String> links = new ArrayList<>();
        List<CinesWorldRenderer.ArmMark> arms = shape.arms();

        for (int from = 0; from < arms.size(); from++) {
            for (int to = 0; to < arms.size(); to++) {
                if (from == to) {
                    continue;
                }

                for (int laneA = 0; laneA < arms.get(from).lanes(); laneA++) {
                    for (int laneB = 0; laneB < arms.get(to).lanes(); laneB++) {
                        links.add(Junction.formatLink(from, laneA, to, laneB));
                    }
                }
            }
        }

        return links;
    }

    // -------------------- 停止线距离 --------------------

    private static void adjustStopDistance(
            Player player,
            CinesWorldRenderer.LaneMouth mouth,
            double delta
    ) {
        double value = mouth.arm().stopDistance() + delta;

        if (!Double.isFinite(value)) {
            return;
        }

        value = Math.max(LineSegment.MIN_STOP_DISTANCE, Math.min(LineSegment.MAX_STOP_DISTANCE, value));

        List<LineSegment> sources = mouth.arm().sources();

        if (sources.isEmpty()) {
            return;
        }

        for (LineSegment line : sources) {
            CinesClientRequests.updateLine(new LineSegment(
                    line.start(),
                    line.end(),
                    line.curve(),
                    (float) line.width(),
                    line.color(),
                    line.direction(),
                    line.laneChange(),
                    line.id(),
                    line.speedLimit(),
                    line.lanesPerDirection(),
                    value
            ));
        }

        message(player, "cines.junction.link.stop");
    }

    // -------------------- 小工具 --------------------

    private static boolean holdingTool(Player player) {
        return player.getMainHandItem().is(ModItems.JUNCTION_TOOL.get())
                || player.getOffhandItem().is(ModItems.JUNCTION_TOOL.get());
    }

    private static void message(Player player, String key) {
        player.displayClientMessage(Component.translatable(key), true);
    }
}
