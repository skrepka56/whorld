package dev.skrepka56.whorld;

import dev.skrepka56.whorld.DoorData.Link;
import dev.skrepka56.whorld.DoorData.Realm;
import dev.skrepka56.whorld.DoorData.Site;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Bounded work on the server thread. Vanilla's chunk workers do the terrain generation. */
final class Travel {
    private static final int TIMEOUT = 20 * 90;
    private static final TicketType<UUID> TICKET = TicketType.create("whorld", UUID::compareTo, TIMEOUT + 20);
    private static final String RETURN = "whorld_last_entry";
    private final MinecraftServer server;
    private final DoorData data;
    final RealmManager realms;
    private final ArrayDeque<Request> queue = new ArrayDeque<>();
    private final Set<UUID> waiting = new HashSet<>();
    private Journey active;

    Travel(MinecraftServer server, DoorData data) {
        this.server = server;
        this.data = data;
        realms = new RealmManager(server, data);
    }

    private record Request(ServerPlayer player, Site origin, Link link) {
        boolean rescue() { return link == null; }
    }

    private record Journey(Request request, ServerLevel level, BlockPos center, boolean entering,
                           ChunkPos chunk, int start) {
        boolean ready() {
            for (int x = chunk.x - 1; x <= chunk.x + 1; x++) {
                for (int z = chunk.z - 1; z <= chunk.z + 1; z++) {
                    if (level.getChunkSource().getChunkNow(x, z) == null) return false;
                }
            }
            return true;
        }

        void release() {
            level.getChunkSource().removeRegionTicket(TICKET, chunk, 1, request.player.getUUID());
        }
    }

    void request(ServerPlayer player, Site origin, Link link) {
        if (player.isPassenger() || player.isVehicle() || player.isSleeping()) {
            tell(player, "Перед переходом встаньте и спешьтесь.");
            return;
        }
        if (!waiting.add(player.getUUID())) return;
        queue.addLast(new Request(player, origin, link));
        tell(player, link == null ? "Возвращение к точке появления…" : "Подготовка прохода «" + link.name + "»…");
    }

    private boolean valid(Request r) {
        ServerPlayer p = r.player;
        if (!p.isAlive() || p.isRemoved() || p.hasDisconnected() || p.isSleeping() || p.isPassenger()
                || p.isVehicle() || p.level().dimension() != r.origin.level()) return false;
        if (r.rescue()) return true;
        return p.distanceToSqr(Vec3.atCenterOf(r.origin.pos())) <= 64
            && data.at(r.origin) == r.link && Doorway.intact(p.serverLevel(), r.origin.pos());
    }

    private Journey begin(Request r) {
        Site destination;
        boolean entering = false;
        if (r.rescue()) {
            destination = new Site(Level.OVERWORLD, server.overworld().getSharedSpawnPos());
        } else if (r.origin.equals(r.link.mirror())) {
            destination = r.link.source;
        } else {
            Realm realm = data.open(r.link.name);
            if (realm.key == r.origin.level()) {
                // A new door with the current world's name can recover the player's previous way out.
                CompoundTag saved = r.player.getPersistentData().getCompound(RETURN);
                if (!realm.key.location().toString().equals(saved.getString("from"))) {
                    tell(r.player, "Вы уже в этом мире. Для выхода используйте /whorld spawn");
                    return null;
                }
                destination = Site.read(saved);
            } else {
                entering = true;
                var column = data.reserve(r.link, realm);
                destination = new Site(realm.key, new BlockPos(column.x(), 0, column.z()));
            }
        }
        ServerLevel level = realms.resolve(destination.level());
        if (level == null || !level.getWorldBorder().isWithinBounds(destination.pos())) {
            tell(r.player, "Выход недоступен. Из мира двери можно выйти через /whorld spawn");
            return null;
        }
        ChunkPos chunk = new ChunkPos(destination.pos());
        level.getChunkSource().addRegionTicket(TICKET, chunk, 1, r.player.getUUID());
        return new Journey(r, level, destination.pos(), entering, chunk, server.getTickCount());
    }

    private void arrive(Journey trip) {
        Request r = trip.request;
        ServerPlayer player = r.player;
        ServerLevel level = trip.level;
        BlockPos door = trip.center;
        if (trip.entering) {
            door = Doorway.mirror(level, data, r.link, player.serverLevel().getBlockState(r.origin.pos()), door);
            if (door == null) {
                tell(player, "Для обратной двери нет свободного места.");
                return;
            }
        } else if (!r.rescue() && r.origin.equals(r.link.mirror()) && !Doorway.intact(level, door)) {
            data.remove(r.link.source);
            tell(player, "Исходная дверь сломана. Для выхода используйте /whorld spawn");
            return;
        }
        BlockPos landing = r.rescue() ? Doorway.spawnLanding(level, door) : Doorway.landing(level, door);
        if (landing == null) {
            tell(player, "Выход перекрыт. Освободите место рядом с дверью или используйте /whorld spawn");
            return;
        }
        float yaw = r.rescue() ? level.getSharedSpawnAngle()
            : (float) Math.toDegrees(Math.atan2(landing.getX() - door.getX(), door.getZ() - landing.getZ()));
        player.teleportTo(level, landing.getX() + 0.5, landing.getY(), landing.getZ() + 0.5, yaw, 0);
        if (player.serverLevel() != level) {
            tell(player, "Сервер отменил переход.");
            return;
        }
        player.fallDistance = 0;
        player.setDeltaMovement(Vec3.ZERO);
        level.getChunkSource().addRegionTicket(TicketType.POST_TELEPORT, new ChunkPos(landing), 1, player.getId());
        if (trip.entering) {
            CompoundTag tag = r.origin.tag();
            tag.putString("from", level.dimension().location().toString());
            player.getPersistentData().put(RETURN, tag);
        }
        Realm current = data.find(level.dimension());
        tell(player, current == null ? "Вы вернулись" : "Мир «" + current.name + "»");
    }

    void tick() {
        if (server.getTickCount() % 20 == 0) realms.sweep(active == null ? null : active.level);
        if (active == null && queue.isEmpty()) return;
        Request r = active == null ? queue.removeFirst() : active.request;
        boolean keep = false;
        try {
            if (!valid(r)) {
                if (!r.player.hasDisconnected()) tell(r.player, "Переход отменён.");
                return;
            }
            if (active == null) active = begin(r);
            if (active == null) return;
            if (active.ready()) {
                arrive(active);
            } else if (server.getTickCount() - active.start > TIMEOUT) {
                tell(r.player, "Мир ещё не загрузился. Повторите попытку.");
            } else {
                keep = true;
            }
        } catch (RuntimeException e) {
            Whorld.LOG.error("Door travel failed at {}", r.origin, e);
            tell(r.player, "Не удалось открыть проход. Проверьте журнал сервера.");
        } finally {
            if (!keep) {
                if (active != null) active.release();
                active = null;
                waiting.remove(r.player.getUUID());
            }
        }
    }

    static void tell(ServerPlayer p, String message) {
        p.displayClientMessage(Component.literal(message), true);
    }
}
