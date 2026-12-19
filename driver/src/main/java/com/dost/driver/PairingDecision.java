package com.dost.driver;

import java.util.concurrent.TimeUnit;

/** One pairing request, with a renewable monotonic deadline and exactly one outcome. */
final class PairingDecision {
    volatile String dialogName = "";
    private boolean done;
    private boolean approved;
    private long deadline;
    private boolean armed;

    synchronized void arm(long timeoutMs) {
        if (done) return;
        long now = System.nanoTime();
        if (armed && deadline - now <= 0) {
            finish(false);
            return;
        }
        deadline = now + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        armed = true;
        notifyAll();
    }

    synchronized boolean finish(boolean allow) {
        if (done) return false;
        approved = allow && armed && deadline - System.nanoTime() > 0;
        done = true;
        notifyAll();
        return true;
    }

    synchronized boolean await() {
        while (!done) {
            long remaining = deadline - System.nanoTime();
            if (!armed || remaining <= 0) {
                finish(false);
                break;
            }
            try {
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            } catch (InterruptedException e) {
                finish(false);
                Thread.currentThread().interrupt();
            }
        }
        return approved;
    }
}
