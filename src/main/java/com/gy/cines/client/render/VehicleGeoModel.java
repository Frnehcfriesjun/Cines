package com.gy.cines.client.render;

import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.model.GeoModel;

/**
 * 车辆几何模型：轿车 / 面包车 / 货车各一套 {@code geo/*.geo.json}。
 *
 * <p>贴图共用一张 {@code textures/entity/vehicle.png}（水平四条色带：
 * 车身白、玻璃深灰、轮胎黑、车灯暖黄），所以三套模型只要把不同部件的
 * {@code uv} 指到对应色带即可。</p>
 */
public final class VehicleGeoModel extends GeoModel<VehicleRenderState> {
    public static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath("cines", "textures/entity/vehicle.png");
    public static final ResourceLocation ANIMATION =
            ResourceLocation.fromNamespaceAndPath("cines", "animations/vehicle.animation.json");

    public static final ResourceLocation SEDAN =
            ResourceLocation.fromNamespaceAndPath("cines", "geo/vehicle_sedan.geo.json");
    public static final ResourceLocation VAN =
            ResourceLocation.fromNamespaceAndPath("cines", "geo/vehicle_van.geo.json");
    public static final ResourceLocation TRUCK =
            ResourceLocation.fromNamespaceAndPath("cines", "geo/vehicle_truck.geo.json");

    private final ResourceLocation modelResource;

    public VehicleGeoModel(ResourceLocation modelResource) {
        this.modelResource = modelResource;
    }

    @Override
    public ResourceLocation getModelResource(VehicleRenderState animatable) {
        return modelResource;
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
