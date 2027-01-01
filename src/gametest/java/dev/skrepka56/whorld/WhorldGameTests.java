package dev.skrepka56.whorld;

import dev.skrepka56.whorld.DoorData.Site;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("whorld")
@PrefixGameTestTemplate(false)
public final class WhorldGameTests {
    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
    }

    private static void place(GameTestHelper h, ServerPlayer player, Site site, Item item, String name) {
        h.assertTrue(player.level().getBlockState(site.pos().below()).is(Blocks.STONE), "Missing test floor at " + site);
        player.moveTo(site.pos().getX() + 0.5, site.pos().getY(), site.pos().getZ() + 1.5, 0, 0);
        ItemStack stack = new ItemStack(item);
        if (name != null) stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var context = new UseOnContext(player, InteractionHand.MAIN_HAND, hit(site.pos().below()));
        h.assertTrue(stack.useOn(context).consumesAction(), "Item placement failed at " + site);
        h.assertTrue(Doorway.intact(player.serverLevel(), site.pos()), "Door not intact at " + site);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }

    private static void use(GameTestHelper h, ServerPlayer player, BlockPos pos, boolean named) {
        Whorld.LOG.info("Test click {} at {} in {}", h.getTick(), pos, player.level().dimension());
        player.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 1.5, 0, 0);
        var event = new PlayerInteractEvent.RightClickBlock(player, InteractionHand.MAIN_HAND, pos, hit(pos));
        NeoForge.EVENT_BUS.post(event);
        h.assertTrue(event.isCanceled() == named, "Unexpected right click result at " + pos);
    }

    private static void waitFor(GameTestHelper h, boolean done, String reason) {
        // GameTestServer spins as fast as possible. Let async generation run between ticks.
        if (!done) java.util.concurrent.locks.LockSupport.parkNanos(15_000_000L);
        h.assertTrue(done, reason);
    }

    @SuppressWarnings("removal")
    @GameTest(template = "test_pad", timeoutTicks = 8500)
    public static void roundTrip(GameTestHelper h) {
        ServerLevel base = h.getLevel();
        var server = base.getServer();
        server.getPlayerList().setViewDistance(2);
        server.getPlayerList().setSimulationDistance(2);
        double initialBorder = base.getWorldBorder().getSize();
        var data = DoorData.get(server);
        ServerPlayer player = h.makeMockServerPlayerInLevel();
        ServerPlayer guest = h.makeMockServerPlayerInLevel();
        Site oak = new Site(base.dimension(), h.absolutePos(new BlockPos(2, 2, 2)));
        Site iron = new Site(base.dimension(), h.absolutePos(new BlockPos(7, 2, 2)));
        Site copper = new Site(base.dimension(), h.absolutePos(new BlockPos(2, 2, 6)));
        Site plain = new Site(base.dimension(), h.absolutePos(new BlockPos(7, 2, 6)));
        String name = "База/1:запуск";
        boolean previousRun = data.find(name) != null;
        BlockPos marker = new BlockPos(10, 301, 10);
        String other = name + " Б";
        place(h, player, oak, Items.OAK_DOOR, name);
        place(h, player, iron, Items.IRON_DOOR, name);
        place(h, player, copper, Items.COPPER_DOOR, other);
        place(h, player, plain, Items.BIRCH_DOOR, null);
        h.assertTrue(!previousRun ? data.find(name) == null : server.getLevel(data.find(name).key) == null,
            "Placement must be lazy");
        use(h, player, plain.pos(), false);
        use(h, player, oak.pos().above(), true);
        use(h, guest, iron.pos(), true);
        h.startSequence()
            .thenWaitUntil(() -> waitFor(h, player.serverLevel() instanceof RealmLevel, "First entrance timed out"))
            .thenWaitUntil(() -> waitFor(h, guest.serverLevel() instanceof RealmLevel, "Guest entrance timed out"))
            .thenExecute(() -> {
                ServerLevel realm = player.serverLevel();
                h.assertTrue(guest.serverLevel() == realm, "Guests landed in different dimensions");
                if (previousRun) {
                    h.assertTrue(realm.getBlockState(marker).is(Blocks.EMERALD_BLOCK), "Lost blocks on server restart");
                    Whorld.LOG.info("Confirmed cross-process persistence at {}", marker);
                }
                realm.setBlockAndUpdate(marker, Blocks.EMERALD_BLOCK.defaultBlockState());
                server.getPlayerList().remove(guest);
                Site exit = data.at(oak).mirror();
                h.assertTrue(exit != null && exit.level() == realm.dimension(), "Missing return link");
                h.assertTrue(realm.getBlockState(exit.pos()).is(Blocks.OAK_DOOR), "Wrong door material");
                h.assertTrue(Doorway.intact(realm, exit.pos()), "Missing upper half");
                h.assertTrue(realm.getWorldBorder().getSize() == 10000.0 && realm.getWorldBorder().getMinX() == -5000.0
                    && realm.getWorldBorder().getMaxZ() == 5000.0, "Incorrect border");
                h.assertTrue(base.getWorldBorder().getSize() == initialBorder, "Main border changed");
                h.assertTrue(realm.getSeed() == data.find(name).seed && realm.getSeed() != base.getSeed(), "Wrong seed");
                h.assertTrue(!realm.isFlat(), "Inherited flat test world");
                realm.setBlockAndUpdate(exit.pos().above(4), Blocks.DIAMOND_BLOCK.defaultBlockState());
                use(h, player, exit.pos(), true);
            })
            .thenWaitUntil(() -> waitFor(h, player.serverLevel() == base, "First return timed out"))
            .thenExecute(() -> {
                h.assertTrue(player.blockPosition().closerThan(oak.pos(), 2.5), "Wrong origin");
                use(h, player, iron.pos(), true);
            })
            .thenWaitUntil(() -> waitFor(h, player.level().dimension() == data.find(name).key, "Second entrance timed out"))
            .thenExecute(() -> {
                Site a = data.at(oak).mirror(), b = data.at(iron).mirror();
                h.assertTrue(a.level() == b.level() && !a.equals(b), "Wrong pairing of duplicate names");
                h.assertTrue(player.level().getBlockState(b.pos()).is(Blocks.IRON_DOOR), "Not an iron door");
                h.assertTrue(player.level().getBlockState(a.pos().above(4)).is(Blocks.DIAMOND_BLOCK), "Build disappeared");
                var copy = DoorData.load(data.save(new CompoundTag(), base.registryAccess()), base.registryAccess());
                h.assertTrue(copy.at(a) == copy.at(oak) && copy.at(b) == copy.at(iron), "Broken NBT links");
                h.assertTrue(copy.find(name).seed == data.find(name).seed, "Seed lost on NBT roundtrip");
                use(h, player, b.pos().above(), true);
            })
            .thenWaitUntil(() -> waitFor(h, player.serverLevel() == base, "Second return timed out"))
            .thenExecute(() -> {
                h.assertTrue(player.blockPosition().closerThan(iron.pos(), 2.5), "Wrong second origin");
                use(h, player, copper.pos(), true);
            })
            .thenWaitUntil(() -> waitFor(h, player.serverLevel() != base, "Copper entrance timed out"))
            .thenExecute(() -> {
                h.assertTrue(data.find(other).key == player.level().dimension(), "Wrong world");
                h.assertTrue(data.find(name).key != data.find(other).key, "Different names collided");
                h.assertTrue(data.find(name).seed != player.serverLevel().getSeed(), "Seeds collided");
                use(h, player, data.at(copper).mirror().pos(), true);
            })
            .thenWaitUntil(() -> waitFor(h, player.serverLevel() == base, "Copper return timed out"))
            .thenWaitUntil(() -> h.assertTrue(server.getLevel(data.find(name).key) == null, "Idle world not closed"))
            .thenExecute(() -> {
                var cookie = CommonListenerCookie.createInitial(guest.getGameProfile(), false);
                var rejoined = new ServerPlayer(server, base, guest.getGameProfile(), guest.clientInformation());
                Connection link = new Connection(PacketFlow.SERVERBOUND);
                new EmbeddedChannel(link);
                server.getPlayerList().placeNewPlayer(link, rejoined, cookie);
                h.assertTrue(rejoined.level().dimension() == data.find(name).key, "Login missed unloaded dimension");
                Whorld.LOG.info("Rejoined an unloaded dimension");
                server.getPlayerList().remove(rejoined);
                use(h, player, oak.pos(), true);
            })
            .thenWaitUntil(() -> waitFor(h, player.serverLevel() != base, "Reopen timed out"))
            .thenExecute(() -> {
                Site exit = data.at(oak).mirror();
                h.assertTrue(player.level().getBlockState(exit.pos().above(4)).is(Blocks.DIAMOND_BLOCK), "Build lost on unload");
                use(h, player, exit.pos(), true);
            })
            .thenWaitUntil(() -> waitFor(h, player.serverLevel() == base, "Last return timed out"))
            .thenExecute(() -> {
                Site old = data.at(oak).mirror();
                base.destroyBlock(oak.pos().above(), false);
                h.runAfterDelay(1, () -> h.assertTrue(server.getLevel(old.level()).isEmptyBlock(old.pos()),
                    "Removed source left a mirror"));
            })
            .thenIdle(2)
            .thenExecute(() -> {
                h.assertTrue(data.at(oak) == null && data.at(iron) != null, "Wrong cleanup");
                place(h, player, oak, Items.OAK_DOOR, null);
                use(h, player, oak.pos(), false);
            })
            .thenSucceed();
    }
}
