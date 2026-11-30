package com.neoalive.tacz_sewv.client.perf;

/** Client game tick a hull last passed its renderer's visibility test. Mixed onto VehicleEntity. */
public interface IVehicleSeen {

    long NEVER = Long.MIN_VALUE;

    long tacz_sewv$seenTick();

    void tacz_sewv$markSeen(long gameTime);
}
