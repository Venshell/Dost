package com.dost.driver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * AndroidView subtree handling in the line selection: a Compose
 * AndroidView host and its native children must survive into the tree
 * (traversal itself walks every visible child regardless of class),
 * and lines must carry the embedded-native annotation.
 */
public class ScreenTreeTest {
    private static ScreenTree.N node(String cls, String text, int l, int t, int r, int b) {
        ScreenTree.N n = new ScreenTree.N();
        n.cls = cls;
        n.text = text;
        n.b.left = l; n.b.top = t; n.b.right = r; n.b.bottom = b;
        n.enabled = true;
        return n;
    }

    @Test
    public void androidViewChildrenBecomeLines() {
        ScreenTree.N root = node("View", "", 0, 0, 1080, 2400);
        ScreenTree.N host = node("AndroidView", "", 0, 200, 1080, 1200);
        host.androidView = true;
        ScreenTree.N label = node("TextView", "Native label", 40, 240, 600, 320);
        label.inAndroidView = true;
        ScreenTree.N button = node("Button", "Native button", 40, 400, 600, 520);
        button.clickable = true;
        button.inAndroidView = true;
        host.kids.add(label);
        host.kids.add(button);
        root.kids.add(host);

        ScreenTree.mergeLabels(root);
        ScreenTree.selectLines(root, true);
        List<ScreenTree.N> flat = new ArrayList<>();
        ScreenTree.flatten(root, flat);
        List<ScreenTree.N> kept = new ArrayList<>();
        for (ScreenTree.N n : flat) if (n.keep) kept.add(n);

        // Host line kept (annotated), both native children kept.
        assertEquals(3, kept.size());
        StringBuilder sb = new StringBuilder();
        ScreenTree.appendLine(sb, 1, host);
        assertTrue(sb.toString().contains("androidview"));
        sb.setLength(0);
        ScreenTree.appendLine(sb, 2, label);
        assertTrue(sb.toString().contains("in-androidview"));
        assertTrue(sb.toString().contains("Native label"));
    }

    @Test
    public void hostDetection() {
        assertTrue(ScreenTree.isAndroidViewHost("AndroidView"));
        assertEquals(false, ScreenTree.isAndroidViewHost("WebView"));
    }
}
