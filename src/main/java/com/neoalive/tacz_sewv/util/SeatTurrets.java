package com.neoalive.tacz_sewv.util;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.entity.vehicle.turret.VehicleTurretRuntime;

/** Which seat works which turret. A hull has a list of turrets, each bound to a seat by id. */
public final class SeatTurrets {

    private SeatTurrets() {}

    /** Seat of the main turret, the driver's on a hull without turrets, -1 for a turret no seat works. */
    public static int gunnerSeat(VehicleEntity hull) {
        VehicleTurretRuntime main = hull.mainTurretRuntime();
        return main == null ? 0 : hull.turretControllerSeat(main.getDef().getId());
    }

    /** Id of the first turret the seat works, null when it works none. */
    @Nullable
    public static String turretOf(VehicleEntity hull, int seat) {
        VehicleTurretRuntime turret = hull.firstControlledTurret(seat);
        return turret == null ? null : turret.getDef().getId();
    }
}
