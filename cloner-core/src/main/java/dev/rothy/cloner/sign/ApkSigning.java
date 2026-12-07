package dev.rothy.cloner.sign;

import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import java.io.File;
import java.io.IOException;
import java.util.Collections;

/** Signs and verifies APKs with apksig (v1 + v2 + v3 schemes). */
public final class ApkSigning {
    private ApkSigning() {
    }

    /**
     * Signs {@code in} into {@code out}. apksig also zip-aligns the output.
     *
     * @param in unsigned APK
     * @param out signed APK to write
     * @param key signing key
     * @throws IOException if signing fails
     */
    public static void sign(File in, File out, SigningKey key) throws IOException {
        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder("CERT",
                key.privateKey, Collections.singletonList(key.certificate)).build();
        try {
            new ApkSigner.Builder(Collections.singletonList(cfg))
                    .setInputApk(in)
                    .setOutputApk(out)
                    .setV1SigningEnabled(true)
                    .setV2SigningEnabled(true)
                    .setV3SigningEnabled(true)
                    .setCreatedBy("Rothy")
                    .build()
                    .sign();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Signing failed: " + e.getMessage(), e);
        }
    }

    /**
     * Verifies an APK signature.
     *
     * @param apk the APK
     * @return null if valid, otherwise a description of the errors
     */
    public static String verify(File apk) {
        try {
            ApkVerifier.Result r = new ApkVerifier.Builder(apk).build().verify();
            return r.isVerified() ? null : r.getAllErrors().toString();
        } catch (Exception e) {
            return e.toString();
        }
    }
}
