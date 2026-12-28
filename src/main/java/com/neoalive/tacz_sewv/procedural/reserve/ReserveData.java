package com.neoalive.tacz_sewv.procedural.reserve;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/**
 * Event squads and vehicles waiting for room in the active unit budget ({@link Reserves}). Saved on the overworld,
 * where all events run. Expiry is an absolute game time.
 */
public final class ReserveData extends SavedData {

    private static final String DATA_NAME = "tacz_sewv_reserves";

    /** Men in one held squad, so a big one can enter in parts. */
    public static final int SQUAD = 8;
    public static final long LIFETIME_TICKS = 24_000L;
    /** Records tried for an entry spot in one pass. A failed one goes to the back of the line. */
    private static final int TRIES = 6;

    /** A squad on foot ({@code vehicle} null, {@code units} men), or one crewed vehicle ({@code units} seats). */
    public static final class Held {
        public final String event;
        public final boolean ru;
        public final BlockPos rally;
        public final long expiresAt;
        @Nullable
        public final String vehicle;
        @Nullable
        public final Category category;
        public int units;

        Held(String event, boolean ru, BlockPos rally, long expiresAt, @Nullable String vehicle,
                @Nullable Category category, int units) {
            this.event = event;
            this.ru = ru;
            this.rally = rally;
            this.expiresAt = expiresAt;
            this.vehicle = vehicle;
            this.category = category;
            this.units = units;
        }
    }

    private final List<Held> held = new ArrayList<>();

    public static ReserveData get(ServerLevel overworld) {
        return overworld.getDataStorage().computeIfAbsent(ReserveData::load, ReserveData::new, DATA_NAME);
    }

    /** A vehicle with more seats than the whole budget still fits an empty field. */
    public static boolean admits(int active, int cost, int budget) {
        return budget <= 0 || active + Math.min(cost, budget) <= budget;
    }

    /** One more man of the event whose records start at {@code mark}. */
    public void holdMan(int mark, String event, boolean ru, BlockPos at, long now) {
        for (int i = this.held.size() - 1; i >= mark; i--) {
            Held h = this.held.get(i);
            if (h.vehicle == null && h.ru == ru && h.units < SQUAD) {
                h.units++;
                setDirty();
                return;
            }
        }
        add(new Held(event, ru, at.immutable(), now + LIFETIME_TICKS, null, null, 1));
    }

    public void holdVehicle(String event, boolean ru, BlockPos at, long now, String id, Category category, int seats) {
        add(new Held(event, ru, at.immutable(), now + LIFETIME_TICKS, id, category, seats));
    }

    private void add(Held h) {
        this.held.add(h);
        setDirty();
    }

    /**
     * Who enters next: the side with fewer active units first, oldest first within it, if there is room and
     * {@code canEnter} finds a spot. The other side only when the weaker one has nobody who can.
     */
    @Nullable
    public Held next(int ruActive, int usActive, int budget, Predicate<Held> canEnter) {
        boolean ruFirst = ruActive <= usActive;
        for (boolean ru : new boolean[] {ruFirst, !ruFirst}) {
            int tries = 0;
            for (Held h : List.copyOf(this.held)) {
                if (h.ru != ru || !admits(ruActive + usActive, h.units, budget)) continue;
                if (canEnter.test(h)) return h;
                putBack(h);
                if (++tries >= TRIES) break;
            }
        }
        return null;
    }

    public void putBack(Held h) {
        if (this.held.remove(h)) add(h);
    }

    /** {@code units} of this record are in the world now. A vehicle is always taken whole. */
    public void entered(Held h, int units) {
        h.units -= units;
        if (h.vehicle != null || h.units <= 0) this.held.remove(h);
        setDirty();
    }

    public int size() {
        return this.held.size();
    }

    /** Forgets what an event that failed after all had held. */
    public void rollBack(int mark) {
        if (this.held.size() <= mark) return;
        this.held.subList(mark, this.held.size()).clear();
        setDirty();
    }

    /** Drops what waited too long and answers how many units that was. */
    public int expire(long now) {
        int before = units();
        if (this.held.removeIf(h -> now >= h.expiresAt)) setDirty();
        return before - units();
    }

    public int units() {
        int n = 0;
        for (Held h : this.held) n += h.units;
        return n;
    }

    public static ReserveData load(CompoundTag tag) {
        ReserveData data = new ReserveData();
        ListTag list = tag.getList("Held", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            int units = t.getInt("Units");
            if (units <= 0) continue;
            String vehicle = t.contains("Vehicle") ? t.getString("Vehicle") : null;
            Category category = null;
            if (vehicle != null) {
                try {
                    category = Category.valueOf(t.getString("Category"));
                } catch (IllegalArgumentException unknown) {
                    continue;
                }
            }
            data.held.add(new Held(t.getString("Event"), t.getBoolean("Ru"), BlockPos.of(t.getLong("Rally")),
                    t.getLong("Expires"), vehicle, category, units));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Held h : this.held) {
            CompoundTag t = new CompoundTag();
            t.putString("Event", h.event);
            t.putBoolean("Ru", h.ru);
            t.putLong("Rally", h.rally.asLong());
            t.putLong("Expires", h.expiresAt);
            t.putInt("Units", h.units);
            if (h.vehicle != null && h.category != null) {
                t.putString("Vehicle", h.vehicle);
                t.putString("Category", h.category.name());
            }
            list.add(t);
        }
        tag.put("Held", list);
        return tag;
    }
}
