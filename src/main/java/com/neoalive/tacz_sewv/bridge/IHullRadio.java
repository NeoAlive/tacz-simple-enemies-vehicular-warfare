package com.neoalive.tacz_sewv.bridge;

import com.neoalive.tacz_sewv.crew.CrewTalk;
import com.neoalive.tacz_sewv.crew.RadioQueue;

/** The hull's radio queue, mixed onto SBW's {@code VehicleEntity} by {@code MixinVehicleRadioQueue}. Transient. */
public interface IHullRadio {

    /** The queue, created on first use. */
    RadioQueue sewv$radio();

    /** The queue if one exists, else null. */
    RadioQueue sewv$radioOrNull();

    /** In-flight multi-clip talk, or null. */
    CrewTalk.Session sewv$talk();

    void sewv$talk(CrewTalk.Session session);
}
