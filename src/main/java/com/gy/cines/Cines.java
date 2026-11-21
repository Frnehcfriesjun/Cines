package com.gy.cines;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModContainer;

@Mod(Cines.MODID)
public class Cines {
    public static final String MODID = "cines";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Cines(IEventBus modEventBus, ModContainer modContainer) {
    }
}
