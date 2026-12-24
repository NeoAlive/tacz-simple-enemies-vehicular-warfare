package com.neoalive.tacz_sewv.client;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachKick;
import com.neoalive.tacz_sewv.entity.ai.support.DroneControl;
import com.neoalive.tacz_sewv.entity.ai.support.DronePoseData;
import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.ai.support.IdleClips;
import com.neoalive.tacz_sewv.entity.ai.support.MedicControl;
import com.neoalive.tacz_sewv.entity.ai.support.PushSupport;
import com.neoalive.tacz_sewv.entity.ai.support.RoleKit;
import com.neoalive.tacz_sewv.entity.ai.support.TacticalRun;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;
import com.neoalive.tacz_sewv.init.ModSounds;

@Mod.EventBusSubscriber(modid = TaczSewv.MODID, value = Dist.CLIENT)
public final class AnimationFoley {
    private static final Map<AbstractUnit, Playback> PLAYING = new WeakHashMap<>();
    // Entity data can arrive a tick later than the client clock.
    private static final float START_WINDOW = 2.001F;

    private record Phase(String name, long start, float length, float elapsed, float rate, float window) {}
    private record Playback(Phase phase, @Nullable Voice voice) {}

    private AnimationFoley() {}

    @SubscribeEvent
    public static void onLivingTick(LivingEvent.LivingTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (!(event.getEntity() instanceof AbstractUnit unit) || unit.level() != mc.level) return;

        Playback previous = PLAYING.get(unit);
        if ((previous == null || previous.voice() == null) && (mc.getCameraEntity() == null
                || unit.distanceToSqr(mc.getCameraEntity()) >= ModSounds.COMBAT_FOLEY_RANGE * ModSounds.COMBAT_FOLEY_RANGE)) {
            if (previous != null) PLAYING.remove(unit);
            return;
        }
        Phase phase = phase(unit);
        if (previous != null) {
            Phase old = previous.phase();
            if (phase != null && old.name().equals(phase.name()) && old.start() == phase.start()) return;
            Voice voice = previous.voice();
            if (voice != null && (voice.age + 1 < old.length() / old.rate()
                    || (phase != null && phase.name().equals(old.name()) && old.name().startsWith("run_")))) {
                voice.fading = true;
            }
        }
        if (phase == null) {
            PLAYING.remove(unit);
            return;
        }

        Voice voice = null;
        int range = phase.name().startsWith("idle_") ? 18
                : phase.name().startsWith("run_") ? 22 : ModSounds.COMBAT_FOLEY_RANGE;
        if (phase.elapsed() < phase.window() && mc.getCameraEntity() != null
                && unit.distanceToSqr(mc.getCameraEntity()) < range * range) {
            voice = new Voice(unit, phase);
            mc.getSoundManager().play(voice);
        }
        PLAYING.put(unit, new Playback(phase, voice));
    }

    @Nullable
    private static Phase phase(AbstractUnit unit) {
        if (!unit.isAlive() || unit.isPassenger()
                || unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced()
                || unit.getEntityData().get(PushSupport.CLIP) != PushSupport.NONE) return null;
        var data = unit.getEntityData();
        long now = unit.level().getGameTime();
        float toss = GrenadeTossPose.seconds(unit, 0) * 20;
        if (toss >= 0) return shot("grenade_toss", now - Math.round(toss), now, 30, 1);
        if (BreachKick.active(unit)) return shot("breach_kick", data.get(BreachKick.STARTED), now, BreachKick.TICKS, 1);
        if (WallCover.active(unit)) {
            long start = data.get(WallCover.START);
            long stop = data.get(WallCover.STOP);
            String prefix = RoleKit.isPistol(unit.getMainHandItem()) ? "wall_cover_pistol_" : "wall_cover_rifle_";
            if (stop >= 0) return stop - start < WallCover.IN ? null : shot(prefix + "out", stop, now, WallCover.OUT, 1);
            return shot(prefix + "in", start, now, WallCover.IN, 1);
        }
        if (IdlePose.active(unit)) return idle(unit, now);
        if (TrenchAnim.climbing(unit)) {
            return shot("trench_climb", data.get(TrenchAnim.CLIMB_STARTED), now, TrenchAnim.CLIMB_TICKS, 1);
        }
        if (TrenchAnim.digging(unit)) {
            return sequence("digging", now, data.get(TrenchAnim.DIG_STARTED), data.get(TrenchAnim.DIG_STOPPED),
                    TrenchAnim.DIG_IN_TICKS, 32, TrenchAnim.DIG_OUT_TICKS);
        }
        if (MedicControl.playingHeal(unit)) {
            long start = data.get(MedicControl.HEAL_STARTED);
            long stop = data.get(MedicControl.HEAL_STOPPED);
            if (stop >= 0 && stop - start < MedicControl.IN_TICKS) {
                return shot("healing_in", start, now, MedicControl.IN_TICKS, 1);
            }
            return sequence("healing", now, start, stop, MedicControl.IN_TICKS, 24, MedicControl.OUT_TICKS);
        }
        if (DronePose.active(unit)) {
            boolean entering = DroneControl.isLocked(unit);
            return shot(entering ? "drone_in" : "drone_out", data.get(DronePoseData.of(unit).started()), now,
                    entering ? DronePoseData.IN_TICKS : DronePoseData.OUT_TICKS, 1);
        }
        byte stance = UnitStance.state(unit);
        String clip = UnitStance.clip(stance);
        if (clip != null && UnitStance.footed(unit)) {
            if (stance == UnitStance.KNEEL || stance == UnitStance.PRONE) return null;
            var animation = UnitStancePose.clip(clip);
            if (animation == null) return null;
            long start = UnitStance.started(unit);
            float length = animation.length() * 20;
            // A drop from the knee joins the clip late, so it has its own shorter sound.
            if (stance == UnitStance.PRONE_IN && now - start >= UnitStance.KNEEL_TO_PRONE_SKIP) {
                Playback playing = PLAYING.get(unit);
                if (playing == null || !playing.phase().name().equals(clip) || playing.phase().start() != start) {
                    return shot("kneel_to_prone", start + UnitStance.KNEEL_TO_PRONE_SKIP, now,
                            length - UnitStance.KNEEL_TO_PRONE_SKIP, 1);
                }
            }
            return shot(clip, start, now, length, 1);
        }
        if (!TacticalRun.allowed(unit) || TacticalRun.of(unit).weight(1) <= 0 || unit.walkAnimation.speed() <= .05F) {
            return null;
        }
        String run = RoleKit.isPistol(unit.getMainHandItem()) ? "run_pistol" : "run_rifle";
        var animation = UnitStancePose.clip(run);
        if (animation == null) return null;
        float length = animation.length() * 20;
        if (length <= 0) return null;
        float position = unit.walkAnimation.position();
        int cycle = Mth.floor(position / length);
        float speed = unit.walkAnimation.speed();
        return new Phase(run, cycle, length, position - cycle * length, Mth.clamp(speed, .5F, 2), speed + .001F);
    }

    @Nullable
    private static Phase idle(AbstractUnit unit, long now) {
        var data = unit.getEntityData();
        byte clip = IdleAnim.clip(unit);
        // The commander's draw and holster share the plain idle sounds.
        String prefix = switch (clip) {
            case IdleAnim.COMMANDER_PISTOL -> "idle_pistol";
            case IdleAnim.COMMANDER_RIFLE -> "idle_rifle_1";
            case IdleClips.DRINK, IdleClips.STRETCH -> IdleAnim.prefix(clip)
                    + (IdleAnim.pistol(unit.getMainHandItem()) ? "_pistol" : "_rifle");
            default -> IdleAnim.prefix(clip);
        };
        long start = data.get(IdleAnim.STARTED);
        long stop = data.get(IdleAnim.STOPPED);
        if (IdleAnim.camp(clip)) {
            if (stop >= 0) return null;
            // The campfire smoke keeps the beat of the standing one. The sitting loops are silent.
            return switch (clip) {
                case IdleAnim.CAMP_SMOKE -> cycle("idle_rifle_2_mid", start, now, IdleAnim.MID_TICKS);
                case IdleAnim.CAMP_SLEEP, IdleAnim.SLAB_SLEEP -> cycle("idle_sleep_mid", start, now, 100);
                default -> null;
            };
        }
        if (stop >= 0) {
            byte exit = data.get(IdleAnim.EXIT);
            if (exit == IdleAnim.EXIT_REVERSE) return null;
            return shot(prefix + "_out", stop, now, IdleAnim.outTicks(clip), exit == IdleAnim.EXIT_FAST ? 2 : 1);
        }
        int in = IdleAnim.inTicks(clip);
        if (now - start < in) return shot(prefix + "_in", start, now, in, 1);
        if (clip == IdleClips.RIFLE_CHECK) return cycle(prefix + "_mid", start + in, now, IdleClips.CHECK_LOOP);
        if (IdleClips.anyGun(clip)) return cycle(IdleAnim.prefix(clip) + "_mid", start + in, now, IdleClips.LONG_LOOP);
        if (clip != IdleAnim.RIFLE_SMOKE) return null;
        return cycle(prefix + "_mid", start + in, now, IdleAnim.MID_TICKS);
    }

    @Nullable
    private static Phase sequence(String prefix, long now, long start, long stop, int in, int mid, int out) {
        if (stop >= 0) return shot(prefix + "_out", stop, now, out, 1);
        if (now - start < in) return shot(prefix + "_in", start, now, in, 1);
        return cycle(prefix + "_mid", start + in, now, mid);
    }

    @Nullable
    private static Phase shot(String clip, long start, long now, float length, float rate) {
        if (start < 0 || now < start || now - start > length / rate) return null;
        return new Phase(clip, start, length, now - start, rate, START_WINDOW);
    }

    @Nullable
    private static Phase cycle(String clip, long start, long now, int length) {
        return shot(clip, now - Math.floorMod(now - start, length), now, length, 1);
    }

    private static final class Voice extends AbstractTickableSoundInstance {
        private final WeakReference<AbstractUnit> unit;
        private int age;
        private boolean fading;

        Voice(AbstractUnit unit, Phase phase) {
            super(ModSounds.animation(phase.name()), SoundSource.NEUTRAL, SoundInstance.createUnseededRandom());
            this.unit = new WeakReference<>(unit);
            this.pitch = phase.rate();
            this.volume = phase.name().startsWith("run_") ? .9F : 1;
            locate(unit);
        }

        @Override
        public void tick() {
            AbstractUnit owner = this.unit.get();
            if (owner == null || owner.isRemoved() || owner.level() != Minecraft.getInstance().level) {
                stop();
                return;
            }
            this.age++;
            locate(owner);
            if (this.fading) {
                this.volume *= .35F;
                if (this.volume < .035F) stop();
            }
        }

        private void locate(AbstractUnit owner) {
            this.x = owner.getX();
            this.y = owner.getY() + .5;
            this.z = owner.getZ();
        }
    }
}
