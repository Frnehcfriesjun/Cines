package com.gy.cines.network.handler;

import com.gy.cines.data.LineSegment;
import com.gy.cines.item.RoadManager;
import com.gy.cines.network.payload.EditDefaultsPayload;
import com.gy.cines.network.payload.EditDefaultsSyncPayload;
import com.gy.cines.server.data.DataValidator;
import com.gy.cines.server.data.RoadEditSettings;
import com.gy.cines.util.RoadUtil;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 处理 “保存默认宽度 / 颜色 / 每侧车道数” 的请求。
 *
 * 宽度和车道数都是客户端传来的，所以要自己夹到合法范围：
 * 客户端可以乱传（比如 99999 或者 NaN），服务端不能直接信。
 *
 * 这个设置只影响玩家自己，不修改世界数据，所以不需要 OP 权限。
 */
public final class ServerEditDefaultsHandler {

    /** 批量放置时相邻道路之间允许的最大空隙（格） */
    private static final float MAX_LANE_GAP = 8.0F;

    private ServerEditDefaultsHandler() {
    }

    public static void handle(EditDefaultsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> apply(payload, context));
    }

    private static void apply(EditDefaultsPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }

        float width = payload.width();

        if (!Float.isFinite(width)) {
            width = RoadManager.DEFAULT_WIDTH;
        }

        width = Mth.clamp(width, DataValidator.MIN_WIDTH, DataValidator.MAX_WIDTH);

        int lanesPerSide = Mth.clamp(
                payload.lanesPerSide(),
                0,
                RoadUtil.MAX_LANES_PER_SIDE
        );

        int lanesPerDirection = Mth.clamp(
                payload.lanesPerDirection(),
                1,
                LineSegment.MAX_LANES_PER_DIRECTION
        );

        float laneGap = payload.laneGap();

        if (!Float.isFinite(laneGap)) {
            laneGap = 0.0F;
        }

        laneGap = Mth.clamp(laneGap, 0.0F, MAX_LANE_GAP);

        RoadEditSettings.set(
                player,
                width,
                payload.color(),
                lanesPerSide,
                lanesPerDirection,
                laneGap,
                payload.centerLine(),
                payload.oneWay(),
                payload.laneChange()
        );

        // 把最终生效的值回传，客户端用它刷新界面
        PacketDistributor.sendToPlayer(
                player,
                new EditDefaultsSyncPayload(
                        width,
                        payload.color(),
                        lanesPerSide,
                        lanesPerDirection,
                        laneGap,
                        payload.centerLine(),
                        payload.oneWay(),
                        payload.laneChange()
                )
        );
    }
}
