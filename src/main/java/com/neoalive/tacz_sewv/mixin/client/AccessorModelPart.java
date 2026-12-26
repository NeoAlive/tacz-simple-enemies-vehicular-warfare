package com.neoalive.tacz_sewv.mixin.client;

import java.util.List;

import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The cube list of a bone, swapped by {@code TightUniform}. */
@Mixin(ModelPart.class)
public interface AccessorModelPart {

    @Accessor("cubes")
    List<ModelPart.Cube> tacz_sewv$getCubes();

    @Mutable
    @Accessor("cubes")
    void tacz_sewv$setCubes(List<ModelPart.Cube> cubes);
}
