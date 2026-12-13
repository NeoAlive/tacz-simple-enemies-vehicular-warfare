package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.config.SewvConfig;

/**
 * Tells a PMC crew's owner on the action bar when a fire mission sits in one of the gun's dead
 * zones (depression, elevation, traverse, range), and when it comes back into the envelope.
 * Sent on a change of verdict only, at most once per {@link #MIN_GAP_TICKS}; the first verdict
 * after a new designation is always sent. RU/US crews have nobody to tell.
 */
public final class ArtilleryEnvelopeReport {

    private static final long MIN_GAP_TICKS = 60L;

    private record Last(ArtilleryEnvelope.Kind kind, long at) {}

    private static final Map<VehicleEntity, Last> LAST = new WeakHashMap<>();

    private ArtilleryEnvelopeReport() {}

    /** A new designation reached this crew: its next verdict is reported whatever it is. */
    public static void reset(AbstractUnit crew) {
        if (crew.getVehicle() instanceof VehicleEntity hull) LAST.remove(hull);
    }

    public static void update(VehicleEntity hull, AbstractUnit gunner, ArtilleryEnvelope.Verdict verdict) {
        if (!SewvConfig.ARTILLERY_ENVELOPE_REPORTS.get()) return;
        long now = gunner.level().getGameTime();
        Last last = LAST.get(hull);
        if (last != null && last.kind() == verdict.kind()) return;
        if (last != null && now - last.at() < MIN_GAP_TICKS) return;
        LAST.put(hull, new Last(verdict.kind(), now));
        send(hull, gunner, verdict);
    }

    private static void send(VehicleEntity hull, AbstractUnit gunner, ArtilleryEnvelope.Verdict v) {
        ServerPlayer player = recipient(gunner);
        if (player == null) return;
        String key = "message.tacz_sewv.artillery.envelope." + v.kind().name().toLowerCase(Locale.ROOT);
        Component msg = Component.translatable(key, hull.getDisplayName(), whole(v.range()),
                        tenth(v.neededDeg()), tenth(v.limitDeg()))
                .withStyle(v.fires() ? ChatFormatting.GREEN : ChatFormatting.GOLD);
        player.displayClientMessage(msg, true);
    }

    @Nullable
    private static ServerPlayer recipient(AbstractUnit gunner) {
        if (!(gunner instanceof PmcUnitEntity pmc) || !(gunner.level() instanceof ServerLevel level)) return null;
        UUID owner = pmc.getOwnerUUID();
        return owner == null ? null : level.getServer().getPlayerList().getPlayer(owner);
    }

    private static String whole(double d) {
        return Double.isFinite(d) ? String.format(Locale.ROOT, "%.0f", d) : "?";
    }

    private static String tenth(double d) {
        return Double.isFinite(d) ? String.format(Locale.ROOT, "%.1f", d) : "?";
    }
}
