package com.gy.cines.client.render;

import com.gy.cines.traffic.TrafficVehicle;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.renderer.GeoObjectRenderer;
import software.bernie.geckolib.util.Color;

/**
 * 车辆模型渲染器：按车型挑对应的几何体（轿车 / 面包车 / 货车）。
 */
public final class VehicleGeoRenderer extends GeoObjectRenderer<VehicleRenderState> {
    private static final VehicleGeoRenderer SEDAN =
            new VehicleGeoRenderer(new VehicleGeoModel(VehicleGeoModel.SEDAN));
    private static final VehicleGeoRenderer VAN =
            new VehicleGeoRenderer(new VehicleGeoModel(VehicleGeoModel.VAN));
    private static final VehicleGeoRenderer TRUCK =
            new VehicleGeoRenderer(new VehicleGeoModel(VehicleGeoModel.TRUCK));

    /** 模型整体缩放：几何按像素写（16 像素 = 1 格），实测偏大，这里统一减半。 */
    private static final float MODEL_SCALE = 0.5F;

    private VehicleGeoRenderer(VehicleGeoModel model) {
        super(model);
    }

    public static VehicleGeoRenderer of(int kind) {
        return switch (kind) {
            case TrafficVehicle.TYPE_TRUCK -> TRUCK;
            case TrafficVehicle.TYPE_VAN -> VAN;
            default -> SEDAN;
        };
    }

    @Override
    public Color getRenderColor(VehicleRenderState animatable, float partialTick, int packedLight) {
        return new Color(0xFF000000 | (animatable.color() & 0xFFFFFF));
    }

    /**
     * 画一辆车。
     *
     * @param poseStack    当前姿态（相机已平移过，这里是世界坐标）
     * @param bufferSource 渲染缓冲（调用方给它单独的 buffer source，避免把别的批次刷掉）
     * @param state        位置 / 朝向 / 颜色 / 车型
     * @param packedLight  打包光照
     * @param partialTick  插值用刻度
     */
    public void renderVehicle(PoseStack poseStack, MultiBufferSource bufferSource, VehicleRenderState state,
                              int packedLight, float partialTick) {
        Vec3 position = state.position();
        poseStack.pushPose();
        poseStack.translate(position.x, position.y, position.z);
        poseStack.mulPose(Axis.YP.rotationDegrees(state.yawDegrees() + 180.0F));
        poseStack.scale(MODEL_SCALE, MODEL_SCALE, MODEL_SCALE);
        RenderType renderType = RenderType.entityCutoutNoCull(VehicleGeoModel.TEXTURE);
        VertexConsumer buffer = bufferSource.getBuffer(renderType);
        render(poseStack, state, bufferSource, renderType, buffer, packedLight, partialTick);
        poseStack.popPose();
    }
}
