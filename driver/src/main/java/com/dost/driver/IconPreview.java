package com.dost.driver;

/** An optional, process-local preview. Never override approval, pause or display-down. */
final class IconPreview {
    private static final long DURATION_NS = 15_000_000_000L;
    private static volatile IconPreview current;
    private final String slot;
    private final long started;

    IconPreview(String slot, long started) {
        this.slot = slot;
        this.started = started;
    }

    static void onUpload(String slot, boolean preview) {
        current = preview ? new IconPreview(slot, System.nanoTime()) : null;
    }

    static String forDisplay(String live) {
        IconPreview p = current;
        return p == null ? live : p.select(live, System.nanoTime());
    }

    String select(String live, long now) {
        if (now - started >= DURATION_NS) return live;
        return "idle".equals(live) || "working".equals(live) ? slot : live;
    }
}
