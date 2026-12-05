
package com.gy.cines.client.render;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

public final class ClientDataCache {

    private static ResourceLocation currentDimension;

    private static List<LineSegment> lines = List.of();
    private static List<Poi> pois = List.of();

    private ClientDataCache() {
    }

    public static void replace(
            ResourceLocation dimension,
            List<LineSegment> newLines,
            List<Poi> newPois
    ) {
        currentDimension = dimension;
        lines = List.copyOf(newLines);
        pois = List.copyOf(newPois);
    }

    public static void clear() {
        currentDimension = null;
        lines = List.of();
        pois = List.of();
    }

    public static ResourceLocation getCurrentDimension() {
        return currentDimension;
    }

    public static List<LineSegment> getLines() {
        return lines;
    }

    public static List<Poi> getPois() {
        return pois;
    }

    public static boolean isForDimension(ResourceLocation dimension) {
        return dimension.equals(currentDimension);
    }


    public static void addLine(LineSegment line) {
        if (lines.stream().noneMatch(existing -> existing.id().equals(line.id()))) {
            var updated = new java.util.ArrayList<>(lines);
            updated.add(line);
            lines = List.copyOf(updated);
        }
    }

    public static void updateLine(LineSegment line) {
        var updated = new java.util.ArrayList<>(lines);

        for (int i = 0; i < updated.size(); i++) {
            if (updated.get(i).id().equals(line.id())) {
                updated.set(i, line);
                lines = List.copyOf(updated);
                return;
            }
        }
    }

    public static void removeLine(java.util.UUID id) {
        lines = lines.stream()
                .filter(line -> !line.id().equals(id))
                .toList();
    }

    public static void addPoi(Poi poi) {
        if (pois.stream().noneMatch(existing -> existing.id().equals(poi.id()))) {
            var updated = new java.util.ArrayList<>(pois);
            updated.add(poi);
            pois = List.copyOf(updated);
        }
    }

    public static void updatePoi(Poi poi) {
        var updated = new java.util.ArrayList<>(pois);

        for (int i = 0; i < updated.size(); i++) {
            if (updated.get(i).id().equals(poi.id())) {
                updated.set(i, poi);
                pois = List.copyOf(updated);
                return;
            }
        }
    }

    public static void removePoi(java.util.UUID id) {
        pois = pois.stream()
                .filter(poi -> !poi.id().equals(id))
                .toList();
    }

}
