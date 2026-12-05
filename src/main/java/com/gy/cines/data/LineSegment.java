
package com.gy.cines.data;

import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.UUID;

public record LineSegment(
        Vec3 start,
        Vec3 end,
        float width,
        int color,
        UUID id
) {
    public LineSegment {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(id,"id");

        if (!Float.isFinite(width) || width <= 0) {
            throw new IllegalArgumentException("Width must be positive and finite");
        }
    }
}
