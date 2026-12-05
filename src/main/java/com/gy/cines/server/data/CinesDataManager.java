
package com.gy.cines.server.data;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import com.gy.cines.network.handler.ServerSyncHandler;
import com.gy.cines.network.payload.DataUpdatePayload;
import java.util.UUID;



import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class CinesDataManager extends SavedData {

    private static final String DATA_NAME = "cines_data";

    public static final Factory<CinesDataManager> FACTORY =
            new Factory<>(
                    CinesDataManager::new,
                    CinesDataManager::load,
                    null
            );

    private final Map<UUID, LineSegment> lines = new LinkedHashMap<>();
    private final Map<UUID, Poi> pois = new LinkedHashMap<>();

    public CinesDataManager() {
    }

    // 获取当前维度的数据管理器
    public static CinesDataManager get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    // -------------------- LineSegment --------------------

    public boolean addLine(ServerLevel level,LineSegment line) {
        if (lines.containsKey(line.id())) {
            return false;
        }

        lines.put(line.id(), line);
        setDirty();
        ServerSyncHandler.broadcastLine(
                level,
                DataUpdatePayload.Operation.ADD,
                line.id(),
                line
        );
        return true;
    }

    public boolean removeLine(ServerLevel level,UUID id) {
        if (lines.remove(id) == null) {
            return false;
        }

        setDirty();
        ServerSyncHandler.broadcastLine(
                level,
                DataUpdatePayload.Operation.REMOVE,
                id,
                null
        );
        return true;
    }

    public boolean updateLine(ServerLevel level,LineSegment line) {
        if (!lines.containsKey(line.id())) {
            return false;
        }

        lines.put(line.id(), line);
        setDirty();
        ServerSyncHandler.broadcastLine(
                level,
                DataUpdatePayload.Operation.UPDATE,
                line.id(),
                line
        );
        return true;
    }

    public List<LineSegment> getLines() {
        return List.copyOf(lines.values());
    }

    // -------------------- Poi --------------------

    public boolean addPoi(ServerLevel level,Poi poi) {
        if (pois.containsKey(poi.id())) {
            return false;
        }

        pois.put(poi.id(), poi);
        setDirty();
        ServerSyncHandler.broadcastPoi(
                level,
                DataUpdatePayload.Operation.ADD,
                poi.id(),
                poi
        );
        return true;
    }

    public boolean removePoi(ServerLevel level,UUID id) {
        if (pois.remove(id) == null) {
            return false;
        }

        setDirty();
        ServerSyncHandler.broadcastPoi(
                level,
                DataUpdatePayload.Operation.REMOVE,
                id,
                null
        );
        return true;
    }

    public boolean updatePoi(ServerLevel level,Poi poi) {
        if (!pois.containsKey(poi.id())) {
            return false;
        }

        pois.put(poi.id(), poi);
        setDirty();
        ServerSyncHandler.broadcastPoi(
                level,
                DataUpdatePayload.Operation.UPDATE,
                poi.id(),
                poi
        );
        return true;
    }

    public List<Poi> getPois() {
        return List.copyOf(pois.values());
    }

    // -------------------- 序列化 --------------------

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag lineList = new ListTag();

        for (LineSegment line : lines.values()) {
            CompoundTag entry = new CompoundTag();

            entry.putDouble("startX", line.start().x);
            entry.putDouble("startY", line.start().y);
            entry.putDouble("startZ", line.start().z);

            entry.putDouble("endX", line.end().x);
            entry.putDouble("endY", line.end().y);
            entry.putDouble("endZ", line.end().z);

            entry.putFloat("width", line.width());
            entry.putInt("color", line.color());
            entry.putUUID("id", line.id());

            lineList.add(entry);
        }

        ListTag poiList = new ListTag();

        for (Poi poi : pois.values()) {
            CompoundTag entry = new CompoundTag();

            entry.putDouble("x", poi.position().x);
            entry.putDouble("y", poi.position().y);
            entry.putDouble("z", poi.position().z);

            entry.putString("type", poi.type().name());
            entry.putString("label", poi.label());
            entry.putInt("color", poi.color());
            entry.putUUID("id", poi.id());

            poiList.add(entry);
        }

        tag.put("lines", lineList);
        tag.put("pois", poiList);

        return tag;
    }

    // -------------------- 反序列化 --------------------

    public static CinesDataManager load(
            CompoundTag tag,
            HolderLookup.Provider registries
    ) {
        CinesDataManager manager = new CinesDataManager();

        ListTag lineList = tag.getList("lines", Tag.TAG_COMPOUND);

        for (int i = 0; i < lineList.size(); i++) {
            CompoundTag entry = lineList.getCompound(i);

            if (!entry.hasUUID("id")) {
                continue;
            }

            try {
                Vec3 start = new Vec3(
                        entry.getDouble("startX"),
                        entry.getDouble("startY"),
                        entry.getDouble("startZ")
                );

                Vec3 end = new Vec3(
                        entry.getDouble("endX"),
                        entry.getDouble("endY"),
                        entry.getDouble("endZ")
                );

                LineSegment line = new LineSegment(
                        start,
                        end,
                        entry.getFloat("width"),
                        entry.getInt("color"),
                        entry.getUUID("id")
                );

                manager.lines.put(line.id(), line);
            } catch (IllegalArgumentException ignored) {
                // 跳过无效的线段数据
            }
        }

        ListTag poiList = tag.getList("pois", Tag.TAG_COMPOUND);

        for (int i = 0; i < poiList.size(); i++) {
            CompoundTag entry = poiList.getCompound(i);

            if (!entry.hasUUID("id")) {
                continue;
            }

            try {
                Vec3 position = new Vec3(
                        entry.getDouble("x"),
                        entry.getDouble("y"),
                        entry.getDouble("z")
                );

                Poi.Type type = Poi.Type.valueOf(entry.getString("type"));

                Poi poi = new Poi(
                        position,
                        type,
                        entry.getString("label"),
                        entry.getInt("color"),
                        entry.getUUID("id")
                );

                manager.pois.put(poi.id(), poi);
            } catch (IllegalArgumentException ignored) {
                // 跳过无效的 POI 数据
            }
        }

        return manager;
    }
}
