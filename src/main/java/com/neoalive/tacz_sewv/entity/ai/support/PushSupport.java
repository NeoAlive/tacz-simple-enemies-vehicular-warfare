package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.init.ModSounds;

/**
 * On-foot shove. A hostile player inside 2 blocks is knocked back for 3 hearts, and the unit
 * plays the clip that matches the gun in its hand. One shove, then nothing until that clip ends.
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

    private static final double REACH_SQR = 4.0;
    private static final float DAMAGE = 6.0F;
    private static final double KNOCKBACK = 0.8;

    /** Nearest player this shove hit, so the unit keeps facing them after they leave the ball. */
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
            if (now < (unit.getEntityData().get(STARTED) & 0xFFFFFFFFL) + ticks(clip)) {
                face(unit);
                return;
            }
            clear(unit);
        }
        if (UnitHolster.isThrowingGrenade(unit)) return;

        AABB box = unit.getBoundingBox().inflate(2.0);
        List<Player> hits = unit.level().getEntitiesOfClass(Player.class, box, player ->
                player.isAlive() && !VehicleTargeting.isNonHostile(unit, player)
                        && unit.distanceToSqr(player) < REACH_SQR);
        if (hits.isEmpty()) return;

        Player nearest = hits.get(0);
        double best = unit.distanceToSqr(nearest);
        for (int i = 1; i < hits.size(); i++) {
            double d = unit.distanceToSqr(hits.get(i));
            if (d < best) {
                best = d;
                nearest = hits.get(i);
            }
        }

        byte next = clipFor(unit.getMainHandItem());
        unit.getEntityData().set(CLIP, next);
        unit.getEntityData().set(STARTED, (int) now);
        FACING.put(unit.getId(), nearest.getId());

        for (Player player : hits) {
            player.hurt(unit.damageSources().mobAttack(unit), DAMAGE);
            player.knockback(KNOCKBACK, unit.getX() - player.getX(), unit.getZ() - player.getZ());
        }
        face(unit);
        unit.level().playSound(null, unit, sound(next), SoundSource.HOSTILE, 1.0F, 1.0F);
        ShakeClientMessage.Companion.sendToNearbyPlayers(unit, 8.0, 5.8, 2.08);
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
        if (!(unit.level().getEntity(id) instanceof Player player) || !player.isAlive()) return;
        double dx = player.getX() - unit.getX();
        double dz = player.getZ() - unit.getZ();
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
