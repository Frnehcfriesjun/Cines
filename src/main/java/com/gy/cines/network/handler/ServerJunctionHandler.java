package com.gy.cines.network.handler;

import com.gy.cines.data.Junction;
import com.gy.cines.data.LineSegment;
import com.gy.cines.network.payload.JunctionRequestPayload;
import com.gy.cines.server.data.CinesDataManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashSet;
import java.util.Set;

/**
 * 处理客户端对路口数据的放置 / 修改 / 删除请求。
 *
 * 只允许操作真实存在的道路端点：客户端传上来的 key 必须能对应到当前路网里的节点，
 * 防止乱写坐标把存档塞满没用的数据。
 */
public final class ServerJunctionHandler {

    private ServerJunctionHandler() {
    }

    public static void handle(
            JunctionRequestPayload payload,
            IPayloadContext context
    ) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }

            ServerLevel level = player.serverLevel();

            if (!level.dimension().location().equals(payload.dimension())) {
                return;
            }

            CinesDataManager data = CinesDataManager.get(level);

            if (!nodeKeys(data).contains(payload.key())) {
                return;
            }

            if (payload.remove()) {
                data.removeJunction(level, payload.key());
            } else {
                data.setJunction(level, payload.key(), payload.junction());
            }
        });
    }

    /** 当前路网里所有节点的 key（路口数据只能挂在这些点上） */
    private static Set<String> nodeKeys(CinesDataManager data) {
        Set<String> keys = new HashSet<>();

        for (LineSegment line : data.getLines()) {
            keys.add(Junction.keyOf(line.start()));
            keys.add(Junction.keyOf(line.end()));
        }

        return keys;
    }
}
