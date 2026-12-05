package com.gy.cines.client.render;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@EventBusSubscriber(
        modid = "cines",
        value = Dist.CLIENT
)
public final class CinesWorldRenderer {

    private static final List<LineSegment> LINE_SEGMENTS = new ArrayList<>();
    private static final List<Poi> POIS = new ArrayList<>();

    private CinesWorldRenderer() {
    }

    public static void addLine(LineSegment line) {
        LINE_SEGMENTS.add(Objects.requireNonNull(line));
    }

    public static void removeLine(LineSegment line) {
        LINE_SEGMENTS.remove(line);
    }

    public static void addPoi(Poi poi) {
        POIS.add(Objects.requireNonNull(poi));
    }

    public static void removePoi(Poi poi) {
        POIS.remove(poi);
    }

    public static void clear() {
        LINE_SEGMENTS.clear();
        POIS.clear();
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) {
            return;
        }


        // 下一步在这里接入实际绘制逻辑
    }
}