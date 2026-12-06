package com.gy.cines.item;

import com.gy.cines.data.LineSegment;
import com.gy.cines.server.data.CinesDataManager;
import com.gy.cines.server.data.DataValidator;
import com.gy.cines.server.data.RoadEditSessions;
import com.gy.cines.server.data.RoadEditSettings;
import com.gy.cines.util.RoadNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * 道路管理器（cines:road_manager）。
 *
 * 手持时就是 “道路编辑模式”，不需要额外的模式开关：
 * - 右键第一个方块：记下起点；
 * - 右键第二个方块：把两点连成一条道路；
 * - Shift + 右键：取消还没连完的起点。
 *
 * 放置时会自动吸附：点击位置附近有节点（道路端点），就从这个节点出发；
 * 点在已有道路上，就落在它的中线上。所以新路能和旧路真的连在一起，
 * 从同一个节点拉出多条路就是分叉（三岔 / 十字路口）。
 * - 左键点已有道路：打开属性面板（见 ClientRoadInteractions）。
 *
 * 注意：这里拿到的 level / player 在客户端和服务端都会被调用一次，
 * 真正的数据修改只发生在服务端，客户端直接返回 SUCCESS 只是为了让手臂有挥动动画。
 */
public class RoadManager extends Item {

    /**
     * 新建道路的默认宽度（方块）。
     * 玩家在设置界面改过之后会存在 RoadEditSettings 里，这里只是初始值。
     */
    public static final float DEFAULT_WIDTH = 3.0F;

    /** 新建道路的默认颜色（ARGB，浅灰）。同上，只是初始值。 */
    public static final int DEFAULT_COLOR = 0xFFB0B0B0;

    /** 修改数据需要的权限等级，和其它入口保持一致 */
    public static final int REQUIRED_PERMISSION_LEVEL = 2;

    /** 两点太近时拒绝创建（防止手抖点出长度为 0 的线） */
    private static final double MIN_LENGTH = 0.5D;

    public RoadManager(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();

        // 客户端：只负责挥手动画，不做任何数据修改
        if (!(context.getPlayer() instanceof ServerPlayer player)
                || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }

        if (!player.hasPermissions(REQUIRED_PERMISSION_LEVEL)) {
            message(player, "cines.edit.rejected.permission");
            return InteractionResult.FAIL;
        }

        UUID playerId = player.getUUID();
        ResourceLocation dimension = serverLevel.dimension().location();
        CinesDataManager data = CinesDataManager.get(serverLevel);

        // 吸附：附近有端点（节点）就吸到节点上，否则吸到已有道路的中线上。
        // 这样两条路的坐标会完全重合，才算是 “同一个节点”，也才能分叉。
        Vec3 rawPoint = safeClickPoint(context);
        Vec3 point = RoadNetwork.snap(rawPoint, data.getLines(), RoadNetwork.SNAP_RADIUS);
        boolean snapped = !point.equals(rawPoint);

        // Shift + 右键：取消起点
        if (player.isShiftKeyDown()) {
            boolean hadStart = RoadEditSessions.clear(playerId) != null;
            message(player, hadStart ? "cines.road.start_cancelled" : "cines.road.no_start");
            return InteractionResult.SUCCESS;
        }

        RoadEditSessions.Pending pending = RoadEditSessions.get(playerId);

        // 没有起点，或者起点在别的维度（比如刚传送回来）：这次点击当作新的起点
        if (pending == null || !pending.dimension().equals(dimension)) {
            RoadEditSessions.set(playerId, dimension, point);
            message(
                    player,
                    snapped ? "cines.road.start_set_snapped" : "cines.road.start_set"
            );
            return InteractionResult.SUCCESS;
        }

        // 第二次点击：连成道路
        RoadEditSessions.clear(playerId);
        Vec3 start = pending.point();

        if (start.distanceTo(point) < MIN_LENGTH) {
            message(player, "cines.road.too_short");
            return InteractionResult.FAIL;
        }

        // 宽度和颜色取这个玩家自己的设置（没设置过就是默认值）
        LineSegment line = new LineSegment(
                start,
                point,
                RoadEditSettings.getWidth(player),
                RoadEditSettings.getColor(player),
                UUID.randomUUID()
        );

        String error = DataValidator.checkLine(line);
        if (error != null) {
            message(player, error);
            return InteractionResult.FAIL;
        }

        if (data.getLines().size() >= DataValidator.MAX_LINES) {
            message(player, "cines.edit.rejected.limit");
            return InteractionResult.FAIL;
        }

        if (!data.addLine(serverLevel, line)) {
            message(player, "cines.edit.rejected.exists");
            return InteractionResult.FAIL;
        }

        message(player, "cines.road.created");
        return InteractionResult.SUCCESS;
    }

    /**
     * 把点击位置限制在方块范围内。
     *
     * useOn 的点击位置来自客户端发来的 hitVec，虽然原版会做距离检查，
     * 但我们仍然自己再夹一次：保证点一定落在被点击的方块内部，
     * 客户端没法借此把道路放到任意远处。
     */
    private static Vec3 safeClickPoint(UseOnContext context) {
        BlockPos pos = context.getClickedPos();
        Vec3 hit = context.getClickLocation();
        AABB box = new AABB(pos);

        return new Vec3(
                Mth.clamp(hit.x, box.minX, box.maxX),
                Mth.clamp(hit.y, box.minY, box.maxY),
                Mth.clamp(hit.z, box.minZ, box.maxZ)
        );
    }

    private static void message(ServerPlayer player, String translationKey) {
        player.displayClientMessage(Component.translatable(translationKey), true);
    }
}
