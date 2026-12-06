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
 * 曲线编辑器（cines:curve_editor）。
 *
 * 手持时按住右键对准一条道路，拖到新的控制点位置，松开就改掉这条路的贝塞尔控制点。
 *
 * 为什么单独做成一个物品？
 * 道路管理器的右键拖拽已经用来 “新建” 了，再加 “改形状” 会和新建抢同一个手势；
 * 分成两个物品之后，右键的含义永远是确定的。
 *
 * 真正的交互在客户端（CurveEditorPlacement），因为 “拖拽中预览” 必须每帧在客户端算；
 * 修改仍然要发 updateLine 请求给服务端校验。
 */
public class CurveEditor extends Item {

    public CurveEditor(Properties properties) {
        super(properties);
    }

    /** 右键方块：不触发方块交互（开箱子、按按钮之类） */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.SUCCESS;
    }

    /** 右键空气：同样只吞掉这次使用，不做别的 */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        return InteractionResultHolder.success(player.getItemInHand(hand));
    }
}
