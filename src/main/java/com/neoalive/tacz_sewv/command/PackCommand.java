package com.neoalive.tacz_sewv.command;

import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import com.neoalive.tacz_sewv.config.PackDiagnostics;
import com.neoalive.tacz_sewv.config.PackFiles;
import com.neoalive.tacz_sewv.config.PackPublisher;
import com.neoalive.tacz_sewv.config.PackSettings;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

final class PackCommand {

    private PackCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> pack() {
        return Commands.literal("pack").requires(source -> source.hasPermission(2))
                .then(Commands.literal("publish")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("version", StringArgumentType.string())
                                        .executes(ctx -> publish(ctx, false))
                                        .then(Commands.literal("sem_loadouts").executes(ctx -> publish(ctx, true))))))
                .then(Commands.literal("import")
                        .then(Commands.literal("preview").executes(ctx -> PackFiles.importPack(ctx.getSource(), false)))
                        .then(Commands.literal("apply").executes(ctx -> PackFiles.importPack(ctx.getSource(), true))))
                .then(Commands.literal("check").executes(ctx -> PackDiagnostics.check(ctx.getSource())))
                .then(Commands.literal("follow")
                        .then(Commands.literal("preview").then(Commands.argument("keys", StringArgumentType.greedyString())
                                .executes(ctx -> PackSettings.follow(ctx.getSource(), StringArgumentType.getString(ctx, "keys"), false))))
                        .then(Commands.literal("apply").then(Commands.argument("keys", StringArgumentType.greedyString())
                                .executes(ctx -> PackSettings.follow(ctx.getSource(), StringArgumentType.getString(ctx, "keys"), true))))
                        .then(Commands.literal("undo").executes(ctx -> PackSettings.undo(ctx.getSource()))));
    }

    private static int publish(CommandContext<CommandSourceStack> context, boolean semLoadouts) {
        return PackPublisher.publish(context.getSource(), StringArgumentType.getString(context, "name"),
                StringArgumentType.getString(context, "version"), semLoadouts);
    }

    static LiteralArgumentBuilder<CommandSourceStack> config() {
        return Commands.literal("config").requires(source -> source.hasPermission(2))
                .then(Commands.literal("get").then(Commands.argument("key", StringArgumentType.string())
                        .executes(ctx -> PackSettings.get(ctx.getSource(), StringArgumentType.getString(ctx, "key")))));
    }

    static LiteralArgumentBuilder<CommandSourceStack> poolQuery(boolean contains) {
        var category = Commands.argument("category", StringArgumentType.word()).suggests((ctx, builder) ->
                SharedSuggestionProvider.suggest(java.util.Arrays.stream(Category.values())
                        .map(value -> value.name().toLowerCase(Locale.ROOT)), builder));
        if (contains) {
            category.then(Commands.argument("id", net.minecraft.commands.arguments.ResourceLocationArgument.id()).executes(ctx -> query(ctx, true)));
        } else {
            category.executes(ctx -> query(ctx, false));
        }
        return Commands.literal(contains ? "contains" : "list").then(Commands.argument("faction", StringArgumentType.word())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(List.of("ru", "us", "pmc"), builder))
                .then(category));
    }

    private static int query(CommandContext<CommandSourceStack> context, boolean contains) {
        CommandSourceStack source = context.getSource();
        TankFaction faction;
        Category category;
        try {
            faction = TankFaction.valueOf(StringArgumentType.getString(context, "faction").toUpperCase(Locale.ROOT));
            category = Category.valueOf(StringArgumentType.getString(context, "category").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("Unknown faction or pool category"));
            return 0;
        }
        List<String> entries = WorldVehiclePools.get(source.getLevel()).effectiveList(faction, category);
        if (!contains) {
            PackFiles.info(source, entries.isEmpty() ? "Pool is empty" : String.join(", ", entries));
            return entries.size();
        }
        ResourceLocation id = context.getArgument("id", ResourceLocation.class);
        return entries.contains(id.toString()) ? 1 : 0;
    }
}
