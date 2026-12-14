package com.neoalive.tacz_sewv.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;

/**
 * Smoking idle particles. A cigarette wisp is a thin cool-grey thread that curls and widens as it
 * climbs; an exhale is a soft white puff pushed out of the mouth that slows, lifts and spreads; a
 * spark is a fullbright fleck that cools from yellow to red.
 */
public class IdleSmokeParticle extends TextureSheetParticle {
    public enum Kind { WISP, EXHALE, SPARK }

    private final Kind kind;
    private final SpriteSet sprites;
    private final float startSize;
    private final float endSize;
    private final float startAlpha;
    private final float phase;

    protected IdleSmokeParticle(ClientLevel level, double x, double y, double z, double vx, double vy, double vz,
                                SpriteSet sprites, Kind kind) {
        super(level, x, y, z, 0.0, 0.0, 0.0);
        this.kind = kind;
        this.sprites = sprites;
        this.xd = vx;
        this.yd = vy;
        this.zd = vz;
        this.hasPhysics = false;
        this.gravity = 0.0F;
        this.phase = this.random.nextFloat() * Mth.TWO_PI;
        switch (kind) {
            case WISP -> {
                this.lifetime = 38 + this.random.nextInt(20);
                this.startSize = 0.012F;
                this.endSize = 0.07F + this.random.nextFloat() * 0.03F;
                this.startAlpha = 0.42F;
                this.friction = 0.96F;
                float g = 0.72F + this.random.nextFloat() * 0.06F;
                this.setColor(g, g + 0.02F, g + 0.06F);
            }
            case EXHALE -> {
                this.lifetime = 28 + this.random.nextInt(16);
                this.startSize = 0.035F;
                this.endSize = 0.16F + this.random.nextFloat() * 0.06F;
                this.startAlpha = 0.5F;
                this.friction = 0.88F;
                float g = 0.86F + this.random.nextFloat() * 0.06F;
                this.setColor(g, g, g + 0.03F);
            }
            default -> {
                this.lifetime = 6 + this.random.nextInt(6);
                this.startSize = 0.014F + this.random.nextFloat() * 0.008F;
                this.endSize = 0.004F;
                this.startAlpha = 1.0F;
                this.friction = 0.9F;
                this.setColor(1.0F, 0.85F, 0.35F);
            }
        }
        this.quadSize = this.startSize;
        this.alpha = this.startAlpha;
        this.setSpriteFromAge(sprites);
    }

    @Override
    public void tick() {
        super.tick();
        if (this.removed) return;
        float life = (float) this.age / this.lifetime;
        this.setSpriteFromAge(this.sprites);
        switch (this.kind) {
            case WISP -> {
                // A thin thread that wanders sideways as it rises, and thins out at the top.
                float curl = Mth.sin(this.age * 0.35F + this.phase) * 0.0018F;
                this.xd += curl;
                this.zd += Mth.cos(this.age * 0.29F + this.phase) * 0.0018F;
                this.yd = Math.min(this.yd + 0.0012, 0.028);
                this.alpha = this.startAlpha * (1.0F - life) * Math.min(1.0F, this.age / 4.0F);
            }
            case EXHALE -> {
                // Pushed out, then the push dies and the warm smoke lifts.
                this.yd += 0.0016;
                this.alpha = this.startAlpha * (1.0F - life * life);
            }
            default -> {
                this.yd += 0.0025;
                this.setColor(1.0F, 0.85F - 0.55F * life, 0.35F - 0.3F * life);
                this.alpha = 1.0F - life * 0.6F;
            }
        }
    }

    @Override
    public float getQuadSize(float partial) {
        float life = Mth.clamp((this.age + partial) / this.lifetime, 0.0F, 1.0F);
        float ease = this.kind == Kind.SPARK ? life : 1.0F - (1.0F - life) * (1.0F - life);
        return Mth.lerp(ease, this.startSize, this.endSize);
    }

    @Override
    protected int getLightColor(float partial) {
        return this.kind == Kind.SPARK ? LightTexture.FULL_BRIGHT : super.getLightColor(partial);
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }

    public record Provider(SpriteSet sprites, Kind kind) implements ParticleProvider<SimpleParticleType> {
        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                                       double vx, double vy, double vz) {
            return new IdleSmokeParticle(level, x, y, z, vx, vy, vz, this.sprites, this.kind);
        }
    }
}
