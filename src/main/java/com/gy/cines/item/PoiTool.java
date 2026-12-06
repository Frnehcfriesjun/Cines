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
 * POI 工具（cines:poi_tool）。
 *
 * 右手拿起它，右键点道路附近的方块：
 * - 会自动吸到最近的道路节点上（POI 只放在节点上）；
 * - 这个节点还没有 POI 就打开新建界面，已经有一个就打开它的属性界面。
 *
 * 和另外几个编辑物品一样，这个类只负责把右键吞掉，
 * 真正的交互在客户端 PoiPlacement，写入仍然要服务端校验。
 */
public class PoiTool extends Item {

    public PoiTool(Properties properties) {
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
