package com.neoalive.tacz_sewv.util;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.DefaultVehicleData;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;

/** Reads SBW's per hull EngineInfo json. Valid from the spawn tick, unlike the live engine field. */
public final class EngineData {

    private EngineData() {}

    public static double number(VehicleEntity hull, String key, double fallback) {
        return number(hull.computed(), key, fallback);
    }

    public static double number(@Nullable DefaultVehicleData data, String key, double fallback) {
        return data == null ? fallback : SbwJson.number(data.getEngineInfo(), key, fallback);
    }

    public static boolean flag(VehicleEntity hull, String key, boolean fallback) {
        return SbwJson.flag(hull.computed().getEngineInfo(), key, fallback);
    }
}
