package dev.skrepka56.whorld;

import dev.skrepka56.whorld.mixin.ServerAccess;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.progress.ChunkProgressListener;
import net.minecraft.world.entity.ai.village.VillageSiege;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.PatrolSpawner;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.WorldData;

/** A real ServerLevel backed by the running server's LevelStorageAccess. */
public final class RealmLevel extends ServerLevel {
    private static final ChunkProgressListener SILENT = new ChunkProgressListener() {
        public void updateSpawnPos(ChunkPos pos) {}
        public void onStatusChange(ChunkPos pos, ChunkStatus status) {}
        public void start() {}
        public void stop() {}
    };

    // ChunkMap calls getSeed() during super(), before subclass fields can be initialized.
    private static final class Data extends DerivedLevelData {
        private final long seed;
        Data(WorldData root, long seed) {
            super(root, root.overworldData());
            this.seed = seed;
        }
    }

    RealmLevel(MinecraftServer server, DoorData.Realm realm) {
        super(server, Util.backgroundExecutor(), ((ServerAccess) server).whorld$storage(),
              new Data(server.getWorldData(), realm.seed), realm.key,
              WorldPresets.getNormalOverworld(server.registryAccess()), SILENT,
              false, BiomeManager.obfuscateSeed(realm.seed),
              List.of(new PhantomSpawner(), new PatrolSpawner(), new CatSpawner(), new VillageSiege()),
              false, null);
        getWorldBorder().setCenter(0, 0);
        getWorldBorder().setSize(DoorGrid.WIDTH);
        limitDistance();
    }

    private int view, simulation;

    void limitDistance() {
        var list = getServer().getPlayerList();
        if (view == list.getViewDistance() && simulation == list.getSimulationDistance()) return;
        view = list.getViewDistance();
        simulation = list.getSimulationDistance();
        getChunkSource().setViewDistance(Math.min(7, view));
        getChunkSource().setSimulationDistance(Math.min(5, simulation));
        players().forEach(this::sync);
    }

    void sync(ServerPlayer player) {
        player.connection.send(new ClientboundInitializeBorderPacket(getWorldBorder()));
        player.connection.send(new ClientboundSetChunkCacheRadiusPacket(Math.min(7, view)));
        player.connection.send(new ClientboundSetSimulationDistancePacket(Math.min(5, simulation)));
    }

    @Override public boolean isFlat() { return false; }

    @Override public long getSeed() {
        return ((Data) getLevelData()).seed;
    }
}
