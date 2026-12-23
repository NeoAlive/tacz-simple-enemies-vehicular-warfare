package com.neoalive.tacz_sewv.client;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;

/**
 * Replays the server's idle timeline. Every in clip starts on SEM's calm low stance, so it fades in
 * over a few ticks without a jump; an interrupted idle either rewinds its in clip or freezes where it
 * was and blends into the out clip, then fades back to SEM's own pose.
 */
public final class IdlePose {
    private static final float BLEND_TICKS = 3.0F;

    record Layer(BedrockClip clip, float seconds, float weight) {}

    record Clips(BedrockClip in, BedrockClip mid, BedrockClip out) {}

    private IdlePose() {}

    @Nullable
    static Clips clips(byte clip) {
        String prefix = IdleAnim.prefix(clip);
        if (prefix == null) return null;
        if (IdleAnim.camp(clip)) {
            BedrockClip loop = UnitStancePose.clip(prefix);
            return loop == null || loop.length() <= 0.0F ? null : new Clips(loop, loop, loop);
        }
        BedrockClip in = UnitStancePose.clip(prefix + "_in");
        BedrockClip mid = UnitStancePose.clip(prefix + "_mid");
        BedrockClip out = UnitStancePose.clip(prefix + "_out");
        if (in == null || mid == null || out == null || mid.length() <= 0.0F) return null;
        return new Clips(in, mid, out);
    }

    public static boolean active(Entity entity) {
        return entity instanceof AbstractUnit unit && !unit.isPassenger() && !unit.isDeadOrDying()
                && IdleAnim.playing(unit)
                && IdleAnim.grounded(unit)
                && clips(IdleAnim.clip(unit)) != null
                && !com.neoalive.tacz_sewv.compat.ia.IaClientCompat.drawingActor(unit);
    }

    public static void apply(ModelPart root, AbstractUnit unit, float ageInTicks) {
        if (!active(unit)) return;
        float partial = ageInTicks - (float) Math.floor(ageInTicks);
        if (IdleAnim.commander(IdleAnim.clip(unit))) {
            commander(root, unit, partial);
            return;
        }
        for (Layer l : layers(unit, partial)) {
            if (l.weight() > 0.0F) UnitStancePose.blend(root, l.clip(), l.seconds(), l.weight());
        }
    }

    /** SEM keeps the walk cycle and the look, the clip owns the rest. */
    private static void commander(ModelPart root, AbstractUnit unit, float partial) {
        float legs = 1.0F - Mth.clamp((unit.walkAnimation.speed(partial) - 0.05F) * 4.0F, 0.0F, 1.0F);
        Layer order = dispatch(unit, partial);
        float rest = order == null ? 1.0F : 1.0F - order.weight();
        for (Layer l : layers(unit, partial)) {
            UnitStancePose.overlay(root, l.clip(), l.seconds(), l.weight(), l.weight() * legs, l.weight() * rest);
        }
        if (order != null) {
            UnitStancePose.overlay(root, order.clip(), order.seconds(), order.weight(), 0.0F, order.weight());
        }
    }

    /** The order gesture running over the commander's idle. An exit cuts it short. */
    @Nullable
    static Layer dispatch(AbstractUnit unit, float partial) {
        if (!(unit instanceof PmcCommanderEntity commander)) return null;
        BedrockClip clip = UnitStancePose.clip("commander_dispatch_" + commander.dispatchClip());
        if (clip == null) return null;
        long now = unit.level().getGameTime();
        float t = now - commander.dispatchStarted() + partial;
        float left = clip.length() * 20.0F - t;
        if (t < 0.0F || left <= 0.0F) return null;
        long stopped = unit.getEntityData().get(IdleAnim.STOPPED);
        float cut = stopped < 0 ? 0.0F : smooth((now - stopped + partial) / BLEND_TICKS);
        return new Layer(clip, t / 20.0F, smooth(t / BLEND_TICKS) * smooth(left / BLEND_TICKS) * (1.0F - cut));
    }

    /** Pose layers in apply order. */
    static List<Layer> layers(AbstractUnit unit, float partial) {
        List<Layer> out = new ArrayList<>(2);
        SynchedEntityData d = unit.getEntityData();
        Clips c = clips(d.get(IdleAnim.CLIP));
        if (c == null) return out;
        long now = unit.level().getGameTime();
        long started = d.get(IdleAnim.STARTED);
        long stopped = d.get(IdleAnim.STOPPED);
        float elapsed = Math.max(0.0F, now - started + partial);
        if (IdleAnim.camp(d.get(IdleAnim.CLIP))) {
            float gone = stopped < 0 ? 0.0F : smooth((now - stopped + partial) / IdleAnim.exitTicks(unit));
            out.add(new Layer(c.mid(), elapsed / 20.0F % c.mid().length(),
                    smooth(elapsed / IdleAnim.CAMP_FADE) * (1.0F - gone)));
            return out;
        }
        float fadeIn = smooth(elapsed / BLEND_TICKS);
        if (stopped < 0) {
            out.add(phase(c, elapsed, fadeIn));
            return out;
        }
        float release = stopped - started;
        float exitT = Math.max(0.0F, now - stopped + partial);
        byte exit = d.get(IdleAnim.EXIT);
        if (exit == IdleAnim.EXIT_REVERSE) {
            float t = release - exitT * 2.0F;
            float tail = t < 0 ? -t / 2.0F : 0.0F;
            out.add(new Layer(c.in(), Math.max(0.0F, t) / 20.0F, fadeIn * (1.0F - smooth(tail / IdleAnim.TAIL_TICKS))));
            return out;
        }
        float speed = exit == IdleAnim.EXIT_FAST ? 2.0F : 1.0F;
        float outTicks = c.out().length() * 20.0F;
        float o = exitT * speed;
        float tail = Math.max(0.0F, exitT - outTicks / speed);
        float fadeOut = 1.0F - smooth(tail / IdleAnim.TAIL_TICKS);
        if (exitT < BLEND_TICKS) out.add(phase(c, release, fadeIn));
        out.add(new Layer(c.out(), Math.min(o, outTicks) / 20.0F, smooth(exitT / BLEND_TICKS) * fadeOut));
        return out;
    }

    /** The layer props follow: the newest one that already dominates the pose. */
    @Nullable
    static Layer dominant(List<Layer> layers) {
        Layer pick = null;
        for (Layer l : layers) if (pick == null || l.weight() >= 0.5F) pick = l;
        return pick;
    }

    private static Layer phase(Clips c, float ticks, float weight) {
        float inTicks = c.in().length() * 20.0F;
        if (ticks < inTicks) return new Layer(c.in(), ticks / 20.0F, weight);
        float mid = (ticks - inTicks) / 20.0F;
        return new Layer(c.mid(), mid % c.mid().length(), weight);
    }

    static float smooth(float t) {
        t = Mth.clamp(t, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }
}
