package com.dost.driver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UpdateCheckTest {
    @Test
    public void milestoneOrdersWithinSameBase() {
        assertTrue(UpdateCheck.isNewer("v0.1.0-m3.33", "0.1.0-m3.32"));
        assertFalse(UpdateCheck.isNewer("v0.1.0-m3.32", "0.1.0-m3.32"));
        assertFalse(UpdateCheck.isNewer("v0.1.0-m3.31", "0.1.0-m3.32"));
        assertTrue(UpdateCheck.isNewer("v0.1.0-m4.0", "0.1.0-m3.99"));
    }

    @Test
    public void baseVersionDominates() {
        assertTrue(UpdateCheck.isNewer("v0.2.0", "0.1.0-m3.32"));
        assertTrue(UpdateCheck.isNewer("v1.0.0", "0.9.9-m9.9"));
        assertFalse(UpdateCheck.isNewer("v0.1.0", "0.1.0-m3.32"));
    }

    @Test
    public void garbageIsNotNewer() {
        assertFalse(UpdateCheck.isNewer(null, "0.1.0-m3.32"));
        assertFalse(UpdateCheck.isNewer("latest", "0.1.0-m3.32"));
        assertEquals(0, UpdateCheck.compare("x", "y"));
    }
}
