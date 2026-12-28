package com.neoalive.tacz_sewv.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.config.ConfigEntry;
import com.neoalive.tacz_sewv.config.ConfigRegistry;
import com.neoalive.tacz_sewv.config.ConfigValidator;
import com.neoalive.tacz_sewv.entity.ai.support.InfantrySquads;
import com.neoalive.tacz_sewv.init.ModGameRules;
import com.neoalive.tacz_sewv.spawn.InfantrySpawner;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;

/**
 * A repeatable battle on a dedicated server with nobody online: {@code ./gradlew runServerBench -PnoDevBridge -Pbench=300}. A mock
 * creative player holds the chunks and the LOD tiers, nobody dies so the unit count stays put, and the server
 * prints {@link PerfProbe} and stops. Registered only when {@code sewv.bench} is set.
 */
public final class BenchBattle {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int LOAD_TICKS = 100;
    private static final int WARM_UP_TICKS = Integer.getInteger("sewv.benchWarm", 400);
    private static final int RECORD_TICKS = Integer.getInteger("sewv.benchTicks", 800);
    private static final int SQUAD = 8;
    private static final int UNITS_PER_HULL = 8;
    /** Half the gap between the two sides, and how deep and wide each one stands. */
    private static final int HALF_GAP = 50;
    private static final int DEPTH = 130;
    private static final int HALF_WIDTH = 160;
    private static final double IMMORTAL = 1024.0;

    private static final int UNITS = Integer.getInteger("sewv.bench", 0);
    private static int tick;
    private static int placed;
    private static final Set<ResourceKey<Biome>> OPEN = Set.of(Biomes.PLAINS, Biomes.SUNFLOWER_PLAINS, Biomes.MEADOW,
            Biomes.SAVANNA, Biomes.DESERT);

    private BenchBattle() {}

    public static boolean requested() {
        return UNITS > 0;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        tick++;
        if (tick == 1) {
            configure();
            rules(server, level);
            if (Boolean.getBoolean("sewv.benchSite")) site(level);
            viewer(server, level);
        }
        if (tick <= LOAD_TICKS) return;
        if (placed < UNITS) {
            for (int i = 0; i < 4 && placed < UNITS; i++) squad(level);
            if (placed >= UNITS) tick = LOAD_TICKS + 1;
            return;
        }
        if (tick % 20 == 0) heal(level);
        if (tick == LOAD_TICKS + WARM_UP_TICKS) BattlePerf.start();
        if (tick == LOAD_TICKS + WARM_UP_TICKS + RECORD_TICKS) {
            for (String line : PerfProbe.report(level).split("\n")) LOGGER.info("BENCH {}", line);
            server.halt(false);
        }
    }

    /** {@code -PbenchSet=key=value;key=value}, by config registry key. */
    private static void configure() {
        for (String pair : System.getProperty("sewv.benchSet", "").split(";")) {
            int eq = pair.indexOf('=');
            if (eq < 0) continue;
            ConfigEntry entry = ConfigRegistry.byKey(pair.substring(0, eq));
            if (entry == null) throw new IllegalArgumentException("No config " + pair);
            entry.write(ConfigValidator.parse(entry, pair.substring(eq + 1)));
            LOGGER.info("BENCH set {}", pair);
        }
    }

    private static void rules(MinecraftServer server, ServerLevel level) {
        GameRules rules = level.getGameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, server);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
        rules.getRule(ModGameRules.AMBIENT_SPAWNS).set(false, server);
        level.setDayTime(6000L);
        level.setWeatherParameters(6000, 0, false, false);
        level.random.setSeed(42L);
    }

    /** Moves the world spawn to the flattest dry open ground nearby. For making the world template. */
    private static void site(ServerLevel level) {
        ServerChunkCache chunks = level.getChunkSource();
        double best = Double.MAX_VALUE;
        BlockPos at = level.getSharedSpawnPos();
        for (int cx = -4800; cx <= 4800; cx += 600) {
            for (int cz = -4800; cz <= 4800; cz += 600) {
                double rough = 0.0;
                int first = Integer.MIN_VALUE;
                for (int dx = -160; dx <= 160 && rough < best; dx += 80) {
                    for (int dz = -160; dz <= 160; dz += 80) {
                        int y = chunks.getGenerator().getBaseHeight(cx + dx, cz + dz,
                                Heightmap.Types.OCEAN_FLOOR_WG, level, chunks.randomState());
                        if (first == Integer.MIN_VALUE) first = y;
                        rough += Math.abs(y - first) + (y < level.getSeaLevel() ? 20.0 : 0.0);
                        Holder<Biome> biome = level.getUncachedNoiseBiome((cx + dx) >> 2, y >> 2, (cz + dz) >> 2);
                        if (!OPEN.contains(biome.unwrapKey().orElse(null))) rough += 20.0;
                    }
                }
                if (rough >= best) continue;
                best = rough;
                at = new BlockPos(cx, first, cz);
            }
        }
        level.setDefaultSpawnPos(at, 0.0F);
        LOGGER.info("BENCH site {} rough={} biome={}", at, best, level.getBiome(at).unwrapKey().orElse(null));
    }

    private static void viewer(MinecraftServer server, ServerLevel level) {
        Connection silent = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {}
        };
        new EmbeddedChannel(silent);
        ServerPlayer player = new ServerPlayer(server, level,
                new GameProfile(UUID.nameUUIDFromBytes(new byte[] {1}), "bench"));
        BlockPos at = level.getSharedSpawnPos();
        player.setPos(at.getX(), 200.0, at.getZ());
        server.getPlayerList().placeNewPlayer(silent, player);
        player.setGameMode(GameType.CREATIVE);
        player.setNoGravity(true);
        player.teleportTo(at.getX(), 200.0, at.getZ());
    }

    private static void squad(ServerLevel level) {
        int n = placed / SQUAD;
        TankFaction faction = n % 2 == 0 ? TankFaction.RU : TankFaction.US;
        int side = n % 2 == 0 ? -1 : 1;
        BlockPos c = level.getSharedSpawnPos();
        BlockPos at = c.offset(side * (HALF_GAP + level.random.nextInt(DEPTH)), 0,
                level.random.nextInt(2 * HALF_WIDTH) - HALF_WIDTH);
        List<AbstractUnit> men = new ArrayList<>();
        for (int i = 0; i < SQUAD; i++) {
            AbstractUnit unit = InfantrySpawner.spawn(level, at, faction, null, 8);
            if (unit != null) men.add(unit);
        }
        InfantrySquads.stamp(men);
        placed += SQUAD;
        if (placed % UNITS_PER_HULL == 0) TankSpawner.spawnGroundWithCrew(level, at, faction, null);
    }

    private static void heal(ServerLevel level) {
        for (Entity e : level.getAllEntities()) {
            if (e instanceof VehicleEntity hull) {
                hull.setHealth(hull.getMaxHealth());
            } else if (e instanceof AbstractUnit unit) {
                var max = unit.getAttribute(Attributes.MAX_HEALTH);
                if (max != null) max.setBaseValue(IMMORTAL);
                unit.setHealth(unit.getMaxHealth());
            }
        }
    }
}
