package com.neoalive.tacz_sewv.entity.ai.core.gunnery;

import com.neoalive.tacz_sewv.entity.ai.support.BreakContact;

/** Close-in gun geometry with the numbers of the shipped hulls. */
public final class GunReachSelfCheck {

    private GunReachSelfCheck() {}

    public static void main(String[] args) {
        // A man (centre 1.0 up) against a T-90: coax 2.4 up on a 1.2 arm, 5 degrees down.
        assert !GunReach.bears(2.3, -1.4, 1.2, -5, 20) : "pressed on the side is under the gun";
        assert GunReach.bears(13.0, -1.4, 1.2, -5, 20) : "a few lengths off is in reach";
        // A BMP firing port, 1.8 up, 40 degrees down.
        assert GunReach.bears(1.2, -0.8, 0.0, -40, 40) : "a port gunner reaches a man beside the hull";
        assert !GunReach.bears(0.5, -0.8, 0.0, -40, 40) : "but not one tight under the port";
        // Inside the barrel, whatever the angle.
        assert !GunReach.bears(4.0, 0.0, 6.0, -10, 20) : "a target inside the barrel cannot be shot";
        // Something on the roof.
        assert !GunReach.bears(1.5, 3.0, 1.0, -5, 20) : "above the elevation stop";
        // Breaking contact: away from it, or whichever end is open.
        assert BreakContact.gear(0.0, true, true) == 1 : "ahead from one at the side";
        assert BreakContact.gear(4.0, true, true) == -1 : "astern from one at the bow";
        assert BreakContact.gear(-4.0, true, true) == 1 : "ahead from one at the stern";
        assert BreakContact.gear(0.0, false, true) == -1 : "astern when ahead is blocked";
        assert BreakContact.gear(4.0, true, false) == 1 : "through it when the stern is blocked";
        assert BreakContact.gear(0.0, false, false) == 0 : "boxed in stays put";
        System.out.println("gun reach self-check: OK");
    }
}
