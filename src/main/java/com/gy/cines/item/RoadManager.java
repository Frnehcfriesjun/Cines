package com.gy.cines.item;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * 道路管理器（cines:road_manager）。
 *
 * 手持时就是 “道路编辑模式”：
 * - 按住右键拖动：从起点拖到终点，松开生成一条道路（像 Cities: Skylines 那样）；
 * - 拖动过程中起点和终点都会吸附到附近的节点 / 已有道路上；
 * - 左键点已有道路：打开属性面板。
 *
 * 放置的交互逻辑在客户端（RoadPlacement），因为 “拖动中预览” 必须每帧在客户端算；
 * 真正创建道路仍然要发 addLine 请求给服务端校验。
 *
 * 这个类本身只负责两件事：
 * 1. 提供默认宽度 / 颜色常量；
 * 2. 把右键吞掉，别让手持编辑器时右键跑去开箱子、放方块。
 */
public class RoadManager extends Item {

    /**
     * 新建道路的默认宽度（方块）。
     * 玩家在设置界面改过之后会存在 RoadEditSettings 里，这里只是初始值。
     */
    public static final float DEFAULT_WIDTH = 3.0F;

    /** 新建道路的默认颜色（ARGB，浅灰）。同上，只是初始值。 */
    public static final int DEFAULT_COLOR = 0xFFB0B0B0;

    public RoadManager(Properties properties) {
        super(properties);
    }

    /** 右键方块：不触发方块交互（开箱子、按按钮之类） */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.SUCCESS;
    }

    /** 右键空气：同样什么都不做，只避免手臂空挥时触发别的逻辑 */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        return InteractionResultHolder.success(player.getItemInHand(hand));
    }
}
