package com.gy.cines;

import com.gy.cines.item.ModItems;
import software.bernie.geckolib.GeckoLib;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;

@Mod(Cines.MODID)
public class Cines {
    public static final String MODID = "cines";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Cines(IEventBus modEventBus, ModContainer modContainer) {
        // 物品注册：必须挂在 mod 事件总线上，注册事件期间才会真正执行
        ModItems.register(modEventBus);

        // GeckoLib: vehicle geo model / renderer base classes.
        new GeckoLib(modEventBus);

        // 服务端配置：交通开关 / 密度，跟着存档保存在 serverconfig/cines-server.toml
        modContainer.registerConfig(ModConfig.Type.SERVER, CinesConfig.SPEC);
    }
}
