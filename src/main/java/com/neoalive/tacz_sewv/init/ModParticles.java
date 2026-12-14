package com.neoalive.tacz_sewv.init;

import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import com.neoalive.tacz_sewv.TaczSewv;

/** Particles for the smoking idle; client providers are in {@code ClientModEvents}. */
public final class ModParticles {
    public static final DeferredRegister<ParticleType<?>> PARTICLES =
            DeferredRegister.create(ForgeRegistries.PARTICLE_TYPES, TaczSewv.MODID);

    public static final RegistryObject<SimpleParticleType> CIG_SMOKE =
            PARTICLES.register("cig_smoke", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> EXHALE =
            PARTICLES.register("exhale", () -> new SimpleParticleType(false));
    public static final RegistryObject<SimpleParticleType> SPARK =
            PARTICLES.register("spark", () -> new SimpleParticleType(false));

    private ModParticles() {}
}
