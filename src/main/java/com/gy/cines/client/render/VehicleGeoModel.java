package com.gy.cines.client.render;

import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.model.GeoModel;

/**
 * 车辆几何模型：所有车型共用一个 {@code geo/vehicle.geo.json}，
 * 车型差异由渲染时的整体缩放（轿车 / 面包车 / 货车）体现。
 */
public final class VehicleGeoModel extends GeoModel<VehicleRenderState> {
    public static final ResourceLocation MODEL = ResourceLocation.fromNamespaceAndPath("cines", "geo/vehicle.geo.json");
    public static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath("cines", "textures/entity/vehicle.png");
    public static final ResourceLocation ANIMATION = ResourceLocation.fromNamespaceAndPath("cines", "animations/vehicle.animation.json");

    @Override
    public ResourceLocation getModelResource(VehicleRenderState animatable) {
        return MODEL;
    }

    @Override
    public ResourceLocation getTextureResource(VehicleRenderState animatable) {
        return TEXTURE;
    }

    @Override
    public ResourceLocation getAnimationResource(VehicleRenderState animatable) {
        return ANIMATION;
    }

    @Override
    public boolean crashIfBoneMissing() {
        return false;
    }
}
