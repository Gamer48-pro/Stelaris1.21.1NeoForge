package net.livingseasons.mixin;

import net.livingseasons.LivingSeasons;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** In winter, rain falls as snow wherever a biome has precipitation. */
@Mixin(Biome.class)
public abstract class BiomeMixin {
    @Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
    private void livingseasons$winterSnow(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
        if (LivingSeasons.season(LivingSeasons.clientDay) == 3 && ((Biome) (Object) this).hasPrecipitation()) {
            cir.setReturnValue(Biome.Precipitation.SNOW);
        }
    }
}
