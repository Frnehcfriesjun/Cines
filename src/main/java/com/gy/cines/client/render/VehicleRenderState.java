package com.gy.cines.client.render;

import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

/**
 * 每帧给 GeckoLib 渲染器传的状态对象。
 *
 * <p>车辆不是实体，本模组只按 {@code TrafficVehicle} 的位置 / 朝向画模型，
 * 所以这里只携带一次绘制需要的数据：世界坐标、朝向、车漆颜色、整体缩放。</p>
 */
public final class VehicleRenderState implements GeoAnimatable {
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

    private final Vec3 position;
    private final float yawDegrees;
    private final int color;
    private final float scale;

    public VehicleRenderState(Vec3 position, float yawDegrees, int color, float scale) {
        this.position = position;
        this.yawDegrees = yawDegrees;
        this.color = color;
        this.scale = scale;
    }

    public Vec3 position() {
        return position;
    }

    public float yawDegrees() {
        return yawDegrees;
    }

    public int color() {
        return color;
    }

    public float scale() {
        return scale;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        // 车辆几何体是静态的（轮子不做逐帧动画），这里不注册控制器。
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }

    @Override
    public double getTick(Object object) {
        return 0.0D;
    }
}
