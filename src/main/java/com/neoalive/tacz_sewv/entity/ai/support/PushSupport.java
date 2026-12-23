package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.network.message.receive.ShakeClientMessage;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.index.CommonGunIndex;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.init.ModSounds;

/**
 * On-foot shove. A hostile within 2 blocks starts the clip that matches the gun in the unit's
 * hand; whoever is still in reach on the strike frame takes 3 hearts and a knockback. One shove,
 * then nothing until that clip ends. A {@link VehicleEntity} is never a target.
 */
public final class PushSupport {

    public static final byte NONE = 0;
    public static final byte RIFLE = 1;
    public static final byte PISTOL = 2;
    public static final byte IDLE = 3;
    public static final byte MINIGUN = 4;

    /** Synched from {@code MixinAbstractUnit}. 0 when the unit is not shoving. */
    public static final EntityDataAccessor<Byte> CLIP =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.BYTE);

    /**
     * Game time the current shove started. {@code tickCount} is not synced, so the client clock
     * is the level's game time.
     */
    public static final EntityDataAccessor<Integer> STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.INT);

    private static final int RIFLE_TICKS = 25;
    private static final int PISTOL_TICKS = 21;
    private static final int IDLE_TICKS = 16;
    private static final int MINIGUN_TICKS = 23;

    /** Impact ticks match the sound clips. */
    private static final int RIFLE_IMPACT = 8;
    private static final int PISTOL_IMPACT = 9;
    private static final int IDLE_IMPACT = 7;
    private static final int MINIGUN_IMPACT = 10;

    /** Idle units look for someone to shove this often, spread by id. */
    private static final int SCAN_TICKS = 4;
    private static final double REACH_SQR = 4.0;
    private static final float DAMAGE = 6.0F;
    private static final double KNOCKBACK = 0.8;

    /** Keep facing the nearest hostile from the start of the shove. */
    private static final Map<Integer, Integer> FACING = new HashMap<>();

    private PushSupport() {}

    public static void tryPush(AbstractUnit unit) {
        if (unit.level().isClientSide()) return;
        byte clip = unit.getEntityData().get(CLIP);
        if (!unit.isAlive() || unit.getVehicle() != null
                || (unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced())) {
            if (clip != NONE) clear(unit);
            return;
        }
        long now = unit.level().getGameTime();
        if (clip != NONE) {
            long elapsed = now - (unit.getEntityData().get(STARTED) & 0xFFFFFFFFL);
            if (elapsed < ticks(clip)) {
                face(unit);
                if (elapsed == impact(clip)) strike(unit);
                return;
            }
            clear(unit);
        }
        if ((now + unit.getId()) % SCAN_TICKS != 0 || UnitHolster.isThrowingGrenade(unit)) return;

        List<LivingEntity> near = targets(unit);
        if (near.isEmpty()) return;

        LivingEntity nearest = near.get(0);
        double best = unit.distanceToSqr(nearest);
        for (int i = 1; i < near.size(); i++) {
            double d = unit.distanceToSqr(near.get(i));
            if (d < best) {
                best = d;
                nearest = near.get(i);
            }
        }

        byte next = clipFor(unit.getMainHandItem());
        unit.getEntityData().set(CLIP, next);
        unit.getEntityData().set(STARTED, (int) now);
        FACING.put(unit.getId(), nearest.getId());
        face(unit);
        // The clip's audio carries its own windup, so it starts with the clip.
        unit.level().playSound(null, unit, sound(next), SoundSource.HOSTILE, 1.0F, 1.0F);
    }

    private static void strike(AbstractUnit unit) {
        List<LivingEntity> hits = targets(unit);
        float damage = unit instanceof PmcCommanderEntity
                ? DAMAGE * SewvConfig.COMMANDER_MELEE_MULTIPLIER.get().floatValue() : DAMAGE;
        for (LivingEntity target : hits) {
            target.hurt(unit.damageSources().mobAttack(unit), damage);
            target.knockback(KNOCKBACK, unit.getX() - target.getX(), unit.getZ() - target.getZ());
        }
        if (!hits.isEmpty()) ShakeClientMessage.Companion.sendToNearbyPlayers(unit, 8.0, 5.8, 2.08);
    }

    private static List<LivingEntity> targets(AbstractUnit unit) {
        AABB box = unit.getBoundingBox().inflate(Math.sqrt(REACH_SQR));
        return unit.level().getEntitiesOfClass(LivingEntity.class, box, living ->
                !isHull(living) && unit.distanceToSqr(living) < REACH_SQR && canPush(unit, living));
    }

    private static boolean isHull(Entity entity) {
        return entity instanceof VehicleEntity;
    }

    private static boolean canPush(AbstractUnit unit, LivingEntity target) {
        if (VehicleTargeting.isMedic(target)) return false;
        if (target instanceof AbstractUnit other && VehicleTargeting.isSameFaction(unit, other)) return false;
        if (unit.isAlliedTo(target) || !VehicleTargeting.isValidHostileTarget(unit, target)) {
            return false;
        }
        // PMC only engages players marked as enemies by diplomacy or invasion.
        if (!(target instanceof Player player)) return true;
        return !(unit instanceof PmcUnitEntity pmc)
                || (!player.getUUID().equals(pmc.getOwnerUUID()) && VehicleTargeting.isDiplomacyEnemy(unit, player));
    }

    private static int impact(byte clip) {
        return switch (clip) {
            case RIFLE -> RIFLE_IMPACT;
            case PISTOL -> PISTOL_IMPACT;
            case IDLE -> IDLE_IMPACT;
            case MINIGUN -> MINIGUN_IMPACT;
            default -> -1;
        };
    }

    /** Clip length in ticks, or 0 when {@code clip} is not a shove. */
    public static int ticks(byte clip) {
        return switch (clip) {
            case RIFLE -> RIFLE_TICKS;
            case PISTOL -> PISTOL_TICKS;
            case IDLE -> IDLE_TICKS;
            case MINIGUN -> MINIGUN_TICKS;
            default -> 0;
        };
    }

    private static SoundEvent sound(byte clip) {
        return switch (clip) {
            case RIFLE -> ModSounds.PUSH_RIFLE.get();
            case IDLE -> ModSounds.PUSH_IDLE.get();
            case MINIGUN -> ModSounds.PUSH_MINIGUN.get();
            default -> ModSounds.PUSH.get();
        };
    }

    private static void face(AbstractUnit unit) {
        Integer id = FACING.get(unit.getId());
        if (id == null) return;
        if (!(unit.level().getEntity(id) instanceof LivingEntity target) || !target.isAlive()) return;
        double dx = target.getX() - unit.getX();
        double dz = target.getZ() - unit.getZ();
        float yaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90.0F;
        unit.setYRot(yaw);
        unit.setYBodyRot(yaw);
        unit.setYHeadRot(yaw);
    }

    private static void clear(AbstractUnit unit) {
        unit.getEntityData().set(CLIP, NONE);
        FACING.remove(unit.getId());
    }

    @Nullable
    public static String name(byte clip) {
        return switch (clip) {
            case RIFLE -> "push_rifle";
            case PISTOL -> "push_pistol";
            case IDLE -> "push_idle";
            case MINIGUN -> "push_minigun";
            default -> null;
        };
    }

    /** Same split as SEM's {@code AdvancedWeaponPoseLayer.determinePose}. */
    private static byte clipFor(ItemStack stack) {
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return IDLE;
        ResourceLocation id;
        try {
            id = gun.getGunId(stack);
        } catch (Throwable t) {
            return RIFLE;
        }
        if (id != null && id.getPath().contains("minigun")) return MINIGUN;
        try {
            if (TimelessAPI.getCommonGunIndex(id).map(CommonGunIndex::getType).map("pistol"::equals).orElse(false)) {
                return PISTOL;
            }
        } catch (Throwable t) {
            return RIFLE;
        }
        return RIFLE;
    }
}
