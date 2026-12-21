package com.neoalive.tacz_sewv.entity.ai.core;

import com.neoalive.tacz_sewv.entity.ai.navigation.ShipFootprint;

public final class ShipMotionSelfCheck {

    public static void main(String[] args) {
        ShipMotion model = new ShipMotion(1, 0.55, 0.055, 0.085, 0.75, 0.82, 1, 0);
        ShipMotion.State rest = new ShipMotion.State(0, 0, 0, 0, 0, 0, 0, 0, 0);
        ShipMotion.State noWay = run(model, rest, new ShipMotion.Control(0, 1, 1), 16);
        assert noWay.yaw() == 0 : "A stationary ship cannot steer without making way";

        ShipMotion.State ahead = run(model, rest, new ShipMotion.Control(1, 1, 1), 16);
        ShipMotion.State astern = run(model, rest, new ShipMotion.Control(-1, 1, 1), 16);
        assert ahead.z() > 0 && ahead.yaw() < 0 : "Ahead and port should swing the bow left";
        assert astern.z() < 0 && astern.yaw() > 0 : "Astern must reverse the rudder response";
        assert Math.abs(ahead.x()) > 0 : "The simulated turn must advance the hull along its arc";

        ShipMotion.State sideways = new ShipMotion.State(0, 0, 0, 0.4, 0, 0, 0, 0, 0);
        ShipMotion.State coast = run(model, sideways, ShipMotion.Control.COAST, 12);
        assert coast.x() > 1 : "Residual sway carries a coasting hull sideways";
        assert coast.vx() > 0 && coast.vx() < sideways.vx() : "Fluid drag must reduce sway";
        ShipMotion.State moving = run(model, rest, new ShipMotion.Control(1, 0, 1), 30);
        assert run(model, moving, ShipMotion.Control.COAST, 16).z()
                > run(model, moving, new ShipMotion.Control(-1, 0, 1), 16).z()
                : "Astern reduces the stopping distance of an ahead-moving hull";

        checkPhysicsBoat(rest);

        var stern = new ShipFootprint.Box(0, -22, 1, 0, 2, 6, 62, 65);
        var crossing = new ShipFootprint.Box(3, -27, 0, 1, 2, 5, 62, 65);
        var deckCargo = new ShipFootprint.Box(3, -27, 0, 1, 2, 5, 70, 75);
        var clear = new ShipFootprint.Box(9, -27, 0, 1, 2, 5, 62, 65);
        assert stern.overlaps(crossing, 0) : "An offset stern must register a crossing collision";
        assert !stern.overlaps(deckCargo, 0.6) : "Vertically separated parts must not foul a pass";
        assert !stern.overlaps(clear, 0.6) : "A finite clearance should permit an adjacent lane";
        System.out.println("Ship motion and footprint self-check: OK");
    }

    /** SBW's speedboat numbers. */
    private static void checkPhysicsBoat(ShipMotion.State rest) {
        ShipMotion boat = ShipMotion.physics(1.5, 1.0, 0.15, 1);
        ShipMotion.State fast = run(boat, rest, new ShipMotion.Control(1, 0, 1), 200);
        assert Math.abs(fast.z() - rest.z()) > 100 && Math.abs(fast.vz() - boat.ahead()) < 0.01 : "never reached top speed";
        ShipMotion.State port = run(boat, rest, new ShipMotion.Control(1, 1, 1), 20);
        assert port.yaw() < 0 && port.x() > 0 : "ahead with left helm must swing and go left";
        ShipMotion.State back = run(boat, rest, new ShipMotion.Control(-1, 1, 1), 40);
        assert back.z() < 0 && back.spin() > 0 : "astern reverses the helm once making way";
        ShipMotion.State turning = run(boat, fast, new ShipMotion.Control(1, 1, 1), 200);
        assert Math.abs(turning.spin() + boat.yawMax()) < 0.01 : "settled swing " + turning.spin();
        double coast = run(boat, fast, ShipMotion.Control.COAST, 200).z() - fast.z();
        assert coast > 0 && coast < boat.driftDistance(fast) : "drift estimate must cover the real coast " + coast;
    }

    private static ShipMotion.State run(ShipMotion model, ShipMotion.State start,
                                        ShipMotion.Control control, int ticks) {
        ShipMotion.State state = start;
        for (int tick = 0; tick < ticks; tick++) state = model.advance(state, control, tick);
        return state;
    }
}
