package com.gy.cines.client.render;

import com.gy.cines.traffic.TrafficVehicle;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

/**
 * 每帧给 GeckoLib 渲染器传的状态对象。
 *
 * <p>车辆不是实体，本模组只按 {@link TrafficVehicle} 的位置 / 朝向画模型，
 * 所以这里只携带一次绘制需要的数据：世界坐标、朝向、车漆颜色、车型。</p>
 */
public final class VehicleRenderState implements GeoAnimatable {
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

    private final Vec3 position;
    private final float yawDegrees;
    private final int color;
    private final int kind;

    public VehicleRenderState(Vec3 position, float yawDegrees, int color, int kind) {
        this.position = position;
        this.yawDegrees = yawDegrees;
        this.color = color;
        this.kind = kind;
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

    public int kind() {
        return kind;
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
