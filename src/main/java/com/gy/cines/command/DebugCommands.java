package com.gy.cines.command;

import com.gy.cines.data.LineSegment;
import com.gy.cines.server.data.CinesDataManager;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.UUID;

@EventBusSubscriber(modid = "cines")
public class DebugCommands {

    @SubscribeEvent
    public static void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("cines")
                        .then(Commands.literal("addline")
                                .requires(source -> source.hasPermission(2))
                                .executes(context -> {
                                    ServerPlayer player =
                                            context.getSource().getPlayerOrException();

                                    ServerLevel level = player.serverLevel();

                                    Vec3 start = player.position().add(0, 1, 0);
                                    Vec3 end = start.add(
                                            player.getLookAngle().scale(10)
                                    );

                                    UUID id = UUID.randomUUID();

                                    LineSegment line = LineSegment.straight(
                                            start,
                                            end,
                                            0.2F,
                                            0xFF00FFFF,
                                            id
                                    );

                                    CinesDataManager data =
                                            CinesDataManager.get(level);

                                    data.addLine(level, line);

                                    context.getSource().sendSuccess(
                                            () -> Component.literal(
                                                    "Added LineSegment: " + id
                                            ),
                                            false
                                    );

                                    return 1;
                                })
                        )
                        .then(Commands.literal("traffic")
                                .requires(source -> source.hasPermission(0))
                                .executes(context -> {
                                    int count = com.gy.cines.traffic.TrafficSimulation.vehicleCount();
                                    boolean running = com.gy.cines.traffic.TrafficSimulation.isRunning();
                                    boolean enabled = com.gy.cines.traffic.TrafficSimulation.isEnabled();
                                    int density = com.gy.cines.traffic.TrafficSimulation.densityPercent();
                                    int maxVehicles = com.gy.cines.traffic.TrafficSimulation.maxVehicles();

                                    context.getSource().sendSuccess(
                                            () -> Component.literal(
                                                    "Traffic simulation: running=" + running
                                                            + ", enabled=" + enabled
                                                            + ", density=" + density + "%"
                                                            + ", maxVehicles=" + maxVehicles
                                                            + ", vehicles=" + count
                                            ),
                                            false
                                    );

                                    return count;
                                })
                        )
                        .then(Commands.literal("removeline")
                                .requires(source -> source.hasPermission(2))
                                .then(Commands.argument(
                                                        "id",
                                                        StringArgumentType.word()
                                                )
                                                .executes(context -> {
                                                    ServerPlayer player =
                                                            context.getSource()
                                                                    .getPlayerOrException();

                                                    ServerLevel level =
                                                            player.serverLevel();

                                                    UUID id = UUID.fromString(
                                                            StringArgumentType.getString(
                                                                    context,
                                                                    "id"
                                                            )
                                                    );

                                                    boolean removed =
                                                            CinesDataManager.get(level)
                                                                    .removeLine(level, id);

                                                    context.getSource().sendSuccess(
                                                            () -> Component.literal(
                                                                    removed
                                                                            ? "Removed LineSegment: " + id
                                                                            : "LineSegment not found: " + id
                                                            ),
                                                            false
                                                    );

                                                    return removed ? 1 : 0;
                                                })
                                )
                        )
        );
    }
}