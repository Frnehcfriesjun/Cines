package com.gy.cines.item;

import com.gy.cines.Cines;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 物品注册。
 *
 * DeferredRegister 是 NeoForge 的注册方式：
 * 先声明 “我要注册一个叫 xxx 的物品”，真正的注册发生在合适的时机（注册事件期间）。
 * 所以静态字段只是占位，游戏里用 ModItems.ROAD_MANAGER.get() 拿到实际对象。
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

    private ModItems() {
    }

    /** 在 Mod 主类的构造方法里调用一次 */
    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
    }
}
