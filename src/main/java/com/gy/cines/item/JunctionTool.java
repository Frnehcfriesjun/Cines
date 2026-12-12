package com.gy.cines.item;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 路口配置器（cines:junction_tool）。
 *
 * 拿起它右键点一个路口，就能改这个路口自己的数据：停止线距离、人行道宽度、
 * 是否画斑马线、是否画路口走向标，以及这个路口有没有红绿灯、灯的相位和位置。
 *
 * 和另外几个编辑物品一样，这个类只负责把右键吞掉，真正的交互在客户端 JunctionPlacement，
 * 写入仍然要服务端校验。
 */
public class JunctionTool extends Item {

    public JunctionTool(Properties properties) {
        super(properties);
    }

    /** 这个物品只做路口配置，左键不能拆方块 */
    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return false;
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
