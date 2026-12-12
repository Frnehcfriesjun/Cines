package com.gy.cines.network.handler;

import com.gy.cines.data.Junction;
import com.gy.cines.data.LineSegment;
import com.gy.cines.data.RoadJunctions;
import com.gy.cines.network.payload.JunctionRequestPayload;
import com.gy.cines.server.data.CinesDataManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 处理客户端对路口数据的放置 / 修改 / 删除请求。
 *
 * 只允许操作真实存在的路口：key 对应的坐标必须是当前路网里的道路端点，
 * 或者是两条路交叉形成的路口中心（这种路口没有节点，但同样是路口）。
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

            if (!allowedKeys(data).contains(payload.key())) {
                return;
            }

            if (payload.remove()) {
                data.removeJunction(level, payload.key());
            } else {
                data.setJunction(level, payload.key(), payload.junction());
            }
        });
    }

    /**
     * 把两条路交叉形成的路口拆成真正的节点路口。
     *
     * 拆分后交叉点成为共同端点：两侧停止线可以分别配置，寻路和车流也能通过。
     */
    public static void handleSplit(
            com.gy.cines.network.payload.JunctionSplitPayload payload,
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

            if (!level.getServer().isSingleplayer()) {
                if (!player.hasPermissions(2)) {
                    return;
                }
            }

            data.splitCrossing(level, payload.position());
        });
    }
    /** 允许挂路口数据的 key：所有道路端点，以及所有路口（包括两条路交叉、没有节点的路口）的中心 */
    private static Set<String> allowedKeys(CinesDataManager data) {
        Set<String> keys = new HashSet<>();
        List<LineSegment> lines = data.getLines();

        for (LineSegment line : lines) {
            keys.add(Junction.keyOf(line.start()));
            keys.add(Junction.keyOf(line.end()));
        }

        for (RoadJunctions.Junction junction : RoadJunctions.find(lines)) {
            keys.add(Junction.keyOf(junction.position()));
        }

        return keys;
    }
}
