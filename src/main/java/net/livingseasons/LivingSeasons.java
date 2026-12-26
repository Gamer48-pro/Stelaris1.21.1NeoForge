package net.livingseasons;

import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(LivingSeasons.ID)
public class LivingSeasons {
    public static final String ID = "livingseasons";
    public static final String[] NAMES = {"spring", "summer", "autumn", "winter"};
    public static final int SEASON_DAYS = 20;

    /** Last day number received by the client. */
    public static volatile int clientDay = 0;

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    public static final DeferredBlock<Block> LEAF_PILE = BLOCKS.register("leaf_pile",
            () -> new LeafPileBlock(BlockBehaviour.Properties.of()
                    .replaceable().noCollission().instabreak().noOcclusion().sound(SoundType.GRASS)));

    public static int season(long day) {
        return (int) ((day / SEASON_DAYS) % 4);
    }

    public record SeasonPayload(int day) implements CustomPacketPayload {
        public static final Type<SeasonPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(ID, "season"));
        public static final StreamCodec<io.netty.buffer.ByteBuf, SeasonPayload> CODEC =
                ByteBufCodecs.VAR_INT.map(SeasonPayload::new, SeasonPayload::day);

        @Override
        public Type<SeasonPayload> type() {
            return TYPE;
        }
    }

    public LivingSeasons(IEventBus modBus) {
        BLOCKS.register(modBus);
        modBus.addListener((RegisterPayloadHandlersEvent e) -> e.registrar("1").playToClient(
                SeasonPayload.TYPE, SeasonPayload.CODEC, (p, ctx) -> clientDay = p.day()));
        NeoForge.EVENT_BUS.addListener(this::commands);
        NeoForge.EVENT_BUS.register(new SeasonWorld());
        NeoForge.EVENT_BUS.register(new ChunkCatchUp());
    }

    private void commands(RegisterCommandsEvent event) {
        var root = Commands.literal("season").executes(this::query);
        for (int i = 0; i < NAMES.length; i++) {
            final int index = i;
            root.then(Commands.literal(NAMES[i]).requires(s -> s.hasPermission(2)).executes(c -> {
                // start of the season; autumn a few days in so the colours show
                c.getSource().getServer().overworld()
                        .setDayTime((index * SEASON_DAYS + (index == 2 ? 3 : 0)) * 24000L + 1000);
                return query(c);
            }));
        }
        event.getDispatcher().register(root);
    }

    private int query(CommandContext<CommandSourceStack> c) {
        int s = season(c.getSource().getServer().overworld().getDayTime() / 24000);
        c.getSource().sendSuccess(() -> Component.literal("Season: " + NAMES[s]), false);
        return 1;
    }
}
