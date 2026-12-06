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
 * 道路删除器（cines:road_eraser）。
 *
 * 手持时右键点一下道路就删掉它，不用先打开属性面板再点删除。
 * 一次只删点中的那一段，路口 / 相邻的车道不受影响。
 *
 * 真正的交互在客户端（RoadEraserPlacement）：判断 “指着哪条路” 必须在客户端做；
 * 删除仍然要发 removeLine 请求给服务端校验。
 *
 * 和另外两个物品一样，这个类只负责把右键吞掉，
 * 避免手持删除器时右键跑去开箱子、放方块。
 */
public class RoadEraser extends Item {

    public RoadEraser(Properties properties) {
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
