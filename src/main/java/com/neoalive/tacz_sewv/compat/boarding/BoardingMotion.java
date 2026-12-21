package com.neoalive.tacz_sewv.compat.boarding;

import java.lang.reflect.Method;
import java.util.List;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.config.server.VehicleConfig;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.logging.LogUtils;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.ModList;
import org.joml.Vector3d;
import org.slf4j.Logger;

/**
 * Crew boarding uses the boarding mod's own motion planner, so a unit climbs the same path, in the same
 * time, with the same clip as a player would. Its planner ({@code BoardingProfile}, {@code EntryPortal},
 * {@code MountMotion}) takes no Player and is package private, so it is reached by reflection, resolved
 * once. Any mismatch turns animated boarding off and units mount plainly.
 *
 * <p>Superb Warfare: Boarding is by kltyton, LGPL-3.0-or-later. Nothing of it is copied here except the
 * standing point and facing rules, which are restated for a non-player entity.
 */
public final class BoardingMotion {

    public static final String MODID = "superbwarfare_boarding";
    public static final String SCENE_FILE = MODID + ":animations/boarding.animation.json";
    public static final String ROLE = "superbwarfare_boarding_rider";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String PKG = "com.kltyton.superbwarfareboarding.boarding.";
    /** How far a scene may start from its planned first contact. */
    public static final double START_REACH = 0.9;

    private static volatile Api api;
    /** Why the last {@link #plan} answered null. Server thread. */
    private static String refusal = "";
    private static volatile boolean resolved;

    /** One planned boarding, in the hull's frame. {@code motion} is the boarding mod's MountMotion. */
    public record Plan(Object motion, String clip, String profile, int ticks, Vec3 startLocal, Vec3 aimLocal,
                       float seatOrientation, @Nullable Vec3 approachLocal) {}

    private record Api(Method toLocal, Method toWorld, Method footprint, Method portalResolve, Method portalAim,
                       Method portalHint, Method portalStep, Method profileOf, Method profileTicks,
                       Method profileAnimation, Method doorFor, Method plan, Method sample,
                       Method slide, Method opposite) {}

    private BoardingMotion() {}

    public static boolean present() {
        return api() != null;
    }

    @Nullable
    private static Api api() {
        if (resolved) return api;
        synchronized (BoardingMotion.class) {
            if (resolved) return api;
            resolved = true;
            if (ModList.get() == null || !ModList.get().isLoaded(MODID)) return null;
            try {
                Class<?> path = Class.forName(PKG + "EntryPath");
                Class<?> portal = Class.forName(PKG + "EntryPortal");
                Class<?> profile = Class.forName(PKG + "BoardingProfile");
                Class<?> door = Class.forName(PKG + "CabDoor");
                Class<?> motion = Class.forName(PKG + "MountMotion");
                api = new Api(
                        open(path, "toLocal", VehicleEntity.class, Vec3.class),
                        open(path, "toWorld", VehicleEntity.class, Vec3.class),
                        open(path, "footprint", VehicleEntity.class),
                        open(portal, "resolve", VehicleEntity.class, int.class, Vec3.class, Vec3.class),
                        open(portal, "aim"),
                        open(portal, "approachHint"),
                        open(portal, "exteriorStep"),
                        open(profile, "of", VehicleEntity.class, int.class, double.class),
                        open(profile, "ticks"),
                        open(profile, "animation"),
                        open(door, "forSeat", VehicleEntity.class, int.class),
                        open(motion, "plan", VehicleEntity.class, profile, door, AABB.class, Vec3.class, Vec3.class, portal),
                        open(motion, "sample", double.class),
                        open(motion, "withInteriorSlide", Vec3.class),
                        open(portal, "oppositeSide", VehicleEntity.class));
                LOGGER.info("[sewv] superbwarfare_boarding planner found: crews board with its motion and clips");
            } catch (Throwable t) {
                api = null;
                LOGGER.warn("[sewv] superbwarfare_boarding present but its planner did not match, crews mount plainly", t);
            }
            return api;
        }
    }

    private static Method open(Class<?> owner, String name, Class<?>... args) throws NoSuchMethodException {
        Method m = owner.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return m;
    }

    /**
     * Plans {@code rider} onto the seat SBW will hand it next, searching as the boarding mod does for a
     * player: the seat's own way in, the same portal on the far side, then another seat's way in with a
     * slide inside to the target (a Bradley's driver gets in by the rear door). Its "exterior clear" test
     * needs a Player, so the first workable candidate is taken; among other seats, the nearest. Null when
     * nothing works, and then the plain mount runs.
     */
    @Nullable
    public static Plan plan(VehicleEntity hull, Entity rider) {
        Api a = api();
        if (a == null) return refuse("planner unavailable");
        try {
            int target = hull.getOrderedPassengers().indexOf(null);
            List<SeatInfo> seats = hull.computed().seats();
            if (target < 0 || target >= seats.size()) return refuse("no free seat");
            Vec3 start = (Vec3) a.toLocal.invoke(null, hull, rider.position());
            AABB footprint = (AABB) a.footprint.invoke(null, hull);

            Plan direct = via(a, hull, rider, seats, target, target, null, start, footprint);
            if (direct != null) return direct;
            String directWhy = refusal;
            Object portal = portalFor(a, hull, rider, seats, target, start);
            Object far = portal == null ? null : a.opposite.invoke(portal, hull);
            if (far != null) {
                Plan mirrored = via(a, hull, rider, seats, target, target, far, start, footprint);
                if (mirrored != null) return mirrored;
            }
            Plan best = null;
            double bestDist = Double.MAX_VALUE;
            for (int alt = 0; alt < seats.size(); alt++) {
                if (alt == target) continue;
                Object altPortal = portalFor(a, hull, rider, seats, alt, start);
                if (altPortal == null) continue;
                Object altFar = a.opposite.invoke(altPortal, hull);
                for (Object p : altFar == null ? List.of(altPortal) : List.of(altPortal, altFar)) {
                    Plan cand = via(a, hull, rider, seats, target, alt, p, start, footprint);
                    if (cand == null) continue;
                    Vec3 from = cand.approachLocal() != null ? cand.approachLocal() : cand.startLocal();
                    double d = from.distanceToSqr(start);
                    if (d < bestDist) {
                        bestDist = d;
                        best = cand;
                    }
                }
            }
            return best != null ? best : refuse(directWhy + ", and no other way in");
        } catch (Throwable t) {
            LOGGER.debug("[sewv] boarding plan failed for {}", rider, t);
            return refuse("planner error: " + t);
        }
    }

    @Nullable
    private static Object portalFor(Api a, VehicleEntity hull, Entity rider, List<SeatInfo> seats, int seat, Vec3 start)
            throws ReflectiveOperationException {
        Vec3 local = (Vec3) a.toLocal.invoke(null, hull, seatPosition(hull, seat, rider));
        return a.portalResolve.invoke(null, hull, seat, local, start);
    }

    /** One candidate: enter by {@code entry}'s way in (or {@code forced}), end in {@code target}. */
    @Nullable
    private static Plan via(Api a, VehicleEntity hull, Entity rider, List<SeatInfo> seats, int target, int entry,
                            @Nullable Object forced, Vec3 start, AABB footprint) throws ReflectiveOperationException {
        if (a.doorFor.invoke(null, hull, entry) != null) return refuse("cab door seat " + entry);
        Vec3 entryWorld = seatPosition(hull, entry, rider);
        Object profile = a.profileOf.invoke(null, hull, entry, entryWorld.y - rider.getY());
        Vec3 end = (Vec3) a.toLocal.invoke(null, hull, standingPoint(rider, entryWorld, rider.getY()));
        Object portal = forced != null ? forced : a.portalResolve.invoke(null, hull, entry, end, start);
        Object motion = a.plan.invoke(null, hull, profile, null, footprint, start, end, portal);
        if (motion == null) {
            return refuse("no " + ((Enum<?>) profile).name() + " motion for seat " + entry
                    + (portal == null ? ", no portal" : ""));
        }
        if (entry != target) {
            Vec3 targetWorld = seatPosition(hull, target, rider);
            Vec3 targetEnd = (Vec3) a.toLocal.invoke(null, hull, standingPoint(rider, targetWorld, rider.getY()));
            motion = a.slide.invoke(motion, targetEnd);
        }
        Vec3 aim = portal != null ? (Vec3) a.portalAim.invoke(portal) : end;
        Vec3 approach = approach(a, portal, start, aim);
        return new Plan(motion, (String) a.profileAnimation.invoke(profile), ((Enum<?>) profile).name(),
                (int) a.profileTicks.invoke(profile), start, aim, seatYaw(hull, target), approach);
    }

    public static String lastRefusal() {
        return refusal;
    }

    @Nullable
    private static Plan refuse(String why) {
        refusal = why;
        return null;
    }

    /** Where the unit should stand before the scene starts, so the scene's first leg is short. */
    @Nullable
    private static Vec3 approach(Api a, @Nullable Object portal, Vec3 start, Vec3 aim) throws ReflectiveOperationException {
        if (portal == null) return null;
        Vec3 hint = (Vec3) a.portalHint.invoke(portal);
        if (hint != null) return new Vec3(hint.x, start.y, hint.z);
        Vec3 step = (Vec3) a.portalStep.invoke(portal);
        if (step == null) return null;
        double side = Math.signum(start.x - aim.x);
        if (side == 0.0) side = Math.signum(step.x);
        return new Vec3(side * (Math.abs(step.x) + 0.9), start.y, step.z);
    }

    /** World position on the planned path at {@code time} (0 to 1). */
    public static Vec3 sample(VehicleEntity hull, Plan plan, double time) {
        Api a = api();
        try {
            Vec3 local = (Vec3) a.sample.invoke(plan.motion(), Mth.clamp(time, 0.0, 1.0));
            return toWorld(hull, local);
        } catch (Throwable t) {
            return toWorld(hull, plan.startLocal());
        }
    }

    public static Vec3 toWorld(VehicleEntity hull, Vec3 local) {
        try {
            return (Vec3) api().toWorld.invoke(null, hull, local);
        } catch (Throwable t) {
            return hull.position();
        }
    }

    /** World point the unit walks to before the scene; the planned start when the portal names none. */
    public static Vec3 approachWorld(VehicleEntity hull, Plan plan) {
        return toWorld(hull, plan.approachLocal() != null ? plan.approachLocal() : plan.startLocal());
    }

    /**
     * Facing at {@code time}, restated from the boarding mod's rules for a rider that walked up on its own:
     * turn from the entrance toward the portal, then into the seat.
     */
    public static float yaw(VehicleEntity hull, Plan plan, double time) {
        Vec3 start = toWorld(hull, plan.startLocal());
        Vec3 aim = toWorld(hull, plan.aimLocal());
        float seatYaw = hull.getYRot() + plan.seatOrientation();
        float entry = heading(start, aim, seatYaw);
        Vec3 pos = sample(hull, plan, time);
        switch (plan.profile()) {
            case "T90_HATCH", "HATCH", "COCKPIT" -> {
                float tangent = travelYaw(hull, plan, time, entry);
                float towardPortal = heading(pos, aim, entry);
                float walk = Mth.rotLerp((float) smooth((time - 0.24) / 0.1), entry, tangent);
                float open = Mth.rotLerp((float) smooth((time - 0.48) / 0.12), walk, towardPortal);
                return Mth.rotLerp((float) smooth((time - 0.72) / 0.16), open, seatYaw);
            }
            case "BRADLEY_DOOR", "RAMP" -> {
                return Mth.rotLerp((float) smooth((time - 0.12) / 0.16), entry, hull.getYRot());
            }
            case "JU87_COCKPIT" -> {
                float tangent = travelYaw(hull, plan, time, entry);
                float towardPortal = heading(pos, aim, entry);
                float walk = Mth.rotLerp((float) smooth((time - 0.25) / 0.08), entry, tangent);
                float open = Mth.rotLerp((float) smooth((time - 0.46) / 0.1), walk, towardPortal);
                return Mth.rotLerp((float) smooth((time - 0.74) / 0.16), open, seatYaw);
            }
            case "MI28_DOOR" -> {
                float door = Mth.rotLerp((float) smooth(time / 0.18), entry, heading(pos, aim, entry));
                return Mth.rotLerp((float) smooth((time - 0.6) / 0.24), door, seatYaw);
            }
            case "GHAST_CLIMB" -> {
                return Mth.rotLerp((float) smooth((time - 0.74) / 0.18), entry, seatYaw);
            }
            case "LADDER" -> {
                return Mth.rotLerp((float) smooth((time - 0.66) / 0.22), entry, seatYaw);
            }
            default -> {
                return Mth.rotLerp((float) smooth((time - 0.44) / 0.36), entry, seatYaw);
            }
        }
    }

    private static float travelYaw(VehicleEntity hull, Plan plan, double time, float fallback) {
        Vec3 a = sample(hull, plan, Math.max(0.0, time - 0.05));
        Vec3 b = sample(hull, plan, Math.min(1.0, time + 0.05));
        return a.subtract(b).horizontalDistanceSqr() > 0.002 ? heading(a, b, fallback) : fallback;
    }

    private static Vec3 seatPosition(VehicleEntity hull, int seat, Entity rider) {
        Vector3d w = hull.getSeatTransform(seat, 1.0F).getTranslation(new Vector3d());
        return new Vec3(w.x, w.y, w.z).add(0.0, VehicleConfig.getPassengerYOffset(rider.getType()), 0.0);
    }

    /** Which way the seat faces, relative to the hull. */
    private static float seatYaw(VehicleEntity hull, int seat) {
        Vector3d d = hull.getSeatTransform(seat, 1.0F).transformDirection(new Vector3d(0.0, 0.0, 1.0));
        if (!d.isFinite() || d.x * d.x + d.z * d.z < 1.0E-6) return 0.0F;
        return Mth.wrapDegrees((float) Math.toDegrees(Mth.atan2(-d.x, d.z)) - hull.getYRot());
    }

    /** The highest clear spot over the seat at or below {@code probeHeight}, for this rider's box. */
    private static Vec3 standingPoint(Entity rider, Vec3 seat, double probeHeight) {
        if (seat.y >= probeHeight) return seat;
        Vec3 above = new Vec3(seat.x, probeHeight, seat.z);
        AABB box = rider.getBoundingBox().move(above.subtract(rider.position()));
        if (rider.level().getBlockCollisions(rider, box).iterator().hasNext()) return seat;
        Vec3 drop = Entity.collideBoundingBox(rider, seat.subtract(above), box, rider.level(), List.of());
        return above.add(drop);
    }

    private static float heading(Vec3 from, Vec3 to, float fallback) {
        Vec3 d = to.subtract(from);
        return d.horizontalDistanceSqr() < 1.0E-6 ? fallback : (float) Math.toDegrees(Mth.atan2(-d.x, d.z));
    }

    private static double smooth(double v) {
        double t = Mth.clamp(v, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
