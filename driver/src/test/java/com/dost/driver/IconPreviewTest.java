package com.dost.driver;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class IconPreviewTest {
    @Test public void everySlotCanBePreviewedWithoutMaskingSystemStates() {
        for (String slot : BallState.ICON_STATES) {
            IconPreview preview = new IconPreview(slot, 100);
            assertEquals(slot, preview.select("idle", 100));
            assertEquals(slot, preview.select("working", 15_000_000_099L));
            assertEquals("working", preview.select("working", 15_000_000_100L));
            for (String live : new String[]{"surprised", "sleeping", "powering-down"})
                assertEquals(live, preview.select(live, 101));
        }
    }

    @Test public void nextUploadEndsPreviewByDefault() {
        try {
            IconPreview.onUpload("thinking", true);
            assertEquals("thinking", IconPreview.forDisplay("idle"));
            IconPreview.onUpload("happy", false);
            assertEquals("idle", IconPreview.forDisplay("idle"));
        } finally {
            IconPreview.onUpload("idle", false);
        }
    }
}
