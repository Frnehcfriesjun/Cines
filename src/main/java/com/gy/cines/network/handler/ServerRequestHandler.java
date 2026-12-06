package com.gy.cines.network.handler;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.network.payload.DataRequestPath;
import com.gy.cines.network.payload.DataRequestPayload;
import com.gy.cines.network.payload.DataUpdatePayload;
import com.gy.cines.server.data.CinesDataManager;
import com.gy.cines.server.data.DataValidator;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 服务端权威数据入口。
 *
 * 客户端发来的 DataRequestPayload 在这里被处理，流程固定为：
 * 1. 切到服务端主线程（网络线程不能改动世界数据）；
 * 2. 权限检查；
 * 3. 频率限制；
 * 4. 数据合法性校验；
 * 5. 数量上限检查；
 * 6. 真正修改 CinesDataManager（它会自己 setDirty + 广播）。
 *
 * 服务端的 CinesDataManager 永远是唯一的数据来源，
 * 客户端只负责发送请求和接收同步结果。
 */
public final class ServerRequestHandler {

    /** 修改 Cines 数据需要的权限等级，和 /cines 调试命令保持一致（OP 等级 2） */
    public static final int REQUIRED_PERMISSION_LEVEL = 2;

    /** 同一个玩家两次请求之间至少间隔的 tick 数（2 tick = 100ms） */
    private static final int MIN_TICKS_BETWEEN_REQUESTS = 2;

    /**
     * 批量建路的独立冷却（10 tick = 500ms）。
     *
     * 一次拖拽会放出整组车道，双击 / 连点很容易在上一组还没同步回来时又铺一遍，
     * 所以它比单条请求的间隔长；两套计数分开，建一组车道不会把单条建路卡住太久。
     */
    private static final int MIN_TICKS_BETWEEN_PATHS = 10;

    /** 超过这么久没有请求的玩家记录可以被清理掉 */
    private static final int STALE_ENTRY_TICKS = 200;

    /** 记录数超过这个值时才顺便清理，避免每次都遍历 */
    private static final int CLEANUP_THRESHOLD = 64;

    /** 玩家 UUID -> 上次请求的 tick。只在内存中存在，不会写进存档。 */
    private static final Map<UUID, Integer> LAST_REQUEST_TICK = new HashMap<>();

    /** 玩家 UUID -> 上次批量建路的 tick。和单条请求分开计数。 */
    private static final Map<UUID, Integer> LAST_PATH_TICK = new HashMap<>();

    private ServerRequestHandler() {
    }

    /**
     * 注册到 playToServer 的处理方法。
     */
    public static void handle(DataRequestPayload payload, IPayloadContext context) {
        // 网络线程直接改世界数据会引发 ConcurrentModificationException 之类的问题，
        // enqueueWork 会把任务排到服务端主线程执行。
        context.enqueueWork(() -> apply(payload, context));
    }

    /**
     * 批量建路（车道）入口。
     *
     * 权限和单条请求一致，但频率用的是更长的批量冷却（见 {@link #MIN_TICKS_BETWEEN_PATHS}），
     * 区别在于“一次校验一整组，再整组落库”：
     * CinesDataManager 会先把这些新端点落在旧路上的旧线拆开，然后才统一加入新线，
     * 这样拐点才会成为真正的节点，而不是几条线互相拆分。
     */
    public static void handlePath(DataRequestPath payload, IPayloadContext context) {
        context.enqueueWork(() -> applyPath(payload, context));
    }

    private static void applyPath(DataRequestPath payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }

        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }

        if (!player.hasPermissions(REQUIRED_PERMISSION_LEVEL)) {
            reject(player, "cines.edit.rejected.permission");
            return;
        }

        int now = server.getTickCount();
        if (isTooFrequent(
                LAST_PATH_TICK,
                MIN_TICKS_BETWEEN_PATHS,
                player.getUUID(),
                now
        )) {
            reject(player, "cines.edit.rejected.too_frequent");
            return;
        }

        List<LineSegment> segments = payload.segments();

        if (segments.isEmpty()) {
            reject(player, "cines.edit.rejected.empty_path");
            return;
        }

        if (segments.size() > DataRequestPath.MAX_SEGMENTS_PER_PATH) {
            reject(player, "cines.edit.rejected.too_many_segments");
            return;
        }

        ServerLevel level = player.serverLevel();
        CinesDataManager data = CinesDataManager.get(level);

        if (data.getLines().size() + segments.size() > DataValidator.MAX_LINES) {
            reject(player, "cines.edit.rejected.limit");
            return;
        }

        // 整组一起校验：只要有一条不合法就整组拒绝，避免只建了一半的车道
        for (LineSegment line : segments) {
            String error = DataValidator.checkLine(line);

            if (error != null) {
                reject(player, error);
                return;
            }
        }

        data.addPath(level, segments);
    }

    private static void apply(DataRequestPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }

        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }

        // 1. 权限：只有 OP 等级 >= 2 的玩家能修改共享数据
        if (!player.hasPermissions(REQUIRED_PERMISSION_LEVEL)) {
            reject(player, "cines.edit.rejected.permission");
            return;
        }

        // 2. 频率：防止恶意客户端每 tick 发几百个请求造成广播风暴
        int now = server.getTickCount();
        if (isTooFrequent(
                LAST_REQUEST_TICK,
                MIN_TICKS_BETWEEN_REQUESTS,
                player.getUUID(),
                now
        )) {
            reject(player, "cines.edit.rejected.too_frequent");
            return;
        }

        // 3. 数据所属维度 = 玩家当前所在维度，客户端无法伪造
        ServerLevel level = player.serverLevel();
        CinesDataManager data = CinesDataManager.get(level);

        // 4. 按类型处理
        String error = switch (payload.dataType()) {
            case LINE -> applyLine(payload, level, data);
            case POI -> applyPoi(payload, level, data);
        };

        if (error != null) {
            reject(player, error);
        }
        // 成功时不额外发消息：服务端会自动广播 DataUpdatePayload，
        // 客户端看到数据变化就是成功的结果。
    }

    // -------------------- 线段 --------------------

    private static String applyLine(
            DataRequestPayload payload,
            ServerLevel level,
            CinesDataManager data
    ) {
        switch (payload.operation()) {
            case ADD -> {
                LineSegment line = payload.line().orElseThrow();

                String error = DataValidator.checkLine(line);
                if (error != null) {
                    return error;
                }

                if (data.getLines().size() >= DataValidator.MAX_LINES) {
                    return "cines.edit.rejected.limit";
                }

                if (!data.addLine(level, line)) {
                    return "cines.edit.rejected.exists";
                }
            }

            case UPDATE -> {
                LineSegment line = payload.line().orElseThrow();

                String error = DataValidator.checkLine(line);
                if (error != null) {
                    return error;
                }

                if (!data.updateLine(level, line)) {
                    return "cines.edit.rejected.missing";
                }
            }

            case REMOVE -> {
                if (!data.removeLine(level, payload.id())) {
                    return "cines.edit.rejected.missing";
                }
            }
        }

        return null;
    }

    // -------------------- POI --------------------

    private static String applyPoi(
            DataRequestPayload payload,
            ServerLevel level,
            CinesDataManager data
    ) {
        switch (payload.operation()) {
            case ADD -> {
                Poi poi = payload.poi().orElseThrow();

                String error = DataValidator.checkPoi(poi);
                if (error != null) {
                    return error;
                }

                if (data.getPois().size() >= DataValidator.MAX_POIS) {
                    return "cines.edit.rejected.limit";
                }

                if (!data.addPoi(level, poi)) {
                    return "cines.edit.rejected.exists";
                }
            }

            case UPDATE -> {
                Poi poi = payload.poi().orElseThrow();

                String error = DataValidator.checkPoi(poi);
                if (error != null) {
                    return error;
                }

                if (!data.updatePoi(level, poi)) {
                    return "cines.edit.rejected.missing";
                }
            }

            case REMOVE -> {
                if (!data.removePoi(level, payload.id())) {
                    return "cines.edit.rejected.missing";
                }
            }
        }

        return null;
    }

    // -------------------- 工具方法 --------------------

    private static void reject(ServerPlayer player, String translationKey) {
        // true = 显示在物品栏上方的动作栏，不刷聊天框
        player.displayClientMessage(
                Component.translatable(translationKey),
                true
        );
    }

    /**
     * 通用频率检查：记录本次时间，并判断距离上次是否太近。
     *
     * @param lastTicks 这个请求类型自己的记录表（单条 / 批量各一份）
     * @param minTicks  两次之间至少要隔多少 tick
     */
    private static boolean isTooFrequent(
            Map<UUID, Integer> lastTicks,
            int minTicks,
            UUID playerId,
            int now
    ) {
        if (lastTicks.size() > CLEANUP_THRESHOLD) {
            Iterator<Map.Entry<UUID, Integer>> iterator =
                    lastTicks.entrySet().iterator();

            while (iterator.hasNext()) {
                if (now - iterator.next().getValue() > STALE_ENTRY_TICKS) {
                    iterator.remove();
                }
            }
        }

        Integer last = lastTicks.put(playerId, now);

        return last != null && now - last < minTicks;
    }

    /**
     * 玩家退出时清掉他的频率记录，避免 UUID 一直留在内存里。
     * 由 ServerSyncEvents 调用。
     */
    public static void forgetPlayer(UUID playerId) {
        LAST_REQUEST_TICK.remove(playerId);
        LAST_PATH_TICK.remove(playerId);
    }
}
