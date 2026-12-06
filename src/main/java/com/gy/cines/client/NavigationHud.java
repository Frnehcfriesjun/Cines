package com.gy.cines.client;

import com.gy.cines.Cines;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

/**
 * 导航时在画面上方中间显示目标名称和沿道路的剩余距离。
 *
 * 距离来自 {@link Navigation} 每 tick 算好的值，渲染这一层只负责画，
 * 不做任何寻路或采样。按 F1 隐藏界面时一起隐藏。
 */
@EventBusSubscriber(
        modid = Cines.MODID,
        value = Dist.CLIENT
)
public final class NavigationHud {

    /** 文字颜色（白） */
    private static final int TEXT_COLOR = 0xFFFFFFFF;

    /** 底衬颜色（半透明黑） */
    private static final int BACKDROP = 0x80000000;

    private static final int TOP = 8;
    private static final int PADDING_X = 5;
    private static final int PADDING_Y = 3;

    private NavigationHud() {
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.player == null
                || minecraft.options.hideGui
                || !Navigation.isNavigating()) {
            return;
        }

        String target = Navigation.targetName();

        if (target == null) {
            return;
        }

        int remaining = (int) Math.ceil(Navigation.remainingDistance());
        Component text = Component.translatable("cines.nav.hud", target, remaining);

        GuiGraphics graphics = event.getGuiGraphics();
        Font font = minecraft.font;
        int width = font.width(text);
        int x = (graphics.guiWidth() - width) / 2;

        graphics.fill(
                x - PADDING_X,
                TOP - PADDING_Y,
                x + width + PADDING_X,
                TOP + font.lineHeight + PADDING_Y,
                BACKDROP
        );
        graphics.drawString(font, text, x, TOP, TEXT_COLOR, true);
    }
}
