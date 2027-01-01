package dev.skrepka56.whorld;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;

/** Owned by the root save. Only the server thread mutates this index. */
final class DoorData extends SavedData {
    static final Factory<DoorData> FACTORY = new Factory<>(DoorData::new, DoorData::load, null);
    private final Map<String, Realm> names = new HashMap<>();
    private final Map<ResourceKey<Level>, Realm> worlds = new HashMap<>();
    private final Map<Site, Link> entrances = new HashMap<>();
    private final Map<Site, Link> mirrors = new HashMap<>();

    // Never force-load a remote world just to remove an orphaned return door.
    private record Area(ResourceKey<Level> level, ChunkPos chunk) {}
    private final Map<Area, Set<Site>> retired = new HashMap<>();
    private final Set<Site> checkLoaded = new HashSet<>();

    private void retire(Site site) {
        retired.computeIfAbsent(new Area(site.level, new ChunkPos(site.pos)), k -> new HashSet<>()).add(site);
        checkLoaded.add(site);
    }

    private void forget(Site site) {
        Area area = new Area(site.level, new ChunkPos(site.pos));
        Set<Site> sites = retired.get(area);
        if (sites != null && sites.remove(site)) {
            if (sites.isEmpty()) retired.remove(area);
            setDirty();
        }
    }

    void chunkLoaded(ResourceKey<Level> level, ChunkPos chunk) {
        if (retired.isEmpty()) return;
        var sites = retired.get(new Area(level, chunk));
        if (sites != null) checkLoaded.addAll(sites);
    }

    void cleanMirrors(MinecraftServer server) {
        if (checkLoaded.isEmpty()) return;
        var pending = Set.copyOf(checkLoaded);
        checkLoaded.clear();
        for (Site site : pending) {
            var level = server.getLevel(site.level);
            if (level == null || level.getChunkSource().getChunkNow(site.pos.getX() >> 4, site.pos.getZ() >> 4) == null) continue;
            var sites = retired.get(new Area(site.level, new ChunkPos(site.pos)));
            if (sites == null || !sites.contains(site)) continue;
            if (at(site) == null && Doorway.intact(level, site.pos)) {
                level.setBlock(site.pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
            }
            forget(site);
        }
    }

    static DoorData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "whorld");
    }

    record Site(ResourceKey<Level> level, BlockPos pos) {
        Site {
            pos = pos.immutable();
        }

        CompoundTag tag() {
            CompoundTag tag = new CompoundTag();
            tag.putString("world", level.location().toString());
            tag.putLong("pos", pos.asLong());
            return tag;
        }

        static Site read(CompoundTag tag) {
            return new Site(key(tag.getString("world")), BlockPos.of(tag.getLong("pos")));
        }
    }

    static final class Realm {
        final String name;
        final ResourceKey<Level> key;
        final long seed;
        private int nextSlot;

        Realm(String name, ResourceKey<Level> key, long seed, int nextSlot) {
            this.name = name;
            this.key = key;
            this.seed = seed;
            this.nextSlot = nextSlot;
        }
    }

    static final class Link {
        final Site source;
        final String name;
        private int slot = -1;
        private Site mirror;

        Link(Site source, String name) {
            this.source = source;
            this.name = name;
        }

        Site mirror() { return mirror; }
    }

    private static ResourceKey<Level> key(String id) {
        return ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(id));
    }

    Realm find(ResourceKey<Level> key) { return worlds.get(key); }
    Realm find(String name) { return names.get(name); }

    Realm open(String name) {
        Realm previous = names.get(name);
        if (previous != null) return previous;
        // Never interpret player input as a path or a registry identifier.
        UUID id = UUID.randomUUID();
        Realm realm = new Realm(name, key("whorld:w_" + id), id.getMostSignificantBits() ^ id.getLeastSignificantBits(), 0);
        register(realm);
        setDirty();
        return realm;
    }

    private void register(Realm realm) {
        names.put(realm.name, realm);
        worlds.put(realm.key, realm);
    }

    Link at(Site site) {
        Link source = entrances.get(site);
        return source == null ? mirrors.get(site) : source;
    }

    void place(Site site, String name) {
        remove(site);
        forget(site);
        if (!name.isEmpty()) {
            entrances.put(site, new Link(site, name));
            setDirty();
        }
    }

    void remove(Site site) {
        Link source = entrances.remove(site);
        if (source != null) {
            if (source.mirror != null) {
                mirrors.remove(source.mirror);
                retire(source.mirror);
            }
            setDirty();
        }
        Link mirror = mirrors.remove(site);
        if (mirror != null) {
            // Keep the slot so the next visit can restore a broken return door.
            mirror.mirror = null;
            setDirty();
        }
    }

    DoorGrid.Column reserve(Link link, Realm realm) {
        if (link.slot == -1) {
            if (realm.nextSlot >= DoorGrid.MAX_SLOTS) throw new IllegalStateException("Door grid is full");
            link.slot = realm.nextSlot++;
            setDirty();
        }
        return DoorGrid.column(link.slot);
    }

    void pair(Link link, Site mirror) {
        if (entrances.get(link.source) != link || at(mirror) != null) {
            throw new IllegalStateException("Door was replaced");
        }
        if (link.mirror != null) mirrors.remove(link.mirror);
        link.mirror = mirror;
        mirrors.put(mirror, link);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        root.putInt("format", 1);
        ListTag rooms = new ListTag();
        for (Realm realm : names.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("name", realm.name);
            tag.putString("id", realm.key.location().toString());
            tag.putLong("seed", realm.seed);
            tag.putInt("next", realm.nextSlot);
            rooms.add(tag);
        }
        root.put("realms", rooms);
        ListTag doors = new ListTag();
        for (Link link : entrances.values()) {
            CompoundTag tag = link.source.tag();
            tag.putString("name", link.name);
            tag.putInt("slot", link.slot);
            if (link.mirror != null) tag.put("mirror", link.mirror.tag());
            doors.add(tag);
        }
        root.put("doors", doors);
        ListTag orphans = new ListTag();
        for (var sites : retired.values()) for (Site site : sites) orphans.add(site.tag());
        root.put("retired", orphans);
        return root;
    }

    static DoorData load(CompoundTag root, HolderLookup.Provider registries) {
        DoorData data = new DoorData();
        for (Tag entry : root.getList("realms", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) entry;
            ResourceKey<Level> key = key(tag.getString("id"));
            if (Whorld.isRealm(key)) {
                data.register(new Realm(tag.getString("name"), key, tag.getLong("seed"), tag.getInt("next")));
            }
        }
        for (Tag entry : root.getList("doors", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) entry;
            Link link = new Link(Site.read(tag), tag.getString("name"));
            link.slot = tag.getInt("slot");
            data.entrances.put(link.source, link);
            if (tag.contains("mirror", Tag.TAG_COMPOUND)) {
                Site mirror = Site.read(tag.getCompound("mirror"));
                Realm realm = data.find(link.name);
                if (realm != null && mirror.level().equals(realm.key)) {
                    link.mirror = mirror;
                    data.mirrors.put(mirror, link);
                }
            }
        }
        for (Tag entry : root.getList("retired", Tag.TAG_COMPOUND)) {
            Site site = Site.read((CompoundTag) entry);
            if (data.find(site.level()) != null) data.retire(site);
        }
        return data;
    }
}
