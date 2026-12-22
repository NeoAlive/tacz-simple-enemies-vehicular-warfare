package com.neoalive.tacz_sewv.entity.ai.command.platoon;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Domain;

/**
 * What the player decided about platoons, for the whole world: who was joined to which commander, and who was
 * told to stay out. Keyed by entity UUID, so it survives unloading and restarts. Auto platoons are never here.
 */
public final class PlatoonRoster extends SavedData {

    private static final String DATA_NAME = "tacz_sewv_platoons";

    private final Map<UUID, UUID> leaderOf = new HashMap<>();
    /** A commander is in here exactly while he has a joined member. */
    private final Map<UUID, Domain> domains = new HashMap<>();
    /** Exited units: never picked up automatically again until joined. */
    private final Set<UUID> loners = new HashSet<>();

    public static PlatoonRoster get(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(PlatoonRoster::load, PlatoonRoster::new, DATA_NAME);
    }

    private static PlatoonRoster load(CompoundTag nbt) {
        PlatoonRoster r = new PlatoonRoster();
        for (Tag t : nbt.getList("Platoons", Tag.TAG_COMPOUND)) {
            CompoundTag p = (CompoundTag) t;
            UUID commander = p.getUUID("Commander");
            Domain domain = Domain.LAND;
            for (Domain d : Domain.values()) {
                if (d.name().equals(p.getString("Domain"))) domain = d;
            }
            for (Tag m : p.getList("Members", Tag.TAG_INT_ARRAY)) r.leaderOf.put(NbtUtils.loadUUID(m), commander);
            r.domains.put(commander, domain);
        }
        r.domains.keySet().retainAll(new HashSet<>(r.leaderOf.values()));
        for (Tag t : nbt.getList("Loners", Tag.TAG_INT_ARRAY)) r.loners.add(NbtUtils.loadUUID(t));
        return r;
    }

    @Override
    public CompoundTag save(CompoundTag nbt) {
        ListTag platoons = new ListTag();
        this.domains.forEach((commander, domain) -> {
            CompoundTag p = new CompoundTag();
            p.putUUID("Commander", commander);
            p.putString("Domain", domain.name());
            ListTag members = new ListTag();
            this.leaderOf.forEach((m, c) -> {
                if (c.equals(commander)) members.add(NbtUtils.createUUID(m));
            });
            p.put("Members", members);
            platoons.add(p);
        });
        nbt.put("Platoons", platoons);
        ListTag out = new ListTag();
        for (UUID id : this.loners) out.add(NbtUtils.createUUID(id));
        nbt.put("Loners", out);
        return nbt;
    }

    @Nullable
    public UUID leaderOf(UUID unit) {
        return this.leaderOf.get(unit);
    }

    /** The domain of this commander's player-made platoon, or null when he has none. */
    @Nullable
    public Domain domainOf(UUID commander) {
        return this.domains.get(commander);
    }

    public boolean isLoner(UUID unit) {
        return this.loners.contains(unit);
    }

    void join(UUID unit, UUID commander, Domain domain) {
        release(unit);
        this.leaderOf.put(unit, commander);
        this.domains.putIfAbsent(commander, domain);
        this.loners.remove(unit);
        this.loners.remove(commander);
        setDirty();
    }

    /** Takes a unit off its platoon. The platoon goes with its last joined member. */
    void release(UUID unit) {
        UUID commander = this.leaderOf.remove(unit);
        if (commander == null) return;
        if (!this.leaderOf.containsValue(commander)) this.domains.remove(commander);
        setDirty();
    }

    void disband(UUID commander) {
        if (this.domains.remove(commander) == null) return;
        this.leaderOf.values().removeIf(commander::equals);
        setDirty();
    }

    void exile(UUID unit) {
        release(unit);
        disband(unit);
        if (this.loners.add(unit)) setDirty();
    }

    /** Dead or discarded, as a member or as a commander. */
    void forget(UUID unit) {
        release(unit);
        disband(unit);
        if (this.loners.remove(unit)) setDirty();
    }
}
