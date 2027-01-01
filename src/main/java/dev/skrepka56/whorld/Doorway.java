package dev.skrepka56.whorld;

import dev.skrepka56.whorld.DoorData.Link;
import dev.skrepka56.whorld.DoorData.Site;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

final class Doorway {
    private Doorway() {}

    static Site site(ServerLevel level, BlockPos pos, BlockState state) {
        BlockPos lower = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        return new Site(level.dimension(), lower);
    }

    static boolean intact(ServerLevel level, BlockPos pos) {
        BlockState bottom = level.getBlockState(pos);
        BlockState top = level.getBlockState(pos.above());
        return bottom.getBlock() instanceof DoorBlock && top.is(bottom.getBlock())
            && bottom.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
            && top.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER;
    }

    // Only the first trip builds a door. Never carve into the terrain or an existing build.
    static BlockPos mirror(ServerLevel level, DoorData data, Link link, BlockState template, BlockPos column) {
        Site old = link.mirror();
        if (old != null && intact(level, old.pos())) return old.pos();
        if (old != null) data.remove(old);

        int x = column.getX(), z = column.getZ(), y = level.getMinBuildHeight() + 1;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                y = Math.max(y, level.getHeight(Heightmap.Types.WORLD_SURFACE, x + dx, z + dz));
            }
        }
        BlockPos base = new BlockPos(x, y, z);
        boolean platform = false;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-1, -1, -1), base.offset(1, -1, 1))) {
            if (!safeGround(level, p)) platform = true;
        }
        if (platform) base = base.above();
        if (level.isOutsideBuildHeight(base.above()) || !level.getWorldBorder().isWithinBounds(base)) return null;
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-1, platform ? -1 : 0, -1), base.offset(1, 1, 1))) {
            if (!level.isEmptyBlock(p)) return null;
        }
        if (platform) {
            for (BlockPos p : BlockPos.betweenClosed(base.offset(-1, -1, -1), base.offset(1, -1, 1))) {
                level.setBlock(p.immutable(), Blocks.COBBLESTONE.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        BlockState bottom = template.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER)
            .setValue(DoorBlock.OPEN, false).setValue(DoorBlock.POWERED, false);
        if (!bottom.canSurvive(level, base) || !level.setBlock(base, bottom, Block.UPDATE_ALL)) return null;
        if (!level.setBlock(base.above(), bottom.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL)
                || !intact(level, base)) {
            if (level.getBlockState(base).is(bottom.getBlock())) level.removeBlock(base, false);
            return null;
        }
        data.pair(link, new Site(level.dimension(), base));
        return base;
    }

    // Find a two-block high, dry space with a floor. A blocked exit never destroys a wall.
    static BlockPos landing(ServerLevel level, BlockPos door) {
        BlockState state = level.getBlockState(door);
        Direction front = state.getBlock() instanceof DoorBlock ? state.getValue(DoorBlock.FACING).getOpposite() : Direction.SOUTH;
        Direction[] tries = {front, front.getOpposite(), front.getClockWise(), front.getCounterClockWise()};
        for (int dy : new int[]{0, 1, -1}) {
            for (Direction side : tries) {
                BlockPos pos = door.relative(side).above(dy);
                if (safe(level, pos)) return pos;
            }
        }
        return null;
    }

    static BlockPos spawnLanding(ServerLevel level, BlockPos spawn) {
        if (safe(level, spawn)) return spawn;
        for (BlockPos p : BlockPos.spiralAround(spawn, 6, Direction.EAST, Direction.SOUTH)) {
            BlockPos surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p);
            if (safe(level, surface)) return surface;
        }
        return null;
    }

    private static boolean safe(ServerLevel level, BlockPos pos) {
        if (!level.getWorldBorder().isWithinBounds(pos) || level.isOutsideBuildHeight(pos.above())
                || level.isOutsideBuildHeight(pos.below()) || !safeGround(level, pos.below())) return false;
        if (!clear(level, pos) || !clear(level, pos.above())) return false;
        double x = pos.getX(), y = pos.getY(), z = pos.getZ();
        return level.noCollision(new AABB(x + 0.18, y, z + 0.18, x + 0.82, y + 1.85, z + 0.82));
    }

    private static boolean clear(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getFluidState().isEmpty() && !hazard(state) && !(state.getBlock() instanceof DoorBlock)
            && state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean safeGround(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.isFaceSturdy(level, pos, Direction.UP) && state.getFluidState().isEmpty()
            && !hazard(state) && !state.is(BlockTags.LEAVES);
    }

    private static boolean hazard(BlockState state) {
        return state.is(BlockTags.FIRE) || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK)
            || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.POWDER_SNOW)
            || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.NETHER_PORTAL)
            || state.is(Blocks.END_PORTAL) || state.is(Blocks.END_GATEWAY);
    }
}
