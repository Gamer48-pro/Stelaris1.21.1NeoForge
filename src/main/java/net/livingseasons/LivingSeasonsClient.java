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
            int now = season();
            return blend(grass((now + 3) % 4, base), grass(now, base), progress(0));
        }, Blocks.GRASS_BLOCK, Blocks.SHORT_GRASS, Blocks.FERN);
    }

    private static int grass(int season, int base) {
        return switch (season) {
            case 1 -> 0xB5B048;
            case 2 -> 0xA89A4A;
            case 3 -> 0x8F9579;
            default -> base;
        };
    }

    private static int leaf(int season, BlockPos pos, int base) {
        if (season == 3) return 0x7A6A55;
        if (season != 2) return base;
        return pos == null ? AUTUMN[1]
                : AUTUMN[Math.floorMod((pos.getX() >> 2) * 31 + (pos.getZ() >> 2) * 17, AUTUMN.length)];
    }

    /** 0..1 over the first four days of a season, after an optional delay in days. */
    private static float progress(int delay) {
        int day = LivingSeasons.clientDay % LivingSeasons.SEASON_DAYS;
        return Math.max(0F, Math.min(1F, (day + 1 - delay) / 4F));
    }

    private static int blend(int from, int to, float t) {
        int result = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = (from >> shift) & 255;
            int b = (to >> shift) & 255;
            result |= (int) (a + (b - a) * t) << shift;
        }
        return result;
    }

    private static int leaves(BlockPos pos, int base) {
        int now = season();
        int delay = 0;
        if (now == 2 && pos != null) {
            // mountain tops turn first, then patch by patch further down
            delay = Math.max(0, Math.min(4, (160 - pos.getY()) / 32))
                    + Math.floorMod((pos.getX() >> 3) + (pos.getZ() >> 3), 3);
        }
        return blend(leaf((now + 3) % 4, pos, base), leaf(now, pos, base), progress(delay));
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
