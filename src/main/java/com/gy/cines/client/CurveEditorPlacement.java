package com.gy.cines.client;

import com.gy.cines.Cines;
import com.gy.cines.client.render.CinesWorldRenderer;
import com.gy.cines.client.render.ClientDataCache;
import com.gy.cines.data.LineSegment;
import com.gy.cines.item.ModItems;
import com.gy.cines.util.RoadPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.List;

/**
 * 曲线编辑器（客户端）。
 *
 * 用法：手持曲线编辑器，右键对准一条道路按住，拖到想要的控制点位置，松开右键生效。
 *
 * 为什么用 “对准道路开始拖” 而不是 “先选中、再单独设点”？
 * 这样一次拖拽就能同时回答 “改哪条路” 和 “控制点放哪”，不用记两个步骤，
 * 也不需要在两次操作之间保存选中状态（换维度、重连时更容易残留脏状态）。
 *
 * 拖拽中原点不动：路的两端永远是原来那两个节点，只改中间的控制点，
 * 所以路口不会被扯开。真正落库时仍然发 updateLine 给服务端校验。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class CurveEditorPlacement {

    /** 和道路管理器一致的最远拾取距离（方块） */
    private static final double PICK_DISTANCE = 32.0D;

    /** 控制点手柄的粗细（格），只是为了让手柄看得见 */
    private static final float HANDLE_WIDTH = 0.08F;

    /** 控制点离中点小于这个距离就不画手柄（直线没有手柄可画） */
    private static final double HANDLE_MIN_LENGTH_SQR = 1.0E-4D;

    private static LineSegment selected;
    private static Vec3 control;
    private static boolean editing;

    private CurveEditorPlacement() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tick(Minecraft.getInstance());
    }

    private static void tick(Minecraft minecraft) {
        if (minecraft.player == null
                || minecraft.level == null
                || minecraft.screen != null
                || !isHoldingEditor(minecraft.player)) {
            reset();
            return;
        }

        if (!editing) {
            // 按下右键的那一帧才开始：先把准星指着的道路记下来
            if (minecraft.options.keyUse.isDown()) {
                begin(minecraft);
            }
            return;
        }

        if (!minecraft.options.keyUse.isDown()) {
            commit();
            reset();
            return;
        }

        // 控制点跟着准星走；不吸附，想放哪就放哪
        Vec3 target = RoadPlacement.targetPoint(minecraft, 0.0D);

        if (target != null) {
            control = target;
            updatePreview();
        }
    }

    /** 开始编辑：必须真的点到一条道路，点空什么都不做 */
    private static void begin(Minecraft minecraft) {
        if (minecraft.player == null) {
            return;
        }

        LineSegment line = RoadPicker.pick(
                minecraft.player.getEyePosition(),
                minecraft.player.getViewVector(1.0F),
                PICK_DISTANCE,
                ClientDataCache.getLines()
        );

        if (line == null) {
            return;
        }

        selected = line;
        control = line.curve();
        editing = true;
        updatePreview();
    }

    /** 松开右键：控制点真的变了才发请求 */
    private static void commit() {
        if (selected == null || control == null) {
            return;
        }

        if (control.distanceToSqr(selected.curve()) < HANDLE_MIN_LENGTH_SQR) {
            return;
        }

        CinesClientRequests.updateLine(new LineSegment(
                selected.start(),
                selected.end(),
                control,
                selected.width(),
                selected.color(),
                selected.direction(),
                selected.laneChange(),
                selected.id()
        ));
    }

    private static void updatePreview() {
        if (selected == null || control == null) {
            return;
        }

        LineSegment road = new LineSegment(
                selected.start(),
                selected.end(),
                control,
                selected.width(),
                selected.color(),
                selected.direction(),
                selected.laneChange(),
                selected.id()
        );

        if (selected.midpoint().distanceToSqr(control) < HANDLE_MIN_LENGTH_SQR) {
            CinesWorldRenderer.setEditorPreview(List.of(road));
            return;
        }

        // 第二条是一个很细的 “手柄”：从道路中点连到控制点
        LineSegment handle = LineSegment.straight(
                selected.midpoint(),
                control,
                HANDLE_WIDTH,
                selected.color(),
                selected.id()
        );

        CinesWorldRenderer.setEditorPreview(List.of(road, handle));
    }

    private static void reset() {
        if (editing) {
            CinesWorldRenderer.clearEditorPreview();
        }

        editing = false;
        selected = null;
        control = null;
    }

    private static boolean isHoldingEditor(Player player) {
        return player.getMainHandItem().is(ModItems.CURVE_EDITOR.get())
                || player.getOffhandItem().is(ModItems.CURVE_EDITOR.get());
    }
}
