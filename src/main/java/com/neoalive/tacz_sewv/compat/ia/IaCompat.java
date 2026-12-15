package com.neoalive.tacz_sewv.compat.ia;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.fml.ModList;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.compat.boarding.BoardingMotion;

/**
 * Soft-compat facade for interactive_animation, which plays the crew boarding scenes.
 *
 * <p>Shared code calls only this class. It imports no IA type: every method is
 * {@code present() && IaScenes.x(...)}, so with the mod absent no IA class is ever loaded.
 */
public final class IaCompat {

    public static final String MODID = "interactive_animation";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile Boolean present;

    /** How a request to play a boarding scene went. BUSY: the hull is in another scene, try again. */
    public enum Result { PLAYING, BUSY, REFUSED }

    /** A scene in progress: the hull it is on and the game tick it must be over by. */
    record Active(int hullId, long deadline) {}

    /** Scenes in progress, by unit id. Server thread. */
    private static final Map<Integer, Active> ACTIVE = new ConcurrentHashMap<>();
    /** Slack past a scene's own length before its entry is treated as stale. */
    private static final int DEADLINE_SLACK = 40;

    private IaCompat() {}

    public static boolean present() {
        Boolean p = present;
        if (p == null) {
            p = ModList.get() != null && ModList.get().isLoaded(MODID);
            present = p;
        }
        return p;
    }

    /** Common setup: animated crew boarding needs both IA and the boarding mod's planner. */
    public static void init() {
        if (!present()) return;
        if (BoardingMotion.present()) {
            LOGGER.info("[sewv] interactive_animation and superbwarfare_boarding present: crews board animated");
        } else {
            LOGGER.info("[sewv] interactive_animation present without superbwarfare_boarding: crews mount plainly");
        }
    }

    /** IA and the boarding mod's planner are both usable. */
    public static boolean boardingAvailable() {
        return present() && BoardingMotion.present();
    }

    /** True while {@code entity} is playing a boarding scene. */
    public static boolean inScene(Entity entity) {
        Active a = ACTIVE.get(entity.getId());
        return a != null && entity.level().getGameTime() <= a.deadline();
    }

    /** True while anyone is climbing onto {@code hull}. */
    public static boolean boardingOnto(VehicleEntity hull) {
        if (ACTIVE.isEmpty()) return false;
        long now = hull.level().getGameTime();
        for (Active a : ACTIVE.values()) {
            if (a.hullId() == hull.getId() && now <= a.deadline()) return true;
        }
        return false;
    }

    /**
     * Plays the boarding scene. {@code mount} runs on the server thread at the scene's mount marker.
     * False when IA is absent or refused, and then the caller mounts plainly.
     */
    public static Result board(AbstractUnit unit, VehicleEntity hull, BoardingMotion.Plan plan, Runnable mount) {
        if (!boardingAvailable() || inScene(unit)) return Result.REFUSED;
        if (boardingOnto(hull)) return Result.BUSY;
        long now = unit.level().getGameTime();
        prune(now);
        ACTIVE.put(unit.getId(), new Active(hull.getId(), now + plan.ticks() + DEADLINE_SLACK));
        Result result;
        try {
            result = IaScenes.board(unit, hull, plan, () -> {
                end(unit);
                mount.run();
            });
        } catch (Throwable t) {
            LOGGER.warn("[sewv] boarding scene failed for unit {}", unit.getId(), t);
            result = Result.REFUSED;
        }
        if (result != Result.PLAYING) ACTIVE.remove(unit.getId());
        return result;
    }

    static void end(Entity unit) {
        ACTIVE.remove(unit.getId());
    }

    public static void clear() {
        ACTIVE.clear();
    }

    private static void prune(long now) {
        ACTIVE.values().removeIf(a -> now > a.deadline());
    }
}
