package dev.skrepka56.whorld;

import com.mojang.logging.LogUtils;
import dev.skrepka56.whorld.DoorData.Link;
import dev.skrepka56.whorld.DoorData.Site;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetSimulationDistancePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

@Mod("whorld")
public final class Whorld {
    static final Logger LOG = LogUtils.getLogger();
    private static Session current;

    private static final class Session {
        final MinecraftServer server;
        final DoorData data;
        final Travel travel;
        final Map<Site, Link> removals = new HashMap<>();

        Session(MinecraftServer server) {
            this.server = server;
            this.data = DoorData.get(server);
            this.travel = new Travel(server, data);
        }
    }

    public Whorld() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener((ServerStartedEvent e) -> session(e.getServer()));
        bus.addListener((ServerStoppedEvent e) -> current = null);
        bus.addListener(Whorld::tick);
        bus.addListener(EventPriority.LOWEST, Whorld::use);
        bus.addListener(Whorld::drops);
        bus.addListener((ChunkEvent.Load e) -> {
            if (e.getLevel() instanceof RealmLevel level && level.getServer().isSameThread()) {
                session(level.getServer()).data.chunkLoaded(level.dimension(), e.getChunk().getPos());
            }
        });
        bus.addListener(Whorld::commands);
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> sync(e, false));
        bus.addListener((PlayerEvent.PlayerRespawnEvent e) -> sync(e, true));
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> sync(e, isRealm(e.getFrom())));
    }

    private static Session session(MinecraftServer server) {
        if (current == null || current.server != server) current = new Session(server);
        return current;
    }

    static boolean isRealm(ResourceKey<Level> key) {
        return key != null && key.location().getNamespace().equals("whorld")
            && key.location().getPath().matches("w_[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    public static void restore(MinecraftServer server, ResourceKey<Level> key) {
        if (isRealm(key) && server.getLevel(key) == null) session(server).travel.realms.resolve(key);
    }

    public static void placed(ServerLevel level, BlockPos pos, LivingEntity placer, ItemStack stack) {
        if (!level.getServer().isSameThread()) return;
        Component custom = stack.get(DataComponents.CUSTOM_NAME);
        String name = DoorNames.key(custom == null ? null : custom.getString());
        if (name.equalsIgnoreCase(stack.getItem().getDescription().getString())) name = "";
        Session s = session(level.getServer());
        Site site = new Site(level.dimension(), pos);
        s.data.place(site, name);
        if (!name.isEmpty() && placer instanceof ServerPlayer player) {
            Travel.tell(player, "Дверь «" + name + "» · ПКМ для перехода");
        }
    }

    public static void removed(ServerLevel level, BlockPos pos) {
        if (current == null || current.server != level.getServer() || !level.getServer().isSameThread()) return;
        Site site = new Site(level.dimension(), pos);
        Link link = current.data.at(site);
        // Keep metadata through the drop event, even when breaking the upper half.
        if (link != null) current.removals.put(site, link);
    }

    private static void drops(BlockDropsEvent event) {
        if (!(event.getState().getBlock() instanceof DoorBlock)) return;
        Site site = Doorway.site(event.getLevel(), event.getPos(), event.getState());
        Link link = session(event.getLevel().getServer()).data.at(site);
        if (link == null) return;
        var item = event.getState().getBlock().asItem();
        if (site.equals(link.mirror())) {
            event.getDrops().removeIf(drop -> drop.getItem().is(item));
        } else {
            for (var drop : event.getDrops()) {
                if (drop.getItem().is(item)) drop.getItem().set(DataComponents.CUSTOM_NAME, Component.literal(link.name));
            }
        }
    }

    private static void use(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isShiftKeyDown() || player.isSpectator()) return;
        ServerLevel level = player.serverLevel();
        BlockState state = level.getBlockState(event.getPos());
        if (!(state.getBlock() instanceof DoorBlock)) return;
        Session s = session(level.getServer());
        Site site = Doorway.site(level, event.getPos(), state);
        Link link = s.data.at(site);
        if (link == null || !Doorway.intact(level, site.pos())) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        s.travel.request(player, site, link);
    }

    private static void tick(ServerTickEvent.Post event) {
        Session s = session(event.getServer());
        if (!s.removals.isEmpty()) {
            s.removals.forEach((site, old) -> {
                if (s.data.at(site) == old) s.data.remove(site);
            });
            s.removals.clear();
        }
        s.data.cleanMirrors(event.getServer());
        s.travel.tick();
    }

    private static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("whorld").then(Commands.literal("spawn")
            .executes(ctx -> {
                ServerPlayer p = ctx.getSource().getPlayerOrException();
                if (!(p.serverLevel() instanceof RealmLevel)) {
                    Travel.tell(p, "Эта команда доступна только в мирах за дверью.");
                    return 0;
                }
                session(p.serverLevel().getServer()).travel.request(p, new Site(p.level().dimension(), p.blockPosition()), null);
                return 1;
            })));
    }

    private static void sync(PlayerEvent event, boolean reset) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        if (p.serverLevel() instanceof RealmLevel level) {
            level.sync(p);
        } else if (reset) {
            var list = p.serverLevel().getServer().getPlayerList();
            p.connection.send(new ClientboundSetChunkCacheRadiusPacket(list.getViewDistance()));
            p.connection.send(new ClientboundSetSimulationDistancePacket(list.getSimulationDistance()));
        }
    }
}
