
package com.gy.cines.data;

import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.UUID;

public record Poi(
        Vec3 position,
        Type type,
        String label,
        int color,
        UUID id
) {

    public Poi {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(id,"id");
    }

    public enum Type {
        CROSSROAD,
        STATION,
        HOUSE,
        OFFICE,
        FACTORY
    }
}
