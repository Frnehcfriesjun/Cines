package com.gy.cines.item;

import com.gy.cines.Cines;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 物品注册。
 *
 * DeferredRegister 是 NeoForge 的注册方式：
 * 先声明 “我要注册一个叫 xxx 的物品”，真正的注册发生在合适的时机（注册事件期间）。
 * 所以静态字段只是占位，游戏里用 ModItems.ROAD_MANAGER.get() 拿到实际对象。
 *
 * 三个物品（道路管理器 / 曲线编辑器 / 道路删除器）都挂在自建的创造模式页签里，
 * 方便直接拿出来测试。
 */
public final class ModItems {

    public static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(Cines.MODID);

    /** 道路管理器：手持时进入道路编辑模式 */
    public static final DeferredItem<RoadManager> ROAD_MANAGER =
            ITEMS.registerItem(
                    "road_manager",
                    RoadManager::new,
                    new Item.Properties().stacksTo(1)
            );

    /** 曲线编辑器：手持时拖动一条已有道路的控制点 */
    public static final DeferredItem<CurveEditor> CURVE_EDITOR =
            ITEMS.registerItem(
                    "curve_editor",
                    CurveEditor::new,
                    new Item.Properties().stacksTo(1)
            );

    /** 道路删除器：手持时右键点一下道路就删掉它 */
    public static final DeferredItem<RoadEraser> ROAD_ERASER =
            ITEMS.registerItem(
                    "road_eraser",
                    RoadEraser::new,
                    new Item.Properties().stacksTo(1)
            );

    /** POI 工具：右键把 POI 放到最近的道路节点上，或编辑已有的 POI */
    public static final DeferredItem<PoiTool> POI_TOOL =
            ITEMS.registerItem(
                    "poi_tool",
                    PoiTool::new,
                    new Item.Properties().stacksTo(1)
            );

    /** 路口配置器：右键点路口，改这个路口自己的附属物和红绿灯 */
    public static final DeferredItem<JunctionTool> JUNCTION_TOOL =
            ITEMS.registerItem(
                    "junction_tool",
                    JunctionTool::new,
                    new Item.Properties().stacksTo(1)
            );

    /** 创造模式物品栏页签，所有编辑物品都放在这里 */
    public static final DeferredRegister<CreativeModeTab> CREATIVE_TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Cines.MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB =
            CREATIVE_TABS.register("main", () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.cines"))
                    .icon(() -> new ItemStack(ROAD_MANAGER.get()))
                    .displayItems((parameters, output) -> {
                        output.accept(ROAD_MANAGER.get());
                        output.accept(CURVE_EDITOR.get());
                        output.accept(ROAD_ERASER.get());
                        output.accept(POI_TOOL.get());
                        output.accept(JUNCTION_TOOL.get());
                    })
                    .build());

    private ModItems() {
    }

    /**
     * 手上（主手或副手）是不是任何一个 Cines 编辑物品。
     *
     * 渲染时用它决定要不要画道路节点：不拿工具的时候节点应该藏起来，
     * 平时的画面才干净。
     */
    public static boolean isHoldingTool(Player player) {
        return player != null
                && (isTool(player.getMainHandItem())
                || isTool(player.getOffhandItem()));
    }

    public static boolean isTool(ItemStack stack) {
        return stack.is(ROAD_MANAGER.get())
                || stack.is(CURVE_EDITOR.get())
                || stack.is(ROAD_ERASER.get())
                || stack.is(POI_TOOL.get())
                || stack.is(JUNCTION_TOOL.get());
    }

    /** 在 Mod 主类的构造方法里调用一次 */
    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        CREATIVE_TABS.register(modEventBus);
    }
}
