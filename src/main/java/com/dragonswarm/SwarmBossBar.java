package com.dragonswarm;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

/** The single boss bar: "Ender Dragons: N", fill = alive / totalSpawned. */
public final class SwarmBossBar {
    private final ServerBossEvent event = new ServerBossEvent(
            java.util.UUID.randomUUID(),
            Component.literal("Ender Dragons: 0"),
            BossEvent.BossBarColor.PINK,
            BossEvent.BossBarOverlay.PROGRESS);

    public void update(MinecraftServer server, ServerLevel end, int alive, int totalSpawned) {
        event.setName(Component.literal("Ender Dragons: " + alive));
        event.setProgress(totalSpawned > 0 ? Math.max(0f, Math.min(1f, (float) alive / totalSpawned)) : 0f);
        event.setVisible(totalSpawned > 0);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.level() == end) event.addPlayer(p);
            else event.removePlayer(p);
        }
    }

    public void clear() {
        event.removeAllPlayers();
    }
}
