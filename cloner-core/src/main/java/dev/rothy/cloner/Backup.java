package dev.rothy.cloner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Password-protected backup of Rothy's signing key and clone identities.
 *
 * <p>Format: {@code "ROTHYBK1" | iterations (int) | salt (16) | iv (12) |
 * AES-256-GCM ciphertext of a zip}. The key comes from the password with
 * PBKDF2-HMAC-SHA256. The header is authenticated too, so any change to
 * the file is detected.
 */
public final class Backup {
    private static final byte[] MAGIC = "ROTHYBK1".getBytes(StandardCharsets.US_ASCII);
    private static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int HEADER = MAGIC.length + 4 + SALT_BYTES + IV_BYTES;
    /** Minimum password length accepted for new backups. */
    public static final int MIN_PASSWORD = 8;
    /** File names a backup may contain; anything else is rejected. */
    private static final Pattern ALLOWED = Pattern.compile(
            "clones\\.p12|backup\\.properties|identities/[A-Za-z0-9_.]+\\.properties");
    private static final int MAX_ENTRY = 1 << 20;

    /** The password was wrong or the file was modified. */
    public static final class BadPasswordException extends IOException {
        BadPasswordException() {
            super("Wrong password, or the backup file is damaged");
        }
    }

    private Backup() {
    }

    /**
     * Encrypts files into a backup.
     *
     * @param files name to contents; names must match the allowed set
     * @param password the password, at least {@link #MIN_PASSWORD} chars
     * @return the backup bytes
     * @throws IOException if encryption fails
     */
    public static byte[] encrypt(Map<String, byte[]> files, char[] password)
            throws IOException {
        if (password.length < MIN_PASSWORD) {
            throw new IllegalArgumentException("Password must have at least "
                    + MIN_PASSWORD + " characters");
        }
        SecureRandom rnd = new SecureRandom();
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        rnd.nextBytes(salt);
        rnd.nextBytes(iv);
        ByteBuffer header = ByteBuffer.allocate(HEADER);
        header.put(MAGIC).putInt(ITERATIONS).put(salt).put(iv);
        try {
            Cipher c = cipher(Cipher.ENCRYPT_MODE, password, salt, ITERATIONS, iv);
            c.updateAAD(header.array());
            byte[] body = c.doFinal(zip(files));
            byte[] out = Arrays.copyOf(header.array(), HEADER + body.length);
            System.arraycopy(body, 0, out, HEADER, body.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new IOException("Encryption failed: " + e.getMessage(), e);
        }
    }

    /**
     * Decrypts a backup.
     *
     * @param data the backup bytes
     * @param password the password
     * @return name to contents, only names from the allowed set
     * @throws BadPasswordException if the password is wrong or data changed
     * @throws IOException if the file is not a Rothy backup
     */
    public static Map<String, byte[]> decrypt(byte[] data, char[] password)
            throws IOException {
        if (data.length < HEADER + 16
                || !Arrays.equals(Arrays.copyOf(data, MAGIC.length), MAGIC)) {
            throw new IOException("Not a Rothy backup file");
        }
        ByteBuffer b = ByteBuffer.wrap(data);
        b.position(MAGIC.length);
        int iterations = b.getInt();
        if (iterations < 10_000 || iterations > 10_000_000) {
            throw new IOException("Unsupported backup file");
        }
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        b.get(salt);
        b.get(iv);
        try {
            Cipher c = cipher(Cipher.DECRYPT_MODE, password, salt, iterations, iv);
            c.updateAAD(data, 0, HEADER);
            return unzip(c.doFinal(data, HEADER, data.length - HEADER));
        } catch (AEADBadTagException e) {
            throw new BadPasswordException();
        } catch (GeneralSecurityException e) {
            throw new IOException("Decryption failed: " + e.getMessage(), e);
        }
    }

    private static Cipher cipher(int mode, char[] password, byte[] salt, int iterations,
            byte[] iv) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            Arrays.fill(key, (byte) 0);
            return c;
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                if (!ALLOWED.matcher(f.getKey()).matches()) {
                    throw new IllegalArgumentException("Not allowed in a backup: " + f.getKey());
                }
                zos.putNextEntry(new ZipEntry(f.getKey()));
                zos.write(f.getValue());
                zos.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = zis.getNextEntry()) != null; ) {
                // Only known names: nothing can be written outside the app.
                if (e.isDirectory() || !ALLOWED.matcher(e.getName()).matches()) {
                    continue;
                }
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                for (int n; (n = zis.read(chunk)) > 0; ) {
                    if (buf.size() + n > MAX_ENTRY) {
                        throw new IOException("Backup entry too large: " + e.getName());
                    }
                    buf.write(chunk, 0, n);
                }
                out.put(e.getName(), buf.toByteArray());
            }
        }
        return out;
    }
}
