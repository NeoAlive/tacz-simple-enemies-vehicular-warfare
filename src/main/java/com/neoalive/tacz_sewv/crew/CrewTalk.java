package com.neoalive.tacz_sewv.crew;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.sounds.SoundSource;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.bridge.IHullRadio;
import com.neoalive.tacz_sewv.debug.AudioSample;
import com.neoalive.tacz_sewv.init.ModSounds;
import com.neoalive.tacz_sewv.init.ModSounds.SoundPool;

/**
 * Authored multi-clip crew exchanges. A talk sits on the same trigger as its opening line and,
 * when it fires, replaces that single clip with one conversation from {@link CrewTalkBook}.
 * Cooldown is three times the trigger line, and never under 20 seconds.
 */
public final class CrewTalk {

    static final int FLOOR_TICKS = 400;
    static final int BEAT_GAP = 8;
    private static final String TALK_KEY = "tacz_sewv:talk_";

    private CrewTalk() {}

    public static int cooldownTicks(CrewRadio.Line trigger) {
        return Math.max(trigger.cooldown * 3, FLOOR_TICKS);
    }

    /**
     * Builds a playable session when the trigger has an authored exchange for this voice, the talk
     * cooldown is free, and every clip in that exchange is present. Null means play the single line.
     */
    static Session prepare(VehicleEntity hull, AbstractUnit speaker, CrewRadio.Line trigger, boolean panicked) {
        if (panicked) return null;
        CrewTalkBook.Exchange[] book = CrewTalkBook.of(CrewRadio.voiceOf(speaker), trigger);
        if (book.length == 0) return null;
        long now = hull.level().getGameTime();
        if (now < hull.getPersistentData().getLong(TALK_KEY + trigger.cooldownKey())) return null;
        CrewRadio.Domain domain = CrewRadio.domainOf(hull);
        if (domain == CrewRadio.Domain.AIR || domain == CrewRadio.Domain.FIXED) return null;
        if (blockedExchange(trigger, domain)) return null;
        List<CrewTalkBook.Exchange> playable = new ArrayList<>();
        for (CrewTalkBook.Exchange exchange : book) {
            if (resolve(exchange) != null) playable.add(exchange);
        }
        if (playable.isEmpty()) return null;
        CrewTalkBook.Exchange chosen = playable.get(ThreadLocalRandom.current().nextInt(playable.size()));
        Resolved resolved = resolve(chosen);
        return new Session(trigger, resolved.pools, resolved.clips);
    }

    /** Plays the first beat, stores the rest on the hull, and returns the whole talk length. */
    static int begin(VehicleEntity hull, Session session) {
        long now = hull.level().getGameTime();
        hull.getPersistentData().putLong(TALK_KEY + session.trigger.cooldownKey(), now + cooldownTicks(session.trigger));
        hull.getPersistentData().putLong("tacz_sewv:radio_" + session.trigger.cooldownKey(),
                now + session.trigger.cooldown);
        int total = 0;
        for (int i = 0; i < session.pools.length; i++) {
            total += Math.max(1, session.pools[i].ticks(session.clips[i]));
            if (i + 1 < session.pools.length) total += BEAT_GAP;
        }
        session.totalTicks = total;
        playBeat(hull, session, 0, now);
        session.next = 1;
        session.nextAt = now + Math.max(1, session.pools[0].ticks(session.clips[0])) + BEAT_GAP;
        if (session.next >= session.pools.length) {
            ((IHullRadio) hull).sewv$talk(null);
        } else {
            ((IHullRadio) hull).sewv$talk(session);
        }
        return session.totalTicks;
    }

    /** Plays any beat whose gap has elapsed. Called from the hull tick. */
    public static void tick(VehicleEntity hull) {
        Session session = ((IHullRadio) hull).sewv$talk();
        if (session == null) return;
        if (hull.isWreck() || !CrewRadio.enabled()) {
            ((IHullRadio) hull).sewv$talk(null);
            return;
        }
        long now = hull.level().getGameTime();
        while (session.next < session.pools.length && now >= session.nextAt) {
            playBeat(hull, session, session.next, now);
            int idx = session.next;
            session.next++;
            if (session.next < session.pools.length) {
                session.nextAt = now + Math.max(1, session.pools[idx].ticks(session.clips[idx])) + BEAT_GAP;
            }
        }
        if (session.next >= session.pools.length) ((IHullRadio) hull).sewv$talk(null);
    }

    private static boolean blockedExchange(CrewRadio.Line trigger, CrewRadio.Domain domain) {
        return CrewRadio.blocked(trigger, domain);
    }

    private static Resolved resolve(CrewTalkBook.Exchange exchange) {
        CrewTalkBook.Beat[] beats = exchange.beats();
        SoundPool[] pools = new SoundPool[beats.length];
        int[] clips = new int[beats.length];
        for (int i = 0; i < beats.length; i++) {
            CrewTalkBook.Beat beat = beats[i];
            SoundPool pool = ModSounds.crew(beat.prefix());
            int index = beat.clip() - 1;
            if (pool == null || index < 0 || index >= pool.size()) return null;
            pools[i] = pool;
            clips[i] = index;
        }
        return new Resolved(pools, clips);
    }

    private static void playBeat(VehicleEntity hull, Session session, int i, long now) {
        SoundPool pool = session.pools[i];
        int clip = session.clips[i];
        if (AudioSample.on) {
            AudioSample.note(now, hull.getId(), session.trigger.name(), pool.prefix(), clip, pool.size());
        }
        hull.level().playSound(null, hull, pool.event(clip), SoundSource.VOICE, CrewRadio.volume(), 1.0f);
    }

    private record Resolved(SoundPool[] pools, int[] clips) {}

    /** In-flight talk on one hull. Transient, like the radio queue. */
    public static final class Session {
        final CrewRadio.Line trigger;
        final SoundPool[] pools;
        final int[] clips;
        int totalTicks;
        int next;
        long nextAt;

        Session(CrewRadio.Line trigger, SoundPool[] pools, int[] clips) {
            this.trigger = trigger;
            this.pools = pools;
            this.clips = clips;
        }
    }
}
