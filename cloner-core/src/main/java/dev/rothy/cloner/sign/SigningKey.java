package dev.rothy.cloner.sign;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Date;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.OperatorCreationException;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/**
 * The key clones are signed with.
 *
 * <p>Keep the keystore file: Android only accepts an update to a clone if it
 * is signed with the same key, so losing it means uninstalling the clone
 * (and its data) before installing a newer one.
 */
public final class SigningKey {
    private static final String ALIAS = "rothy";

    public final PrivateKey privateKey;
    public final X509Certificate certificate;

    private SigningKey(PrivateKey privateKey, X509Certificate certificate) {
        this.privateKey = privateKey;
        this.certificate = certificate;
    }

    /**
     * Loads the key from a PKCS#12 file, creating it first if missing.
     *
     * @param file keystore path
     * @param password keystore and key password
     * @return the key
     * @throws IOException on I/O or crypto failure
     */
    public static SigningKey loadOrCreate(File file, char[] password) throws IOException {
        try {
            KeyStore ks = KeyStore.getInstance("PKCS12");
            if (file.isFile()) {
                try (InputStream in = new FileInputStream(file)) {
                    ks.load(in, password);
                }
                return new SigningKey((PrivateKey) ks.getKey(ALIAS, password),
                        (X509Certificate) ks.getCertificate(ALIAS));
            }
            SigningKey key = generate();
            ks.load(null, null);
            ks.setKeyEntry(ALIAS, key.privateKey, password,
                    new Certificate[] {key.certificate});
            File parent = file.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Cannot create " + parent);
            }
            try (OutputStream out = new FileOutputStream(file)) {
                ks.store(out, password);
            }
            return key;
        } catch (GeneralSecurityException e) {
            throw new IOException("Keystore error: " + e.getMessage(), e);
        }
    }

    /** Generates a new RSA-2048 key with a 30-year self-signed certificate. */
    public static SigningKey generate() throws GeneralSecurityException {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        KeyPair pair = gen.generateKeyPair();
        X500Name subject = new X500Name("CN=Rothy, O=Rothy");
        long now = System.currentTimeMillis();
        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(subject,
                BigInteger.valueOf(now), new Date(now - 86_400_000L),
                new Date(now + 30L * 365 * 86_400_000L), subject, pair.getPublic());
        try {
            ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA")
                    .build(pair.getPrivate());
            X509Certificate cert = new JcaX509CertificateConverter()
                    .getCertificate(builder.build(signer));
            return new SigningKey(pair.getPrivate(), cert);
        } catch (OperatorCreationException e) {
            throw new GeneralSecurityException(e);
        }
    }
}
