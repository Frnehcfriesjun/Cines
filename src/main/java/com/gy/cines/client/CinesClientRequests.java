package com.gy.cines.client;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import com.gy.cines.network.payload.DataRequestPath;
import com.gy.cines.network.payload.DataRequestPayload;
import com.gy.cines.network.payload.EditDefaultsPayload;
import com.gy.cines.data.Junction;
import com.gy.cines.network.payload.JunctionRequestPayload;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 客户端修改数据的唯一入口。
 *
 * 这个类只负责 “把请求发给服务端”，不直接改本地缓存。
 * 本地缓存（ClientDataCache）只能通过服务端同步下来的
 * FullSyncPayload / DataUpdatePayload 更新，
 * 因此单人游戏和多人游戏走的是完全一样的流程。
 *
 * 以后做 GUI 时，直接在按钮的回调里调用这里的方法即可，例如：
 *
 *   CinesClientRequests.addLine(line);
 *   CinesClientRequests.removePoi(poi.id());
 *
 * 注意：这个类只在客户端存在（client 包），服务端不会加载它。
 */
public final class CinesClientRequests {

    private CinesClientRequests() {
    }

    // -------------------- 线段 --------------------

    /** @return 是否已经成功发出（未连接服务器时返回 false） */
    public static boolean addLine(LineSegment line) {
        return send(DataRequestPayload.addLine(Objects.requireNonNull(line)));
    }

    public static boolean updateLine(LineSegment line) {
        return send(DataRequestPayload.updateLine(Objects.requireNonNull(line)));
    }

    public static boolean removeLine(UUID id) {
        return send(DataRequestPayload.removeLine(Objects.requireNonNull(id)));
    }

    /**
     * 批量建路（车道）：一整组线段一次发给服务端。
     *
     * 不要拆成多次 addLine —— 服务端有频率限制，而且逐条加入会让新线互相拆分。
     */
    public static boolean addPath(List<LineSegment> segments) {
        return send(new DataRequestPath(Objects.requireNonNull(segments)));
    }

    // -------------------- POI --------------------

    public static boolean addPoi(Poi poi) {
        return send(DataRequestPayload.addPoi(Objects.requireNonNull(poi)));
    }

    public static boolean updatePoi(Poi poi) {
        return send(DataRequestPayload.updatePoi(Objects.requireNonNull(poi)));
    }

    public static boolean removePoi(UUID id) {
        return send(DataRequestPayload.removePoi(Objects.requireNonNull(id)));
    }

    // -------------------- 编辑器设置 --------------------

    /** 保存 “新建道路的默认宽度 / 颜色 / 每侧车道数 / 中间线 / 方向 / 可变道” */
    public static boolean saveDefaultEdit(
            float width,
            int color,
            int lanesPerSide,
            boolean centerLine,
            boolean oneWay,
            boolean laneChange,
            int lanesPerDirection,
            float laneGap
    ) {
        return send(new EditDefaultsPayload(
                width,
                color,
                lanesPerSide,
                lanesPerDirection,
                laneGap,
                centerLine,
                oneWay,
                laneChange
        ));
    }

    // -------------------- 路口数据 --------------------

    /** 保存某个路口的数据（附属物 + 可选红绿灯） */
    public static boolean updateJunction(String key, Junction junction) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level == null) {
            return false;
        }

        return send(new JunctionRequestPayload(
                minecraft.level.dimension().location(),
                Objects.requireNonNull(key),
                Objects.requireNonNull(junction),
                false
        ));
    }

    /** 删掉某个路口的数据（连灯一起） */
    public static boolean removeJunction(String key) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level == null) {
            return false;
        }

        return send(new JunctionRequestPayload(
                minecraft.level.dimension().location(),
                Objects.requireNonNull(key),
                null,
                true
        ));
    }

    /** 把交叉口拆成真正的节点路口（两侧停止线不再共用） */
    public static boolean splitJunction(net.minecraft.world.phys.Vec3 position) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level == null) {
            return false;
        }

        return send(new com.gy.cines.network.payload.JunctionSplitPayload(
                minecraft.level.dimension().location(),
                Objects.requireNonNull(position)
        ));
    }
    // -------------------- 内部 --------------------

    private static boolean send(CustomPacketPayload payload) {
        // 还没进入世界（主菜单）时 connection 为 null，直接发会抛异常
        if (Minecraft.getInstance().getConnection() == null) {
            return false;
        }

        PacketDistributor.sendToServer(payload);
        return true;
    }
}
