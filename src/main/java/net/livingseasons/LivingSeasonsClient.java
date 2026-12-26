package net.livingseasons;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.FoliageColor;
import net.minecraft.world.level.GrassColor;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = LivingSeasons.ID, dist = Dist.CLIENT)
public class LivingSeasonsClient {
    private static final int[] AUTUMN = {0xD8B12E, 0xD9751E, 0xB83A22, 0x8A5A2B};
    private int shown = -1;

    public LivingSeasonsClient(IEventBus modBus) {
        modBus.addListener(this::colors);
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::fog);
    }

    private static int season() {
        return LivingSeasons.season(LivingSeasons.clientDay);
    }

    private void colors(RegisterColorHandlersEvent.Block event) {
        event.register((state, level, pos, tint) -> leaves(pos,
                        level != null && pos != null ? BiomeColors.getAverageFoliageColor(level, pos)
                                : FoliageColor.getDefaultColor()),
                Blocks.OAK_LEAVES, Blocks.DARK_OAK_LEAVES, Blocks.ACACIA_LEAVES,
                Blocks.JUNGLE_LEAVES, Blocks.MANGROVE_LEAVES);
        event.register((state, level, pos, tint) -> leaves(pos, FoliageColor.getBirchColor()),
                Blocks.BIRCH_LEAVES);
        event.register((state, level, pos, tint) -> AUTUMN[pos == null ? 1
                : Math.floorMod(pos.getX() * 31 + pos.getZ() * 17, AUTUMN.length)],
                LivingSeasons.LEAF_PILE.get());
        event.register((state, level, pos, tint) -> {
            int base = level != null && pos != null ? BiomeColors.getAverageGrassColor(level, pos)
                    : GrassColor.get(0.5, 1.0);
            return switch (season()) {
                case 1 -> 0xB5B048;
                case 2 -> 0xA89A4A;
                case 3 -> 0x8F9579;
                default -> base;
            };
        }, Blocks.GRASS_BLOCK, Blocks.SHORT_GRASS, Blocks.FERN);
    }

    private static int leaves(BlockPos pos, int base) {
        int season = season();
        if (season == 3) return 0x7A6A55;
        if (season != 2) return base;
        // autumn starts on the mountain tops and moves down
        float progress = (LivingSeasons.clientDay % LivingSeasons.SEASON_DAYS + 1F) / LivingSeasons.SEASON_DAYS;
        if (pos != null && progress < (160 - pos.getY()) / 160F) return base;
        return pos == null ? AUTUMN[1]
                : AUTUMN[Math.floorMod((pos.getX() >> 2) * 31 + (pos.getZ() >> 2) * 17, AUTUMN.length)];
    }

    private void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.isPaused()) return;
        if (shown != LivingSeasons.clientDay) {
            shown = LivingSeasons.clientDay;
            mc.levelRenderer.allChanged();
        }
        if (season() != 2) return;
        var random = mc.level.getRandom();
        for (int i = 0; i < 60; i++) {
            BlockPos pos = mc.player.blockPosition().offset(
                    random.nextInt(33) - 16, random.nextInt(17) - 4, random.nextInt(33) - 16);
            if (mc.level.getBlockState(pos).is(BlockTags.LEAVES) && mc.level.getBlockState(pos.below()).isAir()) {
                mc.level.addParticle(new BlockParticleOption(ParticleTypes.FALLING_DUST,
                                Blocks.ORANGE_TERRACOTTA.defaultBlockState()),
                        pos.getX() + random.nextDouble(), pos.getY() - 0.05, pos.getZ() + random.nextDouble(),
                        0, 0, 0);
            }
        }
    }

    private void fog(ViewportEvent.RenderFog event) {
        var mc = Minecraft.getInstance();
        if (mc.level != null && mc.player != null && season() == 3 && mc.level.getThunderLevel(1F) > 0.5F
                && mc.level.canSeeSky(mc.player.blockPosition())) {
            event.setNearPlaneDistance(2F);
            event.setFarPlaneDistance(28F);
            event.setCanceled(true);
        }
    }
}
