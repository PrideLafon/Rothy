package dev.rothy.cloner;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BackupTest {
    private static final char[] PW = "correct horse battery".toCharArray();

    private static Map<String, byte[]> sample() {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("clones.p12", new byte[] {1, 2, 3, 4, 5});
        files.put("identities/com.app.clone1.properties",
                "androidId=0123456789abcdef\n".getBytes(StandardCharsets.UTF_8));
        files.put("backup.properties", "version=1\n".getBytes(StandardCharsets.UTF_8));
        return files;
    }

    @Test
    void roundTrips() throws Exception {
        Map<String, byte[]> in = sample();
        Map<String, byte[]> out = Backup.decrypt(Backup.encrypt(in, PW), PW);
        assertEquals(in.keySet(), out.keySet());
        for (String k : in.keySet()) {
            assertArrayEquals(in.get(k), out.get(k), k);
        }
    }

    @Test
    void contentsAreNotReadableWithoutThePassword() throws Exception {
        byte[] data = Backup.encrypt(sample(), PW);
        String asText = new String(data, StandardCharsets.ISO_8859_1);
        assertFalse(asText.contains("androidId"));
        assertFalse(asText.contains("identities/"));
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        byte[] data = Backup.encrypt(sample(), PW);
        assertThrows(Backup.BadPasswordException.class,
                () -> Backup.decrypt(data, "wrong password!".toCharArray()));
    }

    @Test
    void tamperingIsDetected() throws Exception {
        byte[] data = Backup.encrypt(sample(), PW);
        data[data.length - 20] ^= 1; // body
        assertThrows(Backup.BadPasswordException.class, () -> Backup.decrypt(data, PW));
        byte[] data2 = Backup.encrypt(sample(), PW);
        data2[14] ^= 1; // salt, inside the authenticated header
        assertThrows(Backup.BadPasswordException.class, () -> Backup.decrypt(data2, PW));
    }

    @Test
    void otherFilesAreRejected() {
        assertThrows(IOException.class,
                () -> Backup.decrypt("not a backup".getBytes(StandardCharsets.UTF_8), PW));
    }

    @Test
    void shortPasswordsAndUnsafeNamesAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> Backup.encrypt(sample(), "short".toCharArray()));
        Map<String, byte[]> evil = new LinkedHashMap<>();
        evil.put("../../shared_prefs/x.xml", new byte[1]);
        assertThrows(IllegalArgumentException.class, () -> Backup.encrypt(evil, PW));
    }

    @Test
    void eachBackupUsesFreshSaltAndIv() throws Exception {
        byte[] a = Backup.encrypt(sample(), PW);
        byte[] b = Backup.encrypt(sample(), PW);
        assertFalse(java.util.Arrays.equals(java.util.Arrays.copyOfRange(a, 12, 40),
                java.util.Arrays.copyOfRange(b, 12, 40)));
        assertTrue(a.length > 40);
    }
}
