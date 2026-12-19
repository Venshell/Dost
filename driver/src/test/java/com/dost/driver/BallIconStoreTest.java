package com.dost.driver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Priority chain and input guards for ball images (pure file logic). */
public class BallIconStoreTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private File write(String name) throws Exception {
        File f = new File(tmp.getRoot(), name);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(new byte[] {1, 2, 3});
        }
        return f;
    }

    @Test
    public void replacementPreservesOldSlotUntilCommit() throws Exception {
        File dir = tmp.getRoot();
        File original = write("idle.png");
        File blocked = tmp.newFolder("idle.gif");
        try {
            BallIconStore.replaceIcon(dir, "idle", "gif", new byte[] {4});
            org.junit.Assert.fail("cannot replace a directory");
        } catch (java.io.IOException expected) {
            assertEquals(3, original.length());
            assertEquals(2, dir.list().length);
        }
        assertTrue(blocked.delete());
        BallIconStore.replaceIcon(dir, "idle", "gif", new byte[] {4});
        assertTrue(!original.exists());
        BallIconStore.replaceIcon(dir, "idle", "gif", new byte[] {5, 6});
        assertEquals(2, BallIconStore.agentFile(dir, "idle").length());
    }

    @Test
    public void customWinsOverAgentWhenActive() throws Exception {
        write("manual.png");
        write("default.png");
        write("working.png");
        File resolved = BallIconStore.resolve(tmp.getRoot(), true, "manual.png", "working");
        assertEquals("manual.png", resolved.getName());
    }

    @Test
    public void inactiveCustomFallsToAgentThenDefault() throws Exception {
        write("manual.png");
        write("idle.webp");
        write("default.png");
        assertEquals("idle.webp",
                BallIconStore.resolve(tmp.getRoot(), false, "manual.png", "idle").getName());
        assertEquals("default.png",
                BallIconStore.resolve(tmp.getRoot(), false, "manual.png", "working").getName());
    }

    @Test
    public void missingCustomFileFallsThrough() throws Exception {
        write("default.gif");
        assertEquals("default.gif",
                BallIconStore.resolve(tmp.getRoot(), true, "manual.png", "idle").getName());
    }

    @Test
    public void nothingStoredMeansBuiltInBall() {
        assertNull(BallIconStore.resolve(tmp.getRoot(), true, "manual.png", "idle"));
        assertNull(BallIconStore.resolve(tmp.getRoot(), false, "", "working"));
    }

    @Test
    public void canonicalStateArtIsPickedLive() throws Exception {
        write("surprised.png");
        write("sleeping.png");
        write("powering-down.png");
        write("working.png");
        write("default.png");
        assertEquals("surprised.png", BallIconStore.resolve(
                tmp.getRoot(), false, "", "surprised").getName());
        assertEquals("sleeping.png", BallIconStore.resolve(
                tmp.getRoot(), false, "", "sleeping").getName());
        assertEquals("powering-down.png", BallIconStore.resolve(
                tmp.getRoot(), false, "", "powering-down").getName());
    }

    @Test
    public void manualNameRejectsPathTricks() throws Exception {
        write("default.png");
        // A tampered pref must not escape the ball directory.
        assertEquals("default.png", BallIconStore.resolve(
                tmp.getRoot(), true, "../default.png", "idle").getName());
        assertTrue(!BallIconStore.isManualName("manual.bmp"));
        assertTrue(BallIconStore.isManualName("manual.jpg"));
    }

    @Test
    public void sniffAcceptsOnlyKnownFormats() {
        assertEquals("png", BallIconStore.sniffExtension(
                new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 0, 0, 0}));
        assertEquals("jpg", BallIconStore.sniffExtension(
                new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}));
        assertEquals("gif", BallIconStore.sniffExtension(
                new byte[] {'G', 'I', 'F', '8', '9', 'a'}));
        assertEquals("webp", BallIconStore.sniffExtension(new byte[] {
                'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'}));
        assertNull(BallIconStore.sniffExtension(new byte[] {'<', 's', 'v', 'g', '>'}));
        assertNull(BallIconStore.sniffExtension(new byte[0]));
    }

    @Test
    public void readCappedRejectsOversize() throws Exception {
        byte[] small = BallIconStore.readCapped(
                new ByteArrayInputStream(new byte[16]), 16);
        assertEquals(16, small.length);
        assertNull(BallIconStore.readCapped(
                new ByteArrayInputStream(new byte[17]), 16));
    }

    @Test
    public void sampleSizeDownsamplesHugeImages() {
        assertEquals(1, BallIconStore.sampleSize(100, 100, 512));
        assertEquals(8, BallIconStore.sampleSize(8000, 8000, 512));
        // Wide panorama: height is the limiting side for centre-crop.
        assertEquals(1, BallIconStore.sampleSize(8000, 200, 512));
    }

    @Test
    public void emptyFileCountsAsMissing() throws Exception {
        Files.createFile(new File(tmp.getRoot(), "manual.png").toPath());
        write("default.png");
        assertEquals("default.png",
                BallIconStore.resolve(tmp.getRoot(), true, "manual.png", "idle").getName());
    }
}
