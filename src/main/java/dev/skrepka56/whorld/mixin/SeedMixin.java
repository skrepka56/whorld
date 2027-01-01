package dev.skrepka56.whorld.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.skrepka56.whorld.RealmLevel;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
abstract class SeedMixin {
    // StructureCheck and RandomSequences otherwise capture the main save's seed.
    @ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/levelgen/WorldOptions;seed()J"))
    private long whorld$structureSeed(long original) {
        return (Object) this instanceof RealmLevel realm ? realm.getSeed() : original;
    }
}
