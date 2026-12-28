package com.neoalive.tacz_sewv.command;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.block.CapturePointBlockEntity;
import com.neoalive.tacz_sewv.block.StructureTag;
import com.neoalive.tacz_sewv.block.TeamBaseBlockEntity;
import com.neoalive.tacz_sewv.bridge.FireMission;
import com.neoalive.tacz_sewv.bridge.IEscort;
import com.neoalive.tacz_sewv.bridge.IFormationMember;
import com.neoalive.tacz_sewv.bridge.IMortarCrew;
import com.neoalive.tacz_sewv.bridge.IVehiclePatrol;
import com.neoalive.tacz_sewv.compat.OpenPacCompat;
import com.neoalive.tacz_sewv.config.ConfigApplier;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.debug.EntityCleanup;
import com.neoalive.tacz_sewv.debug.IdleGroupDebug;
import com.neoalive.tacz_sewv.debug.PerfProbe;
import com.neoalive.tacz_sewv.debug.SewvConfigFix;
import com.neoalive.tacz_sewv.debug.SewvDebugDump;
import com.neoalive.tacz_sewv.diplomacy.DiplomacyData;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.goal.DriveHelicopterGoal;
import com.neoalive.tacz_sewv.entity.ai.support.DigFoxholeSupport;
import com.neoalive.tacz_sewv.entity.ai.support.EntrenchSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SandbagSupport;
import com.neoalive.tacz_sewv.grace.GracePeriodData;
import com.neoalive.tacz_sewv.grace.GraceTickHandler;
import com.neoalive.tacz_sewv.invasion.CapturableBlockEntity;
import com.neoalive.tacz_sewv.invasion.CaptureSupport;
import com.neoalive.tacz_sewv.invasion.InvasionHudTracker;
import com.neoalive.tacz_sewv.invasion.InvasionLayout;
import com.neoalive.tacz_sewv.invasion.InvasionSession;
import com.neoalive.tacz_sewv.invasion.InvasionSpawn;
import com.neoalive.tacz_sewv.invasion.InvasionTickets;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketHudNotification;
import com.neoalive.tacz_sewv.network.PacketReloadVehicleSkins;
import com.neoalive.tacz_sewv.notify.NotificationKind;
import com.neoalive.tacz_sewv.spawn.EmplacementSpawner;
import com.neoalive.tacz_sewv.spawn.EmplacementSpawner.Emplacement;
import com.neoalive.tacz_sewv.spawn.SpawnDeny;
import com.neoalive.tacz_sewv.spawn.SupportSpawner;
import com.neoalive.tacz_sewv.spawn.SupportSpawner.SupportRole;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.LoadedTerrain;
import com.neoalive.tacz_sewv.util.VehicleDrops;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;

public class SewvCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("sewv")
                .then(Commands.literal("spawn")
                        .requires(source -> source.hasPermission(2)) // operators only
                        // /sewv spawn <ru|us|pmc> <type> [entries] [location] — faction and vehicle/unit
                        // type are separate arguments rather than combined literals (ustank, rumortar,
                        // ...) so the tree reads as one consistent shape instead of one literal per
                        // faction/type pair.
                        .then(factionSpawn("ru", TankFaction.RU))
                        .then(factionSpawn("us", TankFaction.US))
                        .then(factionSpawn("pmc", TankFaction.PMC))
                )
                // Ungated (unlike spawn, above): any player can check on their own units.
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                // Grace period: query is open to everyone, start/stop are op-only.
                .then(Commands.literal("graceperiod")
                        .then(Commands.literal("query").executes(ctx -> graceQuery(ctx.getSource())))
                        .then(Commands.literal("start")
                                .requires(source -> source.hasPermission(2))
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                        .executes(ctx -> graceStart(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "amount") * GracePeriodData.DAY_TICKS))
                                        .then(Commands.literal("days").executes(ctx -> graceStart(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "amount") * GracePeriodData.DAY_TICKS)))
                                        .then(Commands.literal("ticks").executes(ctx -> graceStart(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "amount"))))))
                        .then(Commands.literal("stop")
                                .requires(source -> source.hasPermission(2))
                                .executes(ctx -> graceStop(ctx.getSource()))))
                .then(DoctrineCommand.node())
                // Territory Mode debugging without the RTS panel (see TerritoryDebug).
                .then(Commands.literal("territory")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("post").executes(ctx -> territory(ctx.getSource(), 0)))
                        .then(Commands.literal("clear").executes(ctx -> territory(ctx.getSource(), 1)))
                        .then(Commands.literal("dump").executes(ctx -> territory(ctx.getSource(), 2))))
                .then(Commands.literal("configui")
                        .executes(ctx -> openConfigUI(ctx.getSource())))
                .then(PackCommand.pack())
                .then(PackCommand.config())
                .then(Commands.literal("pools")
                        .requires(source -> source.hasPermission(2))
                        .executes(ctx -> openPoolMenu(ctx.getSource())))
                .then(Commands.literal("pool")
                        .requires(source -> source.hasPermission(2))
                        .then(PackCommand.poolQuery(false))
                        .then(PackCommand.poolQuery(true))
                        .executes(ctx -> openPoolMenu(ctx.getSource()))
                        .then(Commands.literal("vehicles")
                                .executes(ctx -> openPoolEditor(ctx.getSource())))
                        .then(Commands.literal("misc")
                                .executes(ctx -> openMiscEditor(ctx.getSource())))
                        // Unit loadout manager: SEM / SEM Extended / Simple Enemy Mod Config, one screen.
                        .then(Commands.literal("weapons")
                                .executes(ctx -> openLoadoutEditor(ctx.getSource()))
                                .then(Commands.literal("export")
                                        .then(Commands.literal("ru")
                                                .executes(ctx -> exportLoadouts(ctx.getSource(), TankFaction.RU)))
                                        .then(Commands.literal("us")
                                                .executes(ctx -> exportLoadouts(ctx.getSource(), TankFaction.US)))
                                        .then(Commands.literal("pmc")
                                                .executes(ctx -> exportLoadouts(ctx.getSource(), TankFaction.PMC))))))
                .then(Commands.literal("targetpriority")
                        .requires(source -> source.hasPermission(2))
                        .executes(ctx -> openTargetPriority(ctx.getSource())))
                .then(ZoneCommand.zones("zones"))
                .then(ZoneCommand.zones("Zones"))
                .then(Commands.literal("debug")
                        .requires(source -> source.hasPermission(2))
                        .then(ZoneCommand.debugRemove())
                        .then(Commands.literal("rappel")
                                .executes(ctx -> debugRappel(ctx.getSource())))
                        .then(Commands.literal("voiceTest")
                                .executes(ctx -> debugVoiceTest(ctx.getSource(),
                                        com.neoalive.tacz_sewv.compat.voicechat.RadioVoiceLoopback.DEFAULT_DELAY_SECONDS))
                                .then(Commands.literal("off")
                                        .executes(ctx -> debugVoiceTest(ctx.getSource(), 0)))
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(1,
                                                com.neoalive.tacz_sewv.compat.voicechat.RadioVoiceLoopback.MAX_DELAY_SECONDS))
                                        .executes(ctx -> debugVoiceTest(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "seconds")))))
                        .then(Commands.literal("notificationTest")
                                .executes(ctx -> debugNotificationTest(ctx.getSource(),
                                        NotificationKind.GENERIC,
                                        "Notification test",
                                        "Queue another with the same command."))
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .suggests((ctx, builder) -> suggestNotificationKinds(builder))
                                        .executes(ctx -> debugNotificationTest(ctx.getSource(),
                                                NotificationKind.parse(StringArgumentType.getString(ctx, "kind")),
                                                "Notification test",
                                                "Kind " + StringArgumentType.getString(ctx, "kind")))
                                        .then(Commands.argument("title", StringArgumentType.string())
                                                .executes(ctx -> debugNotificationTest(ctx.getSource(),
                                                        NotificationKind.parse(StringArgumentType.getString(ctx, "kind")),
                                                        StringArgumentType.getString(ctx, "title"), ""))
                                                .then(Commands.argument("body", StringArgumentType.greedyString())
                                                        .executes(ctx -> debugNotificationTest(ctx.getSource(),
                                                                NotificationKind.parse(StringArgumentType.getString(ctx, "kind")),
                                                                StringArgumentType.getString(ctx, "title"),
                                                                StringArgumentType.getString(ctx, "body")))))))
                        .then(Commands.literal("reloadSkins")
                                .executes(ctx -> debugReloadSkins(ctx.getSource(), false)))
                        .then(Commands.literal("poolSkinResetToDefault")
                                .executes(ctx -> debugReloadSkins(ctx.getSource(), true)))
                        .then(Commands.literal("dump")
                                .executes(ctx -> debugDump(ctx.getSource())))
                        .then(Commands.literal("perf")
                                .executes(ctx -> debugPerf(ctx.getSource()))
                                .then(Commands.literal("start").executes(ctx -> {
                                    com.neoalive.tacz_sewv.debug.BattlePerf.start();
                                    ctx.getSource().sendSuccess(() -> Component.literal("Recording"), false);
                                    return 1;
                                })))
                        .then(Commands.literal("pressure")
                                .executes(ctx -> debugPressure(ctx.getSource())))
                        .then(Commands.literal("gunnery")
                                .executes(ctx -> debugGunnery(ctx.getSource())))
                        .then(Commands.literal("commander")
                                .executes(ctx -> debugCommander(ctx.getSource())))
                        .then(Commands.literal("flights")
                                .executes(ctx -> debugFlights(ctx.getSource(), 60))
                                .then(Commands.literal("off").executes(ctx -> debugFlights(ctx.getSource(), 0)))
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 3600))
                                        .executes(ctx -> debugFlights(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "seconds")))))
                        .then(Commands.literal("artillery")
                                .executes(ctx -> debugArtillery(ctx.getSource())))
                        .then(Commands.literal("audio")
                                .executes(ctx -> debugAudio(ctx.getSource())))
                        .then(Commands.literal("StartConfigFix")
                                .executes(ctx -> debugStartConfigFix(ctx.getSource())))
                        .then(Commands.literal("structureCatalog")
                                .executes(ctx -> debugStructureCatalog(ctx.getSource())))
                        .then(Commands.literal("applyStructureTag")
                                .executes(ctx -> debugApplyStructureTag(ctx.getSource())))
                        .then(Commands.literal("digFoxhole")
                                .executes(ctx -> debugDigFoxhole(ctx.getSource())))
                        .then(Commands.literal("seatSandbag")
                                .executes(ctx -> debugSeatSandbag(ctx.getSource())))
                        .then(Commands.literal("InvasionForceEnd")
                                .executes(ctx -> debugInvasionForceEnd(ctx.getSource())))
                        .then(Commands.literal("InvasionResetTeamBlockCounter")
                                .executes(ctx -> debugInvasionResetTeamBlockCounter(ctx.getSource())))
                        .then(Commands.literal("InvasionResetAllPoints")
                                .executes(ctx -> debugInvasionResetAllPoints(ctx.getSource())))
                        .then(Commands.literal("idleStatus")
                                .executes(ctx -> IdleGroupDebug.status(ctx.getSource(), 64.0))
                                .then(Commands.argument("radius", DoubleArgumentType.doubleArg(8.0, 128.0))
                                        .executes(ctx -> IdleGroupDebug.status(ctx.getSource(),
                                                DoubleArgumentType.getDouble(ctx, "radius")))))
                        .then(Commands.literal("idleHold")
                                .executes(ctx -> IdleGroupDebug.forceHold(ctx.getSource())))
                        .then(Commands.literal("idleTravel")
                                .executes(ctx -> IdleGroupDebug.forceTravel(ctx.getSource(), null))
                                .then(Commands.argument("bearingDeg", FloatArgumentType.floatArg(-180.0f, 360.0f))
                                        .executes(ctx -> IdleGroupDebug.forceTravel(ctx.getSource(),
                                                FloatArgumentType.getFloat(ctx, "bearingDeg")))))
                        .then(Commands.literal("idleExpireHold")
                                .executes(ctx -> IdleGroupDebug.expireHold(ctx.getSource())))
                        .then(Commands.literal("idleClear")
                                .executes(ctx -> IdleGroupDebug.clear(ctx.getSource(), 64.0))
                                .then(Commands.argument("radius", DoubleArgumentType.doubleArg(8.0, 128.0))
                                        .executes(ctx -> IdleGroupDebug.clear(ctx.getSource(),
                                                DoubleArgumentType.getDouble(ctx, "radius")))))
                        .then(Commands.literal("idleSpawnCluster")
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 12))
                                        .executes(ctx -> IdleGroupDebug.spawnCluster(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "count"), TankFaction.RU))
                                        .then(Commands.argument("faction", StringArgumentType.word())
                                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                                        new String[]{"ru", "us", "pmc"}, b))
                                                .executes(ctx -> IdleGroupDebug.spawnCluster(ctx.getSource(),
                                                        IntegerArgumentType.getInteger(ctx, "count"),
                                                        parseTankFaction(StringArgumentType.getString(ctx, "faction")))))))
                        .then(Commands.literal("cleanup")
                                .then(Commands.literal("all")
                                        .executes(ctx -> EntityCleanup.run(ctx.getSource(), true)))
                                .then(Commands.literal("nearby")
                                        .executes(ctx -> EntityCleanup.run(ctx.getSource(), false)))
                                .then(Commands.literal("target")
                                        .executes(ctx -> EntityCleanup.target(ctx.getSource())))))
                // World rules → diplomacyRequiresOp. Off: any player. On: permission level 2.
                .then(Commands.literal("diplomacy")
                        .requires(source -> !SewvConfig.DIPLOMACY_REQUIRES_OP.get()
                                || source.hasPermission(2))
                        .then(Commands.literal("add")
                                .then(Commands.argument("relation", StringArgumentType.word())
                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                                new String[]{"ally", "enemy"}, b))
                                        .then(Commands.literal("player")
                                                .then(Commands.argument("player", StringArgumentType.word())
                                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                                                ctx.getSource().getOnlinePlayerNames(), b))
                                                        .executes(ctx -> diplomacyAddPlayer(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "relation"),
                                                                StringArgumentType.getString(ctx, "player")))))
                                        .then(Commands.literal("faction")
                                                .then(Commands.argument("faction", StringArgumentType.greedyString())
                                                        .suggests(SewvCommand::suggestOpenPacFactions)
                                                        .executes(ctx -> diplomacyAdd(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "relation"),
                                                                StringArgumentType.getString(ctx, "faction")))))))
                        .then(Commands.literal("remove")
                                .then(Commands.literal("player")
                                        .then(Commands.argument("player", StringArgumentType.word())
                                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                                        ctx.getSource().getOnlinePlayerNames(), b))
                                                .executes(ctx -> diplomacyRemovePlayer(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "player")))))
                                .then(Commands.literal("faction")
                                        .then(Commands.argument("faction", StringArgumentType.greedyString())
                                                .suggests(SewvCommand::suggestOpenPacFactions)
                                                .executes(ctx -> diplomacyRemove(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "faction"))))))
                        // Any two subjects, from the console too. Names are quotable: parties may hold spaces.
                        // Operator only whatever diplomacyRequiresOp says: it writes pairs for other people.
                        .then(Commands.literal("pair")
                                .requires(source -> source.hasPermission(2))
                                .then(Commands.argument("relation", StringArgumentType.word())
                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                                new String[]{"ally", "enemy", "neutral"}, b))
                                        .then(Commands.argument("kindA", StringArgumentType.word())
                                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(SUBJECT_KINDS, b))
                                                .then(Commands.argument("a", StringArgumentType.string())
                                                        .suggests(SewvCommand::suggestSubjectNames)
                                                        .then(Commands.argument("kindB", StringArgumentType.word())
                                                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(SUBJECT_KINDS, b))
                                                                .then(Commands.argument("b", StringArgumentType.string())
                                                                        .suggests(SewvCommand::suggestSubjectNames)
                                                                        .executes(ctx -> diplomacyPair(ctx.getSource(),
                                                                                StringArgumentType.getString(ctx, "relation"),
                                                                                StringArgumentType.getString(ctx, "kindA"),
                                                                                StringArgumentType.getString(ctx, "a"),
                                                                                StringArgumentType.getString(ctx, "kindB"),
                                                                                StringArgumentType.getString(ctx, "b")))))))))
                        .then(Commands.literal("list")
                                .executes(ctx -> diplomacyList(ctx.getSource()))))
                // Stage G: validate → ticket → teleport → spawn; stop clears tickets/orders/spawns.
                .then(Commands.literal("invasion")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("start")
                                .executes(ctx -> invasionStart(ctx.getSource(), 0))
                                .then(Commands.argument("seconds", IntegerArgumentType.integer(30, 86400))
                                        .executes(ctx -> invasionStart(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "seconds")))))
                        .then(Commands.literal("stop")
                                .executes(ctx -> invasionStop(ctx.getSource())))
                        .then(Commands.literal("status")
                                .executes(ctx -> invasionStatus(ctx.getSource()))))
        );
    }

    /** {@code seconds} 0 = no time limit. The clock starts once forces are fielded, after any spawn delay. */
    private static int invasionStart(CommandSourceStack source, int seconds) {
        ServerLevel level = source.getLevel();
        InvasionSession.StartResult result = InvasionSession.start(level, seconds);
        if (result instanceof InvasionSession.StartResult.Fail fail) {
            for (String error : fail.errors()) {
                source.sendFailure(invasionErrorComponent(error));
            }
            return 0;
        }
        InvasionSession.StartResult.Ok ok = (InvasionSession.StartResult.Ok) result;
        for (String warn : ok.warnings()) {
            source.sendSuccess(() -> invasionWarnComponent(warn), false);
        }
        InvasionSpawn.Result spawn = ok.spawn();
        if (ok.spawnDelaySeconds() > 0) {
            source.sendSuccess(() -> Component.translatable(
                    "command.tacz_sewv.invasion.started_delayed",
                    ok.spawnDelaySeconds(), spawn.bases()), true);
        } else {
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.invasion.started",
                    spawn.bases(), spawn.aiVehicles(), spawn.aiInfantry(), spawn.playersDeploying()), true);
        }
        if (seconds > 0) {
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.invasion.time_limit",
                    seconds / 60, String.format("%02d", seconds % 60)), true);
        }
        return 1;
    }

    private static int invasionStop(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        boolean memoryActive = InvasionSession.isActive(level);
        boolean savedActive = InvasionLayout.get(level).isSessionActive();
        if (!memoryActive && !savedActive) {
            source.sendFailure(Component.translatable("command.tacz_sewv.invasion.not_active"));
            return 0;
        }
        InvasionSession.deactivate(level);
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.invasion.stopped"), true);
        return 1;
    }

    private static Component invasionErrorComponent(String code) {
        return Component.translatable(invasionMessageKey("fail", code), invasionMessageArg(code));
    }

    private static Component invasionWarnComponent(String code) {
        return Component.translatable(invasionMessageKey("warn", code), invasionMessageArg(code));
    }

    /** Map {@code key:detail} codes from {@link InvasionValidate} onto lang keys. */
    private static String invasionMessageKey(String kind, String code) {
        int colon = code.indexOf(':');
        String head = colon < 0 ? code : code.substring(0, colon);
        return "command.tacz_sewv.invasion." + kind + "." + head;
    }

    private static Object invasionMessageArg(String code) {
        int colon = code.indexOf(':');
        return colon < 0 ? "" : code.substring(colon + 1);
    }

    private static int invasionStatus(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        boolean active = InvasionSession.isActive(level);
        source.sendSuccess(() -> Component.translatable(
                active ? "command.tacz_sewv.invasion.status.active"
                        : "command.tacz_sewv.invasion.status.idle"), false);
        int secondsLeft = InvasionSession.secondsLeft(level);
        if (active && secondsLeft >= 0) {
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.invasion.status.time_left",
                    secondsLeft / 60, String.format("%02d", secondsLeft % 60)), false);
        }

        BlockPos origin = BlockPos.containing(source.getPosition());
        int reported = 0;
        int cx = origin.getX() >> 4;
        int cz = origin.getZ() >> 4;
        for (int x = cx - 3; x <= cx + 3 && reported < 12; x++) {
            for (int z = cz - 3; z <= cz + 3 && reported < 12; z++) {
                if (!LoadedTerrain.loaded(level, x, z)) continue;
                for (var be : level.getChunk(x, z).getBlockEntities().values()) {
                    if (!(be instanceof CapturableBlockEntity capturable)) continue;
                    if (capturable.getBlockPos().distSqr(origin) > 64 * 64) continue;
                    String line = CaptureSupport.describe(capturable);
                    source.sendSuccess(() -> Component.literal(line), false);
                    reported++;
                    if (reported >= 12) break;
                }
            }
        }
        if (reported == 0) {
            source.sendSuccess(() -> Component.translatable(
                    "command.tacz_sewv.invasion.status.none_nearby"), false);
        }
        if (source.getEntity() instanceof ServerPlayer player) {
            var team = level.getScoreboard().getPlayersTeam(player.getScoreboardName());
            String teamName = team == null ? "none" : team.getName();
            source.sendSuccess(() -> Component.translatable(
                    "command.tacz_sewv.invasion.status.you",
                    player.gameMode.getGameModeForPlayer().getName(),
                    teamName), false);
            BlockPos respawn = player.getRespawnPosition();
            String respawnDim = player.getRespawnDimension().location().toString();
            source.sendSuccess(() -> Component.literal(String.format(
                    "respawn=%s @ %s",
                    respawn == null ? "cleared" : respawn.toShortString(),
                    respawnDim)), false);
        }
        if (active) {
            int hulls = 0, crew = 0;
            for (Entity entity : level.getAllEntities()) {
                if (!entity.getPersistentData().getBoolean(
                        com.neoalive.tacz_sewv.invasion.InvasionTags.SPAWN)) continue;
                if (entity instanceof VehicleEntity) hulls++;
                else if (!(entity instanceof ServerPlayer)) crew++;
            }
            int h = hulls, c = crew;
            source.sendSuccess(() -> Component.literal(
                    "invasion_spawn tagged: hulls=" + h + " crew=" + c), false);
        }
        return active ? 1 : 0;
    }

    private static int openConfigUI(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.pool.player_only"));
            return 0;
        }
        ConfigApplier.open(player, false);
        return 1;
    }

    private static int openPoolEditor(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.pool.player_only"));
            return 0;
        }
        return com.neoalive.tacz_sewv.util.PoolEditorAccess.open(player);
    }

    private static int openPoolMenu(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.pool.player_only"));
            return 0;
        }
        com.neoalive.tacz_sewv.network.NetworkHandler.CHANNEL.send(
                net.minecraftforge.network.PacketDistributor.PLAYER.with(() -> player),
                new com.neoalive.tacz_sewv.network.PacketOpenPoolMenu(false));
        return 1;
    }

    private static int openMiscEditor(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.pool.player_only"));
            return 0;
        }
        return com.neoalive.tacz_sewv.invasion.MiscEditorAccess.open(player);
    }

    private static int openLoadoutEditor(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.pool.player_only"));
            return 0;
        }
        return com.neoalive.tacz_sewv.loadout.LoadoutEditorAccess.open(player);
    }

    private static int exportLoadouts(CommandSourceStack source, TankFaction faction) {
        java.nio.file.Path out = com.neoalive.tacz_sewv.loadout.LoadoutEditorAccess.export(source.getServer(), faction);
        if (out == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.loadout.export_failed"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.loadout.exported", out.toString()), true);
        return 1;
    }

    private static int openTargetPriority(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.pool.player_only"));
            return 0;
        }
        return com.neoalive.tacz_sewv.util.TargetPriorityAccess.open(player);
    }

    private static CompletableFuture<Suggestions> suggestOpenPacFactions(
            com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
            SuggestionsBuilder builder) {
        if (!OpenPacCompat.isLoaded()) {
            return Suggestions.empty();
        }
        return SharedSuggestionProvider.suggest(
                OpenPacCompat.factionNames(ctx.getSource().getServer()), builder);
    }

    private static int diplomacyAdd(CommandSourceStack source, String relationWord, String otherFaction) {
        if (!OpenPacCompat.isLoaded()) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.no_openpac"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.player_only"));
            return 0;
        }
        String self = OpenPacCompat.factionName(source.getServer(), player.getUUID());
        if (self == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.no_party"));
            return 0;
        }
        String resolved = resolveFactionName(source.getServer(), otherFaction);
        if (resolved == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.unknown_faction", otherFaction));
            return 0;
        }
        DiplomacyData.Relation relation = "ally".equalsIgnoreCase(relationWord)
                ? DiplomacyData.Relation.ALLY
                : "enemy".equalsIgnoreCase(relationWord) ? DiplomacyData.Relation.ENEMY : null;
        if (relation == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.bad_relation"));
            return 0;
        }
        DiplomacyData data = DiplomacyData.get(source.getLevel());
        DiplomacyData.Subject selfSubject = DiplomacyData.Subject.faction(self);
        DiplomacyData.Subject otherSubject = DiplomacyData.Subject.faction(resolved);
        if (!data.declare(selfSubject, otherSubject, relation)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.failed"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.diplomacy.added",
                relation.name().toLowerCase(), resolved), true);
        tellVehicleSharing(source, data, selfSubject, otherSubject, relation, resolved);
        syncDiplomacy(source);
        return 1;
    }

    private static int diplomacyRemove(CommandSourceStack source, String otherFaction) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.player_only"));
            return 0;
        }
        String self = OpenPacCompat.isLoaded()
                ? OpenPacCompat.factionName(source.getServer(), player.getUUID())
                : null;
        if (self == null) {
            source.sendFailure(Component.translatable(
                    OpenPacCompat.isLoaded()
                            ? "command.tacz_sewv.diplomacy.no_party"
                            : "command.tacz_sewv.diplomacy.no_openpac"));
            return 0;
        }
        String resolved = resolveFactionName(source.getServer(), otherFaction);
        if (resolved == null) resolved = otherFaction.trim();
        final String name = resolved;
        DiplomacyData data = DiplomacyData.get(source.getLevel());
        if (!data.remove(self, name)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.not_found", name));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.diplomacy.removed", name), true);
        syncDiplomacy(source);
        return 1;
    }

    /** Executor-relative player diplomacy: the executing player's name ↔ {@code otherName}. */
    private static int diplomacyAddPlayer(CommandSourceStack source, String relationWord, String otherName) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.self_only"));
            return 0;
        }
        DiplomacyData.Relation relation = parseRelation(relationWord, false);
        if (relation == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.bad_relation"));
            return 0;
        }
        String other = resolvePlayerName(source.getServer(), otherName);
        DiplomacyData data = DiplomacyData.get(source.getLevel());
        DiplomacyData.Subject selfSubject = DiplomacyData.Subject.player(player.getScoreboardName());
        DiplomacyData.Subject otherSubject = DiplomacyData.Subject.player(other);
        if (!data.declare(selfSubject, otherSubject, relation)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.failed"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.diplomacy.added",
                relation.name().toLowerCase(Locale.ROOT), other), true);
        tellVehicleSharing(source, data, selfSubject, otherSubject, relation, other);
        syncDiplomacy(source);
        return 1;
    }

    private static int diplomacyRemovePlayer(CommandSourceStack source, String otherName) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.self_only"));
            return 0;
        }
        String other = resolvePlayerName(source.getServer(), otherName);
        DiplomacyData data = DiplomacyData.get(source.getLevel());
        if (!data.remove(DiplomacyData.Subject.player(player.getScoreboardName()),
                DiplomacyData.Subject.player(other))) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.not_found", other));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.diplomacy.removed", other), true);
        syncDiplomacy(source);
        return 1;
    }

    /** Admin form: any two subjects; {@code neutral} clears the pair. */
    private static int diplomacyPair(CommandSourceStack source, String relationWord,
                                     String kindA, String a, String kindB, String b) {
        DiplomacyData.Relation relation = parseRelation(relationWord, true);
        if (relation == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.bad_relation_pair"));
            return 0;
        }
        DiplomacyData.Subject sa = parseSubject(source, kindA, a);
        DiplomacyData.Subject sb = parseSubject(source, kindB, b);
        if (sa == null || sb == null) return 0;
        DiplomacyData data = DiplomacyData.get(source.getLevel());
        if (relation == DiplomacyData.Relation.NEUTRAL) {
            if (!data.remove(sa, sb)) {
                source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.not_found", sa + " ↔ " + sb));
                return 0;
            }
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.diplomacy.pair_cleared",
                    sa.toString(), sb.toString()), true);
            syncDiplomacy(source);
            return 1;
        }
        if (!data.setMutual(sa, sb, relation)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.failed"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.diplomacy.pair_set",
                sa.toString(), sb.toString(), relation.name().toLowerCase(Locale.ROOT)), true);
        syncDiplomacy(source);
        return 1;
    }

    private static int diplomacyList(CommandSourceStack source) {
        DiplomacyData data = DiplomacyData.get(source.getLevel());
        List<DiplomacyData.Entry> entries = data.snapshot();
        if (entries.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.diplomacy.empty"), false);
            return 1;
        }
        for (DiplomacyData.Entry entry : entries) {
            String line = entry.format();
            if (!entry.invasion() && entry.relation() == DiplomacyData.Relation.ALLY
                    && entry.a().kind() != DiplomacyData.Kind.SIDE && entry.b().kind() != DiplomacyData.Kind.SIDE) {
                line += data.mutual(entry.a(), entry.b()) ? " [mutual]" : " [one-sided]";
            }
            final String shown = line;
            source.sendSuccess(() -> Component.literal(shown), false);
        }
        return entries.size();
    }

    /** With vehicle sharing on, says whether this ALLY opens vehicles yet or waits for the other side. */
    private static void tellVehicleSharing(CommandSourceStack source, DiplomacyData data,
                                           DiplomacyData.Subject self, DiplomacyData.Subject other,
                                           DiplomacyData.Relation relation, String otherName) {
        if (relation != DiplomacyData.Relation.ALLY || !SewvConfig.VEHICLE_SHARE_WITH_ALLIES.get()) return;
        String key = data.mutual(self, other)
                ? "command.tacz_sewv.diplomacy.vehicles_shared"
                : "command.tacz_sewv.diplomacy.vehicles_pending";
        source.sendSuccess(() -> Component.translatable(key, otherName).withStyle(net.minecraft.ChatFormatting.GRAY), false);
    }

    private static final String[] SUBJECT_KINDS = {"player", "faction", "side"};

    @Nullable
    private static DiplomacyData.Relation parseRelation(String word, boolean allowNeutral) {
        if ("ally".equalsIgnoreCase(word)) return DiplomacyData.Relation.ALLY;
        if ("enemy".equalsIgnoreCase(word)) return DiplomacyData.Relation.ENEMY;
        if (allowNeutral && "neutral".equalsIgnoreCase(word)) return DiplomacyData.Relation.NEUTRAL;
        return null;
    }

    /** Online players get their two side relations again after a pair changes. */
    private static void syncDiplomacy(CommandSourceStack source) {
        if (source.getServer() != null) {
            com.neoalive.tacz_sewv.diplomacy.SideRelations.syncAll(source.getServer());
        }
    }

    /** A pair-command subject. A faction must be a known OpenPAC party; a side is {@code ru} or {@code us}. */
    @Nullable
    private static DiplomacyData.Subject parseSubject(CommandSourceStack source, String kind, String name) {
        if ("player".equalsIgnoreCase(kind)) {
            return DiplomacyData.Subject.player(resolvePlayerName(source.getServer(), name));
        }
        if ("side".equalsIgnoreCase(kind)) {
            String side = "ru".equalsIgnoreCase(name) ? "ru" : "us".equalsIgnoreCase(name) ? "us" : null;
            if (side == null) {
                source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.unknown_side", name));
                return null;
            }
            return DiplomacyData.Subject.side(side);
        }
        if ("faction".equalsIgnoreCase(kind)) {
            if (!OpenPacCompat.isLoaded()) {
                source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.no_openpac"));
                return null;
            }
            String resolved = resolveFactionName(source.getServer(), name);
            if (resolved == null) {
                source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.unknown_faction", name));
                return null;
            }
            return DiplomacyData.Subject.faction(resolved);
        }
        source.sendFailure(Component.translatable("command.tacz_sewv.diplomacy.bad_kind"));
        return null;
    }

    /** An online player's exact name when one matches, else the name as typed (offline players). */
    private static String resolvePlayerName(net.minecraft.server.MinecraftServer server, String raw) {
        String name = raw.trim();
        ServerPlayer online = server.getPlayerList().getPlayerByName(name);
        return online != null ? online.getScoreboardName() : name;
    }

    private static CompletableFuture<Suggestions> suggestSubjectNames(
            com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        String kind = subjectKind(ctx, "kindB");
        if (kind == null) kind = subjectKind(ctx, "kindA");
        if ("side".equalsIgnoreCase(kind)) {
            return SharedSuggestionProvider.suggest(new String[]{"ru", "us"}, builder);
        }
        List<String> names = new java.util.ArrayList<>(ctx.getSource().getOnlinePlayerNames());
        names.addAll(OpenPacCompat.factionNames(ctx.getSource().getServer()));
        return SharedSuggestionProvider.suggest(names.stream().map(StringArgumentType::escapeIfRequired), builder);
    }

    @Nullable
    private static String subjectKind(
            com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx, String argument) {
        try {
            return StringArgumentType.getString(ctx, argument);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Nullable
    private static String resolveFactionName(net.minecraft.server.MinecraftServer server, String raw) {
        if (!OpenPacCompat.isLoaded()) return null;
        for (String name : OpenPacCompat.factionNames(server)) {
            if (name.equalsIgnoreCase(raw.trim())) return name;
        }
        return null;
    }

    private static int debugNotificationTest(CommandSourceStack source, NotificationKind kind,
                                             String title, String body) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.notificationTest.player_only"));
            return 0;
        }
        PacketHudNotification.sendTo(player, title, body, kind);
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.debug.notificationTest.ok"), false);
        return 1;
    }

    /** Radio voice loopback: the player's own transmissions come back after a delay. 0 turns it off. */
    private static int debugVoiceTest(CommandSourceStack source, int seconds) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.notificationTest.player_only"));
            return 0;
        }
        if (seconds <= 0) {
            com.neoalive.tacz_sewv.compat.voicechat.RadioVoiceLoopback.disable(player.getUUID());
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.debug.voiceTest.off"), false);
            return 1;
        }
        if (!com.neoalive.tacz_sewv.compat.voicechat.VoicechatCompat.serverActive()) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.voiceTest.no_voicechat"));
            return 0;
        }
        com.neoalive.tacz_sewv.compat.voicechat.RadioVoiceLoopback.enable(player.getUUID(), seconds);
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.debug.voiceTest.on", seconds), false);
        if (!com.neoalive.tacz_sewv.notify.RadioNet.voiceEnabled()) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.voiceTest.disabled"));
        }
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestNotificationKinds(SuggestionsBuilder builder) {
        for (NotificationKind kind : NotificationKind.values()) {
            builder.suggest(kind.name());
        }
        return builder.buildFuture();
    }

    private static int debugRappel(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.rappel.player_only"));
            return 0;
        }
        VehicleEntity heli = findDebugHelicopter(player);
        if (heli == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.rappel.none"));
            return 0;
        }
        boolean next = !DriveHelicopterGoal.isRappelRequested(heli);
        DriveHelicopterGoal.setRappelRequested(heli, next);
        source.sendSuccess(() -> Component.translatable(
                next ? "command.tacz_sewv.debug.rappel.on" : "command.tacz_sewv.debug.rappel.off",
                heli.getDisplayName(), heli.getId()), true);
        return 1;
    }

    /**
     * Force a nearby Combat Engineer to place {@code grass_trench_1}, bypassing autonomous
     * age / ground-eligibility / hasDug gates. Still marks {@code sewv:hasDugFoxhole} on success.
     */
    /** One line per structure template that carries spawn probes (see worldgen.ProbeCatalog). */
    private static int debugStructureCatalog(CommandSourceStack source) {
        var all = com.neoalive.tacz_sewv.worldgen.ProbeCatalog.all();
        source.sendSuccess(() -> Component.literal("Spawn-probe structure templates: " + all.size()), false);
        all.values().stream().sorted(java.util.Comparator.comparing(t -> t.id().toString())).forEach(t ->
                source.sendSuccess(() -> Component.literal(t.id() + ": " + t.probes() + " probes ("
                        + t.vehicleProbes() + " vehicle), " + t.chests() + " loot chests, factions " + t.factions()
                        + (t.explicitOwner() == null ? "" : ", owner " + t.explicitOwner())), false));
        return all.size();
    }

    /** Flag the eligible block under the crosshair as a native-structure block (see StructureTag). */
    private static int debugApplyStructureTag(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.structureTag.no_target"));
            return 0;
        }
        if (!(player.pick(player.getBlockReach(), 1.0f, false) instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.structureTag.no_target"));
            return 0;
        }
        ServerLevel level = source.getLevel();
        BlockPos pos = hit.getBlockPos();
        Component name = level.getBlockState(pos).getBlock().getName();
        if (StructureTag.has(level, pos)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.structureTag.already", name));
            return 0;
        }
        if (!StructureTag.apply(level, pos)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.structureTag.not_eligible", name));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.debug.structureTag.ok", name), true);
        return 1;
    }

    private static int debugDigFoxhole(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        BlockPos near = source.getEntity() != null
                ? source.getEntity().blockPosition()
                : BlockPos.containing(source.getPosition());
        AbstractUnit engineer = DigFoxholeSupport.findNearestCombatEngineer(level, near, 64.0);
        if (engineer == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.digFoxhole.none"));
            return 0;
        }
        if (!DigFoxholeSupport.place(level, engineer)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.digFoxhole.fail",
                    engineer.getDisplayName(), engineer.getId()));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.debug.digFoxhole.ok",
                engineer.getDisplayName(), engineer.getId()), true);
        return 1;
    }

    /**
     * Force the nearest idle RU/US unit onto the nearest free sandbag via ENTRENCHED assign
     * (same path as player entrench / SeekEntrenchmentGoal). No auto-leave timer — clear with
     * dismiss, not dismount.
     */
    private static int debugSeatSandbag(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        BlockPos near = source.getEntity() != null
                ? source.getEntity().blockPosition()
                : BlockPos.containing(source.getPosition());
        AbstractUnit unit = SandbagSupport.findNearestIdleFactionUnit(level, near, 64.0);
        if (unit == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.seatSandbag.none_unit"));
            return 0;
        }
        BlockPos bag = SandbagSupport.findNearestFree(level, near, 64.0, unit);
        if (bag == null) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.seatSandbag.none_bag"));
            return 0;
        }
        if (EntrenchSupport.assign(level, java.util.List.of(unit), bag) <= 0) {
            source.sendFailure(Component.translatable("command.tacz_sewv.debug.seatSandbag.fail",
                    unit.getDisplayName(), unit.getId()));
            return 0;
        }
        // Immediate mount if already in range (otherwise EntrenchGoal walks then seats).
        SandbagSupport.tryMount(level, bag, unit);
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.debug.seatSandbag.ok",
                unit.getDisplayName(), unit.getId(),
                bag.getX(), bag.getY(), bag.getZ()), true);
        return 1;
    }

    private static int debugInvasionForceEnd(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        InvasionSession.forceEnd(level);
        source.sendSuccess(() -> Component.translatable("command.tacz_sewv.debug.InvasionForceEnd.ok"), true);
        return 1;
    }

    private static int debugInvasionResetTeamBlockCounter(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        InvasionLayout layout = InvasionLayout.get(level);
        java.util.Set<Long> previous = layout.teamBasePositions();
        layout.clearTeamBases();
        for (long packed : previous) {
            BlockPos pos = BlockPos.of(packed);
            InvasionTickets.ensureLoaded(level, pos);
            if (level.getBlockEntity(pos) instanceof TeamBaseBlockEntity) {
                layout.noteTeamBase(pos);
            }
        }
        for (TeamBaseBlockEntity base : InvasionSpawn.findTeamBases(level)) {
            layout.noteTeamBase(base.getBlockPos());
        }
        int count = layout.teamBasePositions().size();
        source.sendSuccess(() -> Component.translatable(
                "command.tacz_sewv.debug.InvasionResetTeamBlockCounter.ok", count), true);
        return 1;
    }

    private static int debugInvasionResetAllPoints(CommandSourceStack source) {
        ServerLevel level = source.getLevel();
        InvasionLayout layout = InvasionLayout.get(level);
        java.util.Set<Long> seen = new java.util.HashSet<>();
        int cleared = 0;
        for (long packed : layout.capturePointPositions()) {
            BlockPos pos = BlockPos.of(packed);
            InvasionTickets.ensureLoaded(level, pos);
            if (!(level.getBlockEntity(pos) instanceof CapturePointBlockEntity point)) continue;
            point.setOwnedTeam("");
            point.clearCaptureProgress();
            seen.add(packed);
            cleared++;
        }
        for (CapturableBlockEntity zone : InvasionSpawn.findLoadedCapturables(level)) {
            if (!(zone instanceof CapturePointBlockEntity point)) continue;
            layout.noteCapturePoint(point.getBlockPos());
            if (!seen.add(point.getBlockPos().asLong())) continue;
            point.setOwnedTeam("");
            point.clearCaptureProgress();
            cleared++;
        }
        if (InvasionSession.isActive(level)) {
            InvasionHudTracker.push(level);
        }
        int n = cleared;
        source.sendSuccess(() -> Component.translatable(
                "command.tacz_sewv.debug.InvasionResetAllPoints.ok", n), true);
        return 1;
    }

    /** Toggles the crew-clip CSV ({@code logs/sewv-audio.csv}). One row per clip that actually plays. */
    private static int debugAudio(CommandSourceStack source) {
        try {
            boolean was = com.neoalive.tacz_sewv.debug.AudioSample.on;
            Path path = com.neoalive.tacz_sewv.debug.AudioSample.toggle();
            int rows = com.neoalive.tacz_sewv.debug.AudioSample.rows();
            source.sendSuccess(() -> Component.literal(was
                    ? "Audio sample OFF, " + rows + " rows in " + path
                    : "Audio sample ON, appending " + path
                            + " (time,hull,line,pool,clip,pool_size; clip matches the ogg number)"), true);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal("Audio sample failed: " + e.getMessage()));
            return 0;
        }
    }

    /** Toggles the per-tick {@code [sewv-artillery]} log line (server log; silent for idle crews). */
    private static int debugArtillery(CommandSourceStack source) {
        boolean on = com.neoalive.tacz_sewv.entity.ai.support.ArtillerySupport.toggleDebug();
        source.sendSuccess(() -> Component.literal("Artillery trace " + (on ? "ON" : "OFF")
                + " ([sewv-artillery] lines in the server log)"), true);
        return 1;
    }

    private static int debugPressure(CommandSourceStack source) {
        for (String line : com.neoalive.tacz_sewv.debug.PressureProbe.report(source.getLevel(), source.getPosition())) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    /** Holds RU/US planes idle for {@code seconds} so they form flights now; 0 releases them. */
    private static int debugFlights(CommandSourceStack source, int seconds) {
        var level = source.getLevel();
        long now = level.getGameTime();
        com.neoalive.tacz_sewv.entity.ai.plane.PlaneFlights.force(level, seconds > 0 ? now + seconds * 20L : Long.MIN_VALUE);
        source.sendSuccess(() -> Component.literal(seconds > 0
                ? "RU/US planes held in formation for " + seconds + " s" : "Formation hold released"), false);
        for (String line : com.neoalive.tacz_sewv.entity.ai.plane.PlaneFlights.summary(level)) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    private static int debugCommander(CommandSourceStack source) {
        var near = source.getLevel().getEntitiesOfClass(com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity.class,
                net.minecraft.world.phys.AABB.ofSize(source.getPosition(), 128, 128, 128));
        near.sort(java.util.Comparator.comparingDouble(c -> c.distanceToSqr(source.getPosition())));
        if (near.isEmpty()) {
            source.sendFailure(Component.literal("no commander within 64 blocks"));
            return 0;
        }
        for (String line : com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderBrainGoal.describe(near.get(0))) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    private static int debugGunnery(CommandSourceStack source) {
        for (String line : com.neoalive.tacz_sewv.debug.GunneryProbe.report(source.getLevel(), source.getPosition())) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    private static int debugPerf(CommandSourceStack source) {
        for (String line : PerfProbe.report(source.getLevel()).split("\n")) {
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    /** Tell clients to re-scan config/tacz_sewv/vehicle_skins/ without a restart. */
    private static int debugDump(CommandSourceStack source) {
        try {
            Path path = SewvDebugDump.write(source.getServer(), source.getLevel());
            source.sendSuccess(() -> Component.literal(
                    "Diagnostic written to " + path + ". Send this file."), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal("Dump failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int debugStartConfigFix(CommandSourceStack source) {
        try {
            SewvConfigFix.Result result = SewvConfigFix.quarantine();
            if (result.moved().isEmpty()) {
                source.sendSuccess(() -> Component.literal("StartConfigFix: no stale files moved."), false);
            } else {
                source.sendSuccess(() -> Component.literal(
                        "StartConfigFix: moved " + result.moved().size() + " file(s):"), false);
                for (SewvConfigFix.Move m : result.moved()) {
                    source.sendSuccess(() -> Component.literal(
                            "  " + m.from() + " -> " + m.to() + " (" + m.reason() + ")"), false);
                }
            }
            for (String note : result.notes()) {
                source.sendSuccess(() -> Component.literal(note), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal("StartConfigFix failed: " + e.getMessage()));
            return 0;
        }
    }

    /**
     * The work happens client-side: the skin folders ({@code unit_skins/}, {@code armor_skins/},
     * {@code vehicle_skins/}, legacy {@code skin_pools/}) live in the <b>client's</b> config directory,
     * which is not the machine this command ran on once a dedicated server is involved.
     */
    private static int debugReloadSkins(CommandSourceStack source, boolean reset) {
        PacketReloadVehicleSkins packet = new PacketReloadVehicleSkins(reset);
        if (source.getEntity() instanceof ServerPlayer player) {
            NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
        } else if (source.getServer() != null) {
            for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) {
                NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
            }
        }
        source.sendSuccess(() -> Component.translatable(reset
                ? "command.tacz_sewv.debug.reset_skins"
                : "command.tacz_sewv.debug.reload_skins"), true);
        return 1;
    }

    private static final double DEBUG_HELI_RANGE = 64.0;

    @Nullable
    private static VehicleEntity findDebugHelicopter(ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getLookAngle().scale(DEBUG_HELI_RANGE));
        AABB sweep = player.getBoundingBox().expandTowards(end.subtract(eye)).inflate(1.0);
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(
                player, eye, end, sweep,
                e -> e instanceof VehicleEntity v && HullFacts.isHelicopterHull(v) && e.isAlive(),
                DEBUG_HELI_RANGE * DEBUG_HELI_RANGE);
        if (hit != null && hit.getEntity() instanceof VehicleEntity looked) {
            return looked;
        }
        VehicleEntity nearest = null;
        double best = DEBUG_HELI_RANGE * DEBUG_HELI_RANGE;
        for (VehicleEntity v : player.level().getEntitiesOfClass(VehicleEntity.class,
                player.getBoundingBox().inflate(DEBUG_HELI_RANGE),
                e -> HullFacts.isHelicopterHull(e) && e.isAlive())) {
            double d = v.distanceToSqr(player);
            if (d < best) {
                best = d;
                nearest = v;
            }
        }
        return nearest;
    }

    // Reports each nearby owned PMC unit's current standing order, in the same precedence the
    // AI itself resolves them (see CrewTargetPriorityGoal/VehicleTargeting): escort, then a
    // mortar claim or fire mission, then a patrol/search area task, then formation, else idle.
    // Bounded by the same radius every other TDT order already scans within.
    private static int territory(CommandSourceStack source, int action) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("Territory debug is player-only."));
            return 0;
        }
        if (!com.neoalive.tacz_sewv.compat.OpenPacCompat.isLoaded()) {
            source.sendFailure(Component.literal("Territory Mode needs OpenPAC."));
            return 0;
        }
        switch (action) {
            case 0 -> {
                int n = com.neoalive.tacz_sewv.territory.TerritoryDebug.post(player);
                source.sendSuccess(() -> Component.literal("Territory: posted " + n + " unit(s) on your chunk."), false);
            }
            case 1 -> {
                int n = com.neoalive.tacz_sewv.territory.TerritoryDebug.clear(player);
                source.sendSuccess(() -> Component.literal("Territory: released " + n + " unit(s), mode off."), false);
            }
            default -> {
                for (String line : com.neoalive.tacz_sewv.territory.TerritoryDebug.dump(player)) {
                    source.sendSuccess(() -> Component.literal(line), false);
                }
            }
        }
        return 1;
    }

    private static int graceQuery(CommandSourceStack source) {
        GracePeriodData data = GracePeriodData.get(source.getServer());
        if (data == null || !GracePeriodData.active(source.getServer().overworld())) {
            source.sendSuccess(() -> Component.translatable("tacz_sewv.grace.query.inactive"), false);
        } else {
            source.sendSuccess(() -> Component.translatable("tacz_sewv.grace.query.active",
                    data.daysLeft(), data.ticksLeft()), false);
        }
        return 1;
    }

    private static int graceStart(CommandSourceStack source, long ticks) {
        GraceTickHandler.start(source.getServer(), ticks);
        source.sendSuccess(() -> Component.translatable("tacz_sewv.grace.started", ticks), true);
        return 1;
    }

    private static int graceStop(CommandSourceStack source) {
        GraceTickHandler.stop(source.getServer());
        source.sendSuccess(() -> Component.translatable("tacz_sewv.grace.stopped"), true);
        return 1;
    }

    private static int status(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("command.tacz_sewv.status.player_only"));
            return 0;
        }

        boolean[] any = {false};
        for (PmcUnitEntity pmc : player.level().getEntitiesOfClass(PmcUnitEntity.class,
                player.getBoundingBox().inflate(SewvConfig.BOARD_SCAN_RADIUS.get()))) {
            if (!pmc.isOwnedBy(player)) continue;
            any[0] = true;
            source.sendSuccess(() -> Component.translatable(
                    "command.tacz_sewv.status.line", pmc.getDisplayName(), describeStatus(pmc)), false);
        }
        if (!any[0]) {
            source.sendSuccess(() -> Component.translatable("command.tacz_sewv.status.none_owned"), false);
        }
        return 1;
    }

    private static Component describeStatus(PmcUnitEntity pmc) {
        if (((IEscort) pmc).tacz_sewv$isEscorting()) {
            return Component.translatable("command.tacz_sewv.status.escorting");
        }

        IMortarCrew mortarCrew = (IMortarCrew) pmc;
        if (mortarCrew.sewv$getMortarTargetId() != IMortarCrew.NO_MORTAR) {
            return Component.translatable("command.tacz_sewv.status.mortar");
        }
        FireMission mission = mortarCrew.sewv$getFireMission();
        if (mission != null) {
            return Component.translatable("command.tacz_sewv.status.fire_mission", mission.pos().toShortString());
        }

        IVehiclePatrol patrol = (IVehiclePatrol) pmc;
        if (patrol.sewv$isPatrolling()) {
            int mode = patrol.sewv$getPatrolMode();
            if (mode == IVehiclePatrol.MODE_CRUISE) {
                return Component.translatable("command.tacz_sewv.status.cruise");
            }
            String key = mode == IVehiclePatrol.MODE_SEARCH
                    ? "command.tacz_sewv.status.search" : "command.tacz_sewv.status.patrol";
            return Component.translatable(key, patrol.sewv$getPatrolRadius());
        }

        if (((IFormationMember) pmc).sewv$getFormationDirection() != null) {
            return Component.translatable("command.tacz_sewv.status.formation");
        }

        return Component.translatable("command.tacz_sewv.status.idle");
    }

    // One faction node under /sewv spawn, holding every vehicle/unit TYPE for that faction as its
    // own literal (ground/surface/plane/rotor/mortar/tow, plus medic/engineer/combatengineer for RU/US
    // and commander for PMC — SEM gives neither RU nor US a commander-equivalent, and medic/
    // engineer/combatengineer are SupportRole-only for PMC, held rather than spawned, so PMC gets
    // no support-unit literals here).
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> factionSpawn(
            String literal, TankFaction faction) {
        var node = Commands.literal(literal)
                .then(vehicleSpawn("ground", faction, TankFaction::groundPool,
                        WorldVehiclePools.Category.GROUND, true, false))
                .then(vehicleSpawn("surface", faction, TankFaction::surfacePool,
                        WorldVehiclePools.Category.SURFACE, false, true))
                .then(vehicleSpawn("plane", faction, TankFaction::planePool,
                        WorldVehiclePools.Category.PLANE, true, true))
                .then(vehicleSpawn("rotor", faction, TankFaction::rotorPool,
                        WorldVehiclePools.Category.ROTOR, true, false))
                .then(emplacementSpawn("mortar", faction, Emplacement.MORTAR, TankFaction::mortarPool))
                .then(emplacementSpawn("tow", faction, Emplacement.TOW, TankFaction::towPool));
        if (faction == TankFaction.PMC) {
            node.then(commanderSpawn("commander"));
        } else {
            boolean ru = faction == TankFaction.RU;
            node.then(supportSpawn("medic", ru, SupportRole.MEDIC))
                    .then(supportSpawn("engineer", ru, SupportRole.ENGINEER))
                    .then(supportSpawn("combatengineer", ru, SupportRole.COMBAT_ENGINEER));
        }
        return node;
    }

    // Support units take no vehicle id; only an optional position, like the emplacements.
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> supportSpawn(
            String literal, boolean ru, SupportRole role) {
        return Commands.literal(literal)
                .executes(ctx -> spawnSupport(ctx.getSource(), ru, role, null))
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(ctx -> spawnSupport(ctx.getSource(), ru, role,
                                BlockPosArgument.getLoadedBlockPos(ctx, "pos"))));
    }

    private static int spawnSupport(CommandSourceStack source, boolean ru, SupportRole role,
                                    @Nullable BlockPos explicitPos) {
        SpawnDeny.clear();
        ServerLevel level = source.getLevel();
        BlockPos pos = explicitPos != null
                ? explicitPos
                : TankSpawner.adjustHeight(level, BlockPos.containing(source.getPosition()));

        if (SupportSpawner.spawn(level, pos, ru, role) == null) return failSpawn(source);

        String label = (ru ? "RU " : "US ") + role.name().toLowerCase();
        source.sendSuccess(() -> Component.translatable(
                "command.tacz_sewv.spawn.success", label, pos.toShortString()), true);
        return 1;
    }

    // The Commander takes no vehicle id, like the other support units; owned by whoever ran the
    // command (if a player), so radio/order gating has someone to check against.
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> commanderSpawn(
            String literal) {
        return Commands.literal(literal)
                .executes(ctx -> spawnCommander(ctx.getSource(), null))
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(ctx -> spawnCommander(ctx.getSource(),
                                BlockPosArgument.getLoadedBlockPos(ctx, "pos"))));
    }

    private static int spawnCommander(CommandSourceStack source, @Nullable BlockPos explicitPos) {
        SpawnDeny.clear();
        ServerLevel level = source.getLevel();
        BlockPos pos = explicitPos != null
                ? explicitPos
                : TankSpawner.adjustHeight(level, BlockPos.containing(source.getPosition()));
        UUID ownerId = source.getEntity() instanceof ServerPlayer player ? player.getUUID() : null;

        if (com.neoalive.tacz_sewv.spawn.PmcCommanderSpawner.spawn(level, pos, ownerId) == null) {
            return failSpawn(source);
        }

        source.sendSuccess(() -> Component.translatable(
                "command.tacz_sewv.spawn.success", "PMC Commander", pos.toShortString()), true);
        return 1;
    }

    // Same optional-arg shape as vehicleSpawn: pool id and/or position.
    //   /sewv spawn ru mortar                              random from mortar pool
    //   /sewv spawn ru mortar superbwarfare:mortar         that id at the source
    //   /sewv spawn ru mortar <x y z>                      random at coordinates
    //   /sewv spawn ru mortar <x y z> superbwarfare:mortar
    //   /sewv spawn ru tow superbwarfare:type_63           tow pool likewise
    // A mortar spawned this way has no fire mission — it shoots what its crew can see, the
    // same as one a player ordered a unit onto. The mortar_shelling event is what hands out
    // standing missions.
    // Every crew arrives able to fire. RU/US crews carry an unlimited issued supply (they have
    // no inventory to hold a stack in); a PMC crew gets its inventory filled with real stacks
    // it can run out of and the owner can top up (sneak+right-click).
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> emplacementSpawn(
            String literal, TankFaction faction, Emplacement type,
            BiFunction<TankFaction, ServerLevel, List<? extends String>> pool) {
        return Commands.literal(literal)
                .executes(ctx -> spawnEmplacement(ctx.getSource(), faction, type, pool, null, null))
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(ctx -> spawnEmplacement(ctx.getSource(), faction, type, pool, null,
                                BlockPosArgument.getLoadedBlockPos(ctx, "pos")))
                        .then(Commands.argument("vehicle", StringArgumentType.greedyString())
                                .suggests((c, b) -> suggestPool(c.getSource(), pool, faction, null, b))
                                .executes(ctx -> spawnEmplacement(ctx.getSource(), faction, type, pool,
                                        StringArgumentType.getString(ctx, "vehicle"),
                                        BlockPosArgument.getLoadedBlockPos(ctx, "pos")))))
                .then(Commands.argument("vehicle", StringArgumentType.greedyString())
                        .suggests((c, b) -> suggestPool(c.getSource(), pool, faction, null, b))
                        .executes(ctx -> spawnEmplacement(ctx.getSource(), faction, type, pool,
                                StringArgumentType.getString(ctx, "vehicle"), null)));
    }

    private static int spawnEmplacement(CommandSourceStack source, TankFaction faction,
                                        Emplacement type,
                                        BiFunction<TankFaction, ServerLevel, List<? extends String>> pool,
                                        @Nullable String vehicleId, @Nullable BlockPos explicitPos) {
        SpawnDeny.clear();
        ServerLevel level = source.getLevel();

        if (vehicleId != null && !pool.apply(faction, level).contains(vehicleId)) {
            source.sendFailure(Component.translatable(
                    "command.tacz_sewv.spawn.not_in_pool", vehicleId, faction.name()));
            return 0;
        }

        UUID ownerId = faction == TankFaction.PMC && source.getEntity() instanceof ServerPlayer player
                ? player.getUUID() : null;

        BlockPos pos = explicitPos != null
                ? explicitPos
                : TankSpawner.adjustHeight(level, BlockPos.containing(source.getPosition()));

        VehicleEntity weapon = com.neoalive.tacz_sewv.spawn.SupportSpawner.withoutCompanions(
                () -> EmplacementSpawner.spawn(level, pos, type, faction, ownerId, null, vehicleId));
        if (weapon == null) return failSpawn(source);
        VehicleDrops.markCrewAndHull(weapon);

        source.sendSuccess(() -> Component.translatable(
                "command.tacz_sewv.spawn.success", faction.name(), pos.toShortString()), true);
        return 1;
    }

    // Each vehicle literal takes an OPTIONAL role, an OPTIONAL spawn position and an OPTIONAL vehicle id:
    //   /sewv spawn us tank                     random vehicle at the source (ground-snapped)
    //   /sewv spawn us tank <id>                that vehicle at the source
    //   /sewv spawn us tank <x y z>             random vehicle at the coordinates (given Y)
    //   /sewv spawn us tank <x y z> <id>        that vehicle at the coordinates
    //   /sewv spawn us tank ifv [pos] [id]      the same, picking only among pool entries with that role
    // A role is a literal (ifv, carrier, anti_air, ...), so it never parses as a position or an id. With
    // no entry carrying it the pick falls back to the whole pool, as every role spawn does.
    // The pos branch is registered BEFORE the vehicle branch so numeric input parses
    // as coordinates; a namespaced vehicle id can't parse as a BlockPos, so it falls
    // through to the greedy vehicle branch. The id stays a greedy string (a ':' needs
    // no quoting) and tab-completion still suggests the faction's configured pool.
    //
    // One shape for all four hull classes — they differ only in which pool they suggest/
    // validate against, which spawner they call (all share one signature), whether the
    // no-explicit-pos fallback snaps to ground (ships don't: findClearWaterSpawn resolves
    // its own per-column Y while spiralling for water), and whether the success message
    // reports the requested or the spawned hull's actual position (ship/plane: the
    // spawner relocates them).
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> vehicleSpawn(
            String literal, TankFaction faction,
            BiFunction<TankFaction, ServerLevel, List<? extends String>> pool,
            WorldVehiclePools.Category spawner, boolean snapToGround, boolean reportActualPos) {
        var root = Commands.literal(literal);
        for (com.neoalive.tacz_sewv.util.VehicleTags.Tag role : com.neoalive.tacz_sewv.util.VehicleTags.Tag.values()) {
            if (role.hullClass()) continue;
            root.then(vehicleSpawnArgs(Commands.literal(role.name().toLowerCase(java.util.Locale.ROOT)), faction,
                    pool, spawner, snapToGround, reportActualPos, role));
        }
        return vehicleSpawnArgs(root, faction, pool, spawner, snapToGround, reportActualPos, null);
    }

    /** {@code [pos] [vehicle]} under {@code node}, picking with {@code role} when it is not null. */
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> vehicleSpawnArgs(
            com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> node, TankFaction faction,
            BiFunction<TankFaction, ServerLevel, List<? extends String>> pool,
            WorldVehiclePools.Category spawner, boolean snapToGround, boolean reportActualPos,
            @Nullable com.neoalive.tacz_sewv.util.VehicleTags.Tag role) {
        return node
                .executes(ctx -> spawnVehicle(ctx.getSource(), faction, pool, spawner,
                        snapToGround, reportActualPos, null, null, role))
                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                        .executes(ctx -> spawnVehicle(ctx.getSource(), faction, pool, spawner,
                                snapToGround, reportActualPos, null,
                                BlockPosArgument.getLoadedBlockPos(ctx, "pos"), role))
                        .then(Commands.argument("vehicle", StringArgumentType.greedyString())
                                .suggests((c, b) -> suggestPool(c.getSource(), pool, faction, role, b))
                                .executes(ctx -> spawnVehicle(ctx.getSource(), faction, pool,
                                        spawner, snapToGround, reportActualPos,
                                        StringArgumentType.getString(ctx, "vehicle"),
                                        BlockPosArgument.getLoadedBlockPos(ctx, "pos"), role))))
                .then(Commands.argument("vehicle", StringArgumentType.greedyString())
                        .suggests((c, b) -> suggestPool(c.getSource(), pool, faction, role, b))
                        .executes(ctx -> spawnVehicle(ctx.getSource(), faction, pool, spawner,
                                snapToGround, reportActualPos,
                                StringArgumentType.getString(ctx, "vehicle"), null, role)));
    }

    /** Pool suggestions, narrowed to the entries carrying {@code role} when one was typed (all of them if none do). */
    private static CompletableFuture<Suggestions> suggestPool(CommandSourceStack source,
                                                              BiFunction<TankFaction, ServerLevel, List<? extends String>> pool,
                                                              TankFaction faction,
                                                              @Nullable com.neoalive.tacz_sewv.util.VehicleTags.Tag role,
                                                              SuggestionsBuilder builder) {
        List<? extends String> ids = pool.apply(faction, source.getLevel());
        if (role != null) {
            List<String> withRole = ids.stream()
                    .filter(id -> com.neoalive.tacz_sewv.util.VehicleTags.has(
                            com.neoalive.tacz_sewv.util.VehicleIndex.rolesOf(source.getLevel(), id), role))
                    .map(String::valueOf)
                    .toList();
            if (!withRole.isEmpty()) return SharedSuggestionProvider.suggest(withRole, builder);
        }
        return SharedSuggestionProvider.suggest(ids.stream().map(String::valueOf), builder);
    }

    private static CompletableFuture<Suggestions> suggestPool(CommandSourceStack source,
                                                              BiFunction<TankFaction, ServerLevel, List<? extends String>> pool,
                                                              TankFaction faction,
                                                              SuggestionsBuilder builder) {
        return SharedSuggestionProvider.suggest(
                pool.apply(faction, source.getLevel()).stream().map(String::valueOf), builder);
    }

    private static int spawnVehicle(CommandSourceStack source, TankFaction faction,
                                    BiFunction<TankFaction, ServerLevel, List<? extends String>> pool,
                                    WorldVehiclePools.Category spawner, boolean snapToGround,
                                    boolean reportActualPos,
                                    @Nullable String vehicleId, @Nullable BlockPos explicitPos,
                                    @Nullable com.neoalive.tacz_sewv.util.VehicleTags.Tag role) {
        SpawnDeny.clear();
        ServerLevel level = source.getLevel();

        // A specific id is only honored if the world pool actually contains it — catch
        // it here so the operator gets a clear reason rather than the generic failure.
        if (vehicleId != null && !pool.apply(faction, level).contains(vehicleId)) {
            source.sendFailure(Component.translatable(
                    "command.tacz_sewv.spawn.not_in_pool", vehicleId, faction.name()));
            return 0;
        }

        // A PMC crew spawned by a player belongs to that player, so it answers
        // to their SEM command menu; RU/US crews are never owned.
        UUID ownerId = faction == TankFaction.PMC && source.getEntity() instanceof ServerPlayer player
                ? player.getUUID() : null;

        // Explicit coordinates are used exactly as given (the operator's Y is respected);
        // with none, fall back to the source position — snapped to ground unless the hull
        // resolves its own placement (ship).
        BlockPos pos = explicitPos != null
                ? explicitPos
                : snapToGround
                ? TankSpawner.adjustHeight(level, BlockPos.containing(source.getPosition()))
                : BlockPos.containing(source.getPosition());
        // Through the pool: an SBW id or a Limitless Vehicles id, whichever the pool entry is.
        net.minecraft.world.entity.Entity hull = com.neoalive.tacz_sewv.spawn.SupportSpawner.withoutCompanions(
                () -> TankSpawner.spawnFromPool(level, pos, faction, spawner, ownerId, vehicleId, role));

        if (hull == null) return failSpawn(source);
        if (hull instanceof VehicleEntity sbwHull) VehicleDrops.markCrewAndHull(sbwHull);

        BlockPos reported = reportActualPos ? hull.blockPosition() : pos;
        source.sendSuccess(() -> Component.translatable(
                "command.tacz_sewv.spawn.success", faction.name(), reported.toShortString()), true);
        return 1;
    }

    private static int failSpawn(CommandSourceStack source) {
        source.sendFailure(SpawnDeny.component());
        SpawnDeny.clear();
        return 0;
    }

    private static TankFaction parseTankFaction(String name) {
        return switch (name.toLowerCase()) {
            case "us" -> TankFaction.US;
            case "pmc" -> TankFaction.PMC;
            default -> TankFaction.RU;
        };
    }
}
