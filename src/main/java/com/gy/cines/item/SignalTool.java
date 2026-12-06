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
 * 信号灯配置器（cines:signal_tool）。
 *
 * 拿起它右键点一个红绿灯，就能单独改这个路口的相位（绿灯 / 黄灯时长、相位偏移、
 * 两组相位是否互换）和灯的位置（横向 / 纵向偏移、灯杆高度）。
 *
 * 和另外几个编辑物品一样，这个类只负责把右键吞掉，真正的交互在客户端 SignalPlacement，
 * 写入仍然要服务端校验。
 */
public class SignalTool extends Item {

    public SignalTool(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        return InteractionResultHolder.success(player.getItemInHand(hand));
    }
}
