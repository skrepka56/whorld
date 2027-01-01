package dev.skrepka56.whorld.mixin;

import dev.skrepka56.whorld.Whorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DoorBlock.class)
abstract class DoorMixin {
    @Inject(method = "setPlacedBy", at = @At("TAIL"))
    private void whorld$placed(Level world, BlockPos pos, BlockState state, LivingEntity placer,
                               ItemStack stack, CallbackInfo ci) {
        if (world instanceof ServerLevel level) Whorld.placed(level, pos, placer, stack);
    }
}
