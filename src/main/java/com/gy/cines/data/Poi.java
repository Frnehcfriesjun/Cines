package com.gy.cines.data;

import net.minecraft.world.phys.Vec3;

import java.util.Objects;
import java.util.UUID;

/**
 * 一个 POI（兴趣点）。
 *
 * 位置固定在道路节点上（见 PoiPlacement），渲染成朝向玩家的圆形图标。
 *
 * label 是显示名称；navigable 表示玩家能不能把它作为导航目的地。
 * 名称和 “是否可导航” 一起构成 POI 的显示 / 导航属性，
 * 老存档里没有这个布尔值时按 “不可导航” 读入。
 */
public record Poi(
        Vec3 position,
        Type type,
        String label,
        int color,
        UUID id,
        boolean navigable
) {

    public Poi {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(id, "id");
    }

    public enum Type {
        HOUSE,
        OFFICE,
        FACTORY,
        OTHER,
        LOCATION;

        /**
         * 按名字找类型。
         *
         * 老存档里还可能有已经删掉的类型（路口、车站），
         * 读不出来时退成 “其它”，不要因为这些点让整条 POI 记录被丢掉。
         */
        public static Type byName(String name) {
            for (Type type : values()) {
                if (type.name().equals(name)) {
                    return type;
                }
            }

            return OTHER;
        }
    }
}
