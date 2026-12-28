package com.neoalive.tacz_sewv.procedural.reserve;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/** Headless check of the reserve records: counts, balance, save and load. {@code ./gradlew selfCheckReserves}. */
public final class ReservesSelfCheck {

    private static final BlockPos AT = new BlockPos(-300, 70, 4000);

    public static void main(String[] args) {
        budget();
        squads();
        rollBack();
        balance();
        nothingLost();
        saveAndLoad();
        System.out.println("ReservesSelfCheck OK");
    }

    private static void budget() {
        assert ReserveData.admits(499, 1, 500) && !ReserveData.admits(500, 1, 500);
        assert ReserveData.admits(495, 5, 500) && !ReserveData.admits(496, 5, 500) : "a vehicle is let in whole or not at all";
        assert ReserveData.admits(100_000, 50, 0) : "0 is no cap";
        assert ReserveData.admits(0, 11, 10) && !ReserveData.admits(1, 11, 10) : "a hull bigger than the budget is not stuck forever";
    }

    private static void squads() {
        ReserveData d = new ReserveData();
        for (int i = 0; i < 20; i++) d.holdMan(0, "a", i % 2 == 0, AT, 0);
        assert d.units() == 20 && d.size() == 4 : "ten a side is two squads each, got " + d.size();
        int mark = d.size();
        d.holdMan(mark, "b", true, AT, 0);
        assert d.size() == mark + 1 : "a later event never tops up an earlier one's squad";
    }

    private static void rollBack() {
        ReserveData d = new ReserveData();
        d.holdMan(0, "a", true, AT, 0);
        int mark = d.size();
        d.holdMan(mark, "b", true, AT, 0);
        d.holdVehicle("b", false, AT, 0, "x:y", Category.GROUND, 4);
        d.rollBack(mark);
        assert d.units() == 1 : "a failed event leaves nothing behind, and nobody else's goes with it";
    }

    private static void balance() {
        ReserveData d = new ReserveData();
        d.holdMan(0, "a", true, AT, 0);
        d.holdMan(0, "a", false, AT, 0);
        assert !d.next(5, 3, 100, h -> true).ru && d.next(3, 5, 100, h -> true).ru : "the weaker side first";
        assert d.next(3, 5, 100, h -> !h.ru) != null : "the other side when the weaker has no way in";
        assert d.next(50, 50, 100, h -> true) == null : "no room, nobody";
        assert d.next(500, 500, 0, h -> true) != null : "cap switched off, the rest comes in";
        assert d.units() == 2 : "asking moves records, never loses them";
    }

    /** Units entering in parts, some spots failing, the budget opening and closing: in + waiting stays the total. */
    private static void nothingLost() {
        ReserveData d = new ReserveData();
        java.util.Random rnd = new java.util.Random(7);
        int total = 0;
        for (int i = 0; i < 90; i++) {
            d.holdMan(0, "a", rnd.nextBoolean(), AT, 0);
            total++;
        }
        for (int i = 0; i < 12; i++) {
            d.holdVehicle("a", rnd.nextBoolean(), AT, 0, "x:y", Category.ROTOR, 5);
            total += 5;
        }
        int ru = 30;
        int us = 30;
        int in = 0;
        for (int t = 0; t < 5000 && d.size() > 0; t++) {
            ReserveData.Held h = d.next(ru, us, 60, x -> rnd.nextInt(3) > 0);
            if (h != null) {
                int n = h.vehicle != null ? h.units : 1 + rnd.nextInt(h.units);
                if (h.ru) ru += n;
                else us += n;
                in += n;
                d.entered(h, n);
            }
            assert ru + us <= 60 : "over budget";
            assert in + d.units() == total : "lost or doubled at " + t;
            if (ru > 0 && rnd.nextInt(2) == 0) ru--;
            if (us > 0 && rnd.nextInt(2) == 0) us--;
        }
        assert in == total && d.size() == 0 : "everyone gets in the end, still waiting " + d.units();
    }

    private static void saveAndLoad() {
        ReserveData d = new ReserveData();
        for (int i = 0; i < 11; i++) d.holdMan(0, "a", true, AT, 100);
        d.holdVehicle("b", false, AT, 200, "x:tank", Category.SURFACE, 4);
        CompoundTag tag = d.save(new CompoundTag());
        ReserveData back = ReserveData.load(tag);
        assert back.save(new CompoundTag()).equals(tag) : "same after a round trip";
        assert back.units() == 15 && back.size() == 3;
        assert back.expire(100 + ReserveData.LIFETIME_TICKS - 1) == 0;
        assert back.expire(100 + ReserveData.LIFETIME_TICKS) == 11 && back.units() == 4 : "each record on its own clock";
        tag.getList("Held", 10).getCompound(2).putString("Category", "NOPE");
        assert ReserveData.load(tag).units() == 11 : "an unknown class is dropped, the rest loads";
    }
}
