package com.gy.cines.server.data;

import com.gy.cines.data.LineSegment;
import com.gy.cines.data.Poi;
import net.minecraft.world.phys.Vec3;

/**
 * 服务端数据校验。
 *
 * 原则：客户端送来的任何数据都不可信。
 * 所有来自 DataRequestPayload 的对象，在写进 CinesDataManager 之前都要先过这里。
 * 这里只做 “能不能存” 的判断，不做业务逻辑。
 */
public final class DataValidator {

    /** 单个维度最多允许的线段数量 */
    public static final int MAX_LINES = 4096;

    /** 单个维度最多允许的 POI 数量 */
    public static final int MAX_POIS = 4096;

    /** 坐标绝对值上限，和 Minecraft 世界边界（±30,000,000）保持一致 */
    public static final double MAX_COORDINATE = 30_000_000.0D;

    /** 一条道路的最短长度（方块），太短的不要 */
    public static final double MIN_LENGTH = 0.5D;

    /** 线段宽度允许范围（方块） */
    public static final float MIN_WIDTH = 0.01F;
    public static final float MAX_WIDTH = 64.0F;

    /** POI 名称最大长度 */
    public static final int MAX_LABEL_LENGTH = 64;

    private DataValidator() {
    }

    /**
     * 校验线段。
     *
     * @return null 表示合法；否则返回拒绝原因的翻译键
     */
    public static String checkLine(LineSegment line) {
        // 控制点也要检查：弯得再厉害，也必须落在世界范围内
        if (!isInWorld(line.start())
                || !isInWorld(line.end())
                || !isInWorld(line.curve())) {
            return "cines.edit.rejected.out_of_range";
        }

        if (line.start().distanceTo(line.end()) < MIN_LENGTH) {
            return "cines.road.too_short";
        }

        // LineSegment 的构造方法已经拦掉了 NaN / 负数，
        // 这里再限制一个上限，防止一条线宽到离谱挡满整个屏幕。
        if (!Float.isFinite(line.width())
                || line.width() < MIN_WIDTH
                || line.width() > MAX_WIDTH) {
            return "cines.edit.rejected.width";
        }

        // 限速：0 = 不限速，正数 = 这条路的限速（格 / 秒）
        if (!Float.isFinite(line.speedLimit())
                || line.speedLimit() < 0.0F
                || line.speedLimit() > LineSegment.MAX_SPEED_LIMIT) {
            return "cines.edit.rejected.speed_limit";
        }

        if (line.lanesPerDirection() < 1
                || line.lanesPerDirection() > LineSegment.MAX_LANES_PER_DIRECTION) {
            return "cines.edit.rejected.lanes";
        }

        return null;
    }

    /**
     * 校验 POI。
     *
     * @return null 表示合法；否则返回拒绝原因的翻译键
     */
    public static String checkPoi(Poi poi) {
        if (!isInWorld(poi.position())) {
            return "cines.edit.rejected.out_of_range";
        }

        String label = poi.label();
        if (label.isBlank() || label.length() > MAX_LABEL_LENGTH) {
            return "cines.edit.rejected.label";
        }

        // 居住人数：住宅才有意义，范围由 Poi 自己夹住，这里再挡一次越界请求
        if (poi.residents() < 0 || poi.residents() > Poi.MAX_RESIDENTS) {
            return "cines.edit.rejected.residents";
        }

        return null;
    }

    private static boolean isInWorld(Vec3 position) {
        // y 不做上下限检查：Mod 数据可以位于世界高度之外，
        // 但坐标必须是有限值，且 x / z 不超出世界边界。
        return Double.isFinite(position.x)
                && Double.isFinite(position.y)
                && Double.isFinite(position.z)
                && Math.abs(position.x) <= MAX_COORDINATE
                && Math.abs(position.z) <= MAX_COORDINATE;
    }
}
