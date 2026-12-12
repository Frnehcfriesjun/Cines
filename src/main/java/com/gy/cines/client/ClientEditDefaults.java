package com.gy.cines.client;

import com.gy.cines.data.LineSegment;
import com.gy.cines.item.RoadManager;
import com.gy.cines.util.RoadUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 客户端保存的 “默认宽度 / 颜色 / 每侧车道数”，只用于界面显示和批量预览。
 *
 * 真正的值在服务端（RoadEditSettings），这里的值来自服务端下发的
 * EditDefaultsSyncPayload，客户端绝不自己修改它去影响建路结果。
 */
public final class ClientEditDefaults {

    private static float width = RoadManager.DEFAULT_WIDTH;
    private static int color = RoadManager.DEFAULT_COLOR;
    private static int lanesPerSide = RoadUtil.DEFAULT_LANES_PER_SIDE;
    private static boolean centerLine = RoadUtil.DEFAULT_INCLUDE_CENTER_LINE;
    private static boolean oneWay = LineSegment.DEFAULT_DIRECTION == LineSegment.Direction.ONE_WAY;
    private static boolean laneChange = LineSegment.DEFAULT_LANE_CHANGE;
    /** 单条道路每个方向几条车道：一条路自己就有多条，不靠批量复制 */
    private static int lanesPerDirection = 1;
    /** 批量放置时相邻两条道路之间的空隙（格） */
    private static float laneGap = 0.0F;

    /**
     * 弯道往哪边拐：true = 行进方向的右手边。
     *
     * 这只是玩家自己的手感偏好，不属于服务端下发的设置，
     * 也不会往服务端存；reset() 里故意不重置它，跨维度后还保持上次的选择。
     */
    private static boolean curveRight = true;

    private ClientEditDefaults() {
    }

    public static float getWidth() {
        return width;
    }

    public static int getColor() {
        return color;
    }

    /** 批量车道时每侧放几条（0 = 只放中间那一条） */
    public static int getLanesPerSide() {
        return lanesPerSide;
    }

    /** 批量车道是否带中间那条；false = 偶数车道 */
    public static boolean hasCenterLine() {
        return centerLine;
    }

    /** 新建道路默认是不是单向（只能从起点走向终点） */
    public static boolean isOneWay() {
        return oneWay;
    }

    /** 新建道路默认允不允许变道 */
    public static boolean hasLaneChange() {
        return laneChange;
    }

    /** 单条道路每个方向几条车道 */
    public static int getLanesPerDirection() {
        return lanesPerDirection;
    }

    /** 批量放置时相邻两条道路之间的空隙（格） */
    public static float getLaneGap() {
        return laneGap;
    }

    /** 新建弯道是否往右手边弯 */
    public static boolean isCurveRight() {
        return curveRight;
    }

    /** 把默认的方向 / 可变道属性套到刚生成的线段上 */
    public static LineSegment applyDefaults(LineSegment line) {
        return new LineSegment(
                line.start(),
                line.end(),
                line.curve(),
                line.width(),
                line.color(),
                oneWay
                        ? LineSegment.Direction.ONE_WAY
                        : LineSegment.Direction.TWO_WAY,
                laneChange,
                line.id(),
                line.speedLimit(),
                lanesPerDirection,
                line.stopDistance()
        );
    }

    /** 整组车道一起套默认属性 */
    public static List<LineSegment> applyDefaults(List<LineSegment> lines) {
        List<LineSegment> result = new ArrayList<>(lines.size());

        for (LineSegment line : lines) {
            result.add(applyDefaults(line));
        }

        return List.copyOf(result);
    }

    /** 切换左右弯，返回切换后是不是右手边 */
    public static boolean toggleCurveSide() {
        curveRight = !curveRight;

        return curveRight;
    }

    public static void update(
            float newWidth,
            int newColor,
            int newLanesPerSide,
            boolean newCenterLine,
            boolean newOneWay,
            boolean newLaneChange,
            int newLanesPerDirection,
            float newLaneGap
    ) {
        width = newWidth;
        color = newColor;
        lanesPerSide = newLanesPerSide;
        centerLine = newCenterLine;
        oneWay = newOneWay;
        laneChange = newLaneChange;
        lanesPerDirection = newLanesPerDirection;
        laneGap = newLaneGap;
    }

    public static void reset() {
        width = RoadManager.DEFAULT_WIDTH;
        color = RoadManager.DEFAULT_COLOR;
        lanesPerSide = RoadUtil.DEFAULT_LANES_PER_SIDE;
        centerLine = RoadUtil.DEFAULT_INCLUDE_CENTER_LINE;
        oneWay = LineSegment.DEFAULT_DIRECTION == LineSegment.Direction.ONE_WAY;
        laneChange = LineSegment.DEFAULT_LANE_CHANGE;
        lanesPerDirection = 1;
        laneGap = 0.0F;
    }
}
