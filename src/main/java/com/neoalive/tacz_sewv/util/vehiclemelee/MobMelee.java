package com.neoalive.tacz_sewv.util.vehiclemelee;

import java.util.Map;
import java.util.WeakHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.OBB;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.init.ModGameRules;

/** Which hits on a hull count as mob melee, what they do, and the infected clawing at a hull they reached. */
public final class MobMelee {

    /** Vanilla mob attacks plus the melee types of mods that bring their own (Spore). */
    private static final TagKey<DamageType> TYPES = TagKey.create(Registries.DAMAGE_TYPE,
            new ResourceLocation(TaczSewv.MODID, "mob_melee"));

    private static final boolean INFECTED_LOADED = ModList.get().isLoaded("spore")
            || ModList.get().isLoaded("phayriosisreborn") || ModList.get().isLoaded("phayriosis");

    private static final int CLAW_INTERVAL_TICKS = 20;
    private static final double CLAW_REACH = 0.5;

    /** Game time of each mob's last hit on a hull, so a mob whose own attack lands is not given a second one. */
    private static final Map<Mob, Long> LAST_HIT = new WeakHashMap<>();

    private MobMelee() {}

    /** The damage a hit deals: {@code computed} unless it is mob melee this world lets through. */
    public static float damage(VehicleEntity hull, DamageSource source, float computed) {
        if (hull.level().isClientSide() || !source.is(TYPES)) return computed;
        if (!(source.getEntity() instanceof Mob mob) || !mob.isAlive() || source.getDirectEntity() != mob) {
            return computed;
        }
        if (!hull.level().getGameRules().getBoolean(ModGameRules.CAN_MOBS_DAMAGE_VEHICLES)) return computed;
        if (isInfected(mob)) {
            if (!SewvConfig.INFECTED_DAMAGE_VEHICLES.get()) return computed;
            LAST_HIT.put(mob, hull.level().getGameTime());
        }
        return DamageEvaluator.evaluate(AttackerFacts.of(mob), VehicleFacts.of(hull));
    }

    /**
     * Melee reach is measured to the crewman, who sits too deep in most hulls to be reached from
     * outside, so an infected that hunts the crew and touches the hull strikes the hull instead.
     */
    public static void tickHull(VehicleEntity hull) {
        if (!INFECTED_LOADED || hull.level().isClientSide() || !hull.isVehicle()) return;
        if ((hull.tickCount + hull.getId()) % CLAW_INTERVAL_TICKS != 0 || hull.isWreck()) return;
        if (!SewvConfig.INFECTED_DAMAGE_VEHICLES.get()
                || !hull.level().getGameRules().getBoolean(ModGameRules.CAN_MOBS_DAMAGE_VEHICLES)) {
            return;
        }
        long now = hull.level().getGameTime();
        // The entity box is narrower than the OBBs, hence the margin; touches() has the last word.
        AABB box = hull.getBoundingBox().inflate(hull.getBbWidth(), 1.0, hull.getBbWidth());
        for (Mob mob : hull.level().getEntitiesOfClass(Mob.class, box, m -> hunts(m, hull))) {
            if (now - LAST_HIT.getOrDefault(mob, now - CLAW_INTERVAL_TICKS) < CLAW_INTERVAL_TICKS) continue;
            if (!touches(hull, mob)) continue;
            mob.swing(InteractionHand.MAIN_HAND);
            hull.hurt(mob.damageSources().mobAttack(mob), (float) mob.getAttributeValue(Attributes.ATTACK_DAMAGE));
        }
    }

    private static boolean hunts(Mob mob, VehicleEntity hull) {
        if (!mob.isAlive() || mob.isNoAi() || mob.getAttribute(Attributes.ATTACK_DAMAGE) == null) return false;
        LivingEntity target = mob.getTarget();
        return target != null && target.getVehicle() == hull && isInfected(mob);
    }

    private static boolean touches(VehicleEntity hull, Mob mob) {
        AABB reach = mob.getBoundingBox().inflate(CLAW_REACH);
        for (OBB obb : hull.getOBBs()) {
            if (OBB.isColliding(obb, reach)) return true;
        }
        return false;
    }

    private static boolean isInfected(Mob mob) {
        ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(mob.getType());
        return id != null && (id.getNamespace().equals("spore") || id.getNamespace().startsWith("phayriosis"));
    }
}
