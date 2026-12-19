package com.dost.driver;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;

public class PairingDecisionTest {
    @Test public void cancellationWakesWaiterAndRejectsLateClick() throws Exception {
        PairingDecision d = new PairingDecision();
        d.arm(60_000);
        FutureTask<Boolean> waiter = new FutureTask<>(d::await);
        Thread thread = new Thread(waiter);
        thread.setDaemon(true);
        thread.start();
        assertTrue(d.finish(false));
        assertFalse(waiter.get(2, TimeUnit.SECONDS));
        assertFalse(d.finish(true));
    }

    @Test public void cancelBeforePresentationCannotBeUndone() {
        PairingDecision d = new PairingDecision();
        d.finish(false);
        d.arm(60_000);
        assertFalse(d.finish(true));
        assertFalse(d.await());
    }

    @Test(timeout = 2000) public void timeoutCannotBeRenewed() {
        PairingDecision d = new PairingDecision();
        d.arm(10);
        assertFalse(d.await());
        d.arm(60_000);
        assertFalse(d.finish(true));
    }

    @Test public void firstDecisionWins() {
        PairingDecision d = new PairingDecision();
        d.arm(60_000);
        assertTrue(d.finish(true));
        assertFalse(d.finish(false));
        assertTrue(d.await());
    }
}
