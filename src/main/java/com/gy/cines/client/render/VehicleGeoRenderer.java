package com.gy.cines.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.renderer.GeoObjectRenderer;
import software.bernie.geckolib.util.Color;

/**
 * 用 GeckoLib 画车辆模型。
 *
 * <p>车辆不是实体，所以直接用 {@link GeoObjectRenderer#render} 在任意位置画一次；
 * 车漆颜色通过 {@link #getRenderColor} 做整体染色，贴图里车身部分是白色，
 * 玻璃 / 轮胎 / 车灯是固定色，染色后仍然是深色。</p>
 */
public final class VehicleGeoRenderer extends GeoObjectRenderer<VehicleRenderState> {
    private static VehicleGeoRenderer instance;

    private VehicleGeoRenderer() {
        super(new VehicleGeoModel());
    }

    public static VehicleGeoRenderer instance() {
        if (instance == null) {
            instance = new VehicleGeoRenderer();
        }
        return instance;
    }

    @Override
    public Color getRenderColor(VehicleRenderState animatable, float partialTick, int packedLight) {
        return new Color(0xFF000000 | (animatable.color() & 0xFFFFFF));
    }

    /**
     * 画一辆车。
     *
     * @param poseStack   当前姿态（相机已平移过，这里是世界坐标）
     * @param bufferSource 渲染缓冲
     * @param state       位置 / 朝向 / 颜色 / 缩放
     * @param packedLight 打包光照
     * @param partialTick 插值用刻度
     */
    public void renderVehicle(PoseStack poseStack, MultiBufferSource bufferSource, VehicleRenderState state,
                              int packedLight, float partialTick) {
        Vec3 position = state.position();
        poseStack.pushPose();
        poseStack.translate(position.x, position.y, position.z);
        poseStack.mulPose(Axis.YP.rotationDegrees(state.yawDegrees() + 180.0F));
        // GeckoLib 的几何坐标单位是 1/16 格；模型是按“格”写的，所以要乘 16，
        // 否则车只有 0.1 格宽。
        float scale = state.scale() * 16.0F;
        poseStack.scale(scale, scale, scale);
        RenderType renderType = RenderType.entityCutoutNoCull(VehicleGeoModel.TEXTURE);
        com.mojang.blaze3d.vertex.VertexConsumer buffer = bufferSource.getBuffer(renderType);
        render(poseStack, state, bufferSource, renderType, buffer, packedLight, partialTick);
        poseStack.popPose();
    }
}
