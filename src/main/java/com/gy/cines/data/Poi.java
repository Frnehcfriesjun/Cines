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
 * residents 是“预计居住人数”，只对住宅（HOUSE）有意义：
 * 每个居民会有一个固定的工作地点和一个常驻的兴趣 POI，出门时开车往返。
 */
public record Poi(
        Vec3 position,
        Type type,
        String label,
        int color,
        UUID id,
        boolean navigable,
        int residents
) {

    /** 新建住宅时默认几口人；其它类型默认 0 */
    public static final int DEFAULT_HOUSE_RESIDENTS = 4;

    /** 单个 POI 的居住人数上限 */
    public static final int MAX_RESIDENTS = 64;

    public Poi {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(id, "id");

        residents = Math.max(0, Math.min(MAX_RESIDENTS, residents));
    }

    /** 不带居住人数的构造：住宅默认 {@value #DEFAULT_HOUSE_RESIDENTS} 口人，其它类型 0 */
    public Poi(
            Vec3 position,
            Type type,
            String label,
            int color,
            UUID id,
            boolean navigable
    ) {
        this(position, type, label, color, id, navigable, defaultResidents(type));
    }

    /** 某种类型没有写居住人数时的默认值 */
    public static int defaultResidents(Type type) {
        return type == Type.HOUSE ? DEFAULT_HOUSE_RESIDENTS : 0;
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
