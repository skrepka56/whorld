package dev.skrepka56.whorld.mixin;

import dev.skrepka56.whorld.Whorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockBehaviour.class)
abstract class RemoveMixin {
    @Inject(method = "onRemove", at = @At("HEAD"))
    private void whorld$removed(BlockState old, Level world, BlockPos pos, BlockState replacement,
                                boolean moving, CallbackInfo ci) {
        if ((Object) this instanceof DoorBlock && world instanceof ServerLevel level
                && !(replacement.getBlock() instanceof DoorBlock)
                && old.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER) {
            Whorld.removed(level, pos);
        }
    }
}
