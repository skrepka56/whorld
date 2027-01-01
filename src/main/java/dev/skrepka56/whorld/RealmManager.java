package dev.skrepka56.whorld;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.BorderChangeListener;
import net.minecraft.world.level.border.WorldBorder;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.world.chunk.ForcedChunkManager;
import net.neoforged.neoforge.event.level.LevelEvent;

final class RealmManager {
    static final int EMPTY_SECONDS = 60;
    private final MinecraftServer server;
    private final DoorData data;
    private final Map<RealmLevel, Integer> idle = new HashMap<>();

    RealmManager(MinecraftServer server, DoorData data) {
        this.server = server;
        this.data = data;
        // PlayerList broadcasts main-border changes to every dimension, including ours.
        server.overworld().getWorldBorder().addListener(new BorderChangeListener() {
            @Override public void onBorderSizeSet(WorldBorder b, double size) { refresh(); }
            @Override public void onBorderSizeLerping(WorldBorder b, double a, double end, long ms) { refresh(); }
            @Override public void onBorderCenterSet(WorldBorder b, double x, double z) { refresh(); }
            @Override public void onBorderSetWarningTime(WorldBorder b, int time) { refresh(); }
            @Override public void onBorderSetWarningBlocks(WorldBorder b, int blocks) { refresh(); }
            @Override public void onBorderSetDamagePerBlock(WorldBorder b, double damage) {}
            @Override public void onBorderSetDamageSafeZOne(WorldBorder b, double safe) {}

            private void refresh() {
                for (RealmLevel level : idle.keySet()) {
                    for (var player : level.players()) {
                        player.connection.send(new ClientboundInitializeBorderPacket(level.getWorldBorder()));
                    }
                }
            }
        });
    }

    @SuppressWarnings("deprecation")
    ServerLevel resolve(ResourceKey<Level> key) {
        ServerLevel loaded = server.getLevel(key);
        if (loaded != null) return loaded;
        DoorData.Realm realm = data.find(key);
        if (realm == null) return null;
        if (!server.isSameThread()) throw new IllegalStateException("Off-thread dimension creation");
        RealmLevel level = new RealmLevel(server, realm);
        server.forgeGetWorldMap().put(key, level);
        server.markWorldsDirty();
        idle.put(level, 0);
        NeoForge.EVENT_BUS.post(new LevelEvent.Load(level));
        return level;
    }

    // One world per second at most. Wait for vanilla to release all chunks and tickets.
    void sweep(ServerLevel pending) {
        RealmLevel toClose = null;
        for (var entry : idle.entrySet()) {
            RealmLevel level = entry.getKey();
            level.limitDistance();
            if (level == pending || !level.players().isEmpty() || ForcedChunkManager.hasForcedChunks(level)) {
                entry.setValue(0);
                continue;
            }
            int seconds = entry.getValue() + 1;
            entry.setValue(seconds);
            if (seconds >= EMPTY_SECONDS && level.getChunkSource().getLoadedChunksCount() == 0) {
                toClose = level;
            }
        }
        if (toClose != null) unload(toClose);
    }

    @SuppressWarnings("deprecation")
    private void unload(RealmLevel level) {
        if (level.noSave()) return;
        try {
            level.save(null, true, false);
        } catch (RuntimeException e) {
            idle.put(level, 0);
            Whorld.LOG.error("Keeping dimension loaded after save failure {}", level.dimension(), e);
            return;
        }
        idle.remove(level);
        server.forgeGetWorldMap().remove(level.dimension(), level);
        server.markWorldsDirty();
        NeoForge.EVENT_BUS.post(new LevelEvent.Unload(level));
        try {
            level.close();
        } catch (IOException e) {
            Whorld.LOG.error("Could not close dimension {}", level.dimension(), e);
        }
    }
}
