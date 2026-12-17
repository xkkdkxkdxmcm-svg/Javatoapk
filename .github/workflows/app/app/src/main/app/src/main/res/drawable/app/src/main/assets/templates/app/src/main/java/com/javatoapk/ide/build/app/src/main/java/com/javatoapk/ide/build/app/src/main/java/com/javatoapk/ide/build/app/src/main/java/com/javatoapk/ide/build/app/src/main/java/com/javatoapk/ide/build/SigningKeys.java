package com.javatoapk.ide.build;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;

/**
 * Üretilen APK'ları imzalayan anahtar çifti. İlk kullanımda cihazda üretilir
 * (RSA-2048, kendinden imzalı X.509) ve uygulamanın özel klasöründe saklanır; böylece
 * aynı cihazda üretilen tüm APK'lar aynı imzayı taşır ve üzerine güncelleme kurulabilir.
 * Harici kütüphane (BouncyCastle) gerekmez: sertifika DER olarak elle oluşturulur.
 */
public final class SigningKeys {
    public final PrivateKey privateKey;
    public final X509Certificate certificate;

    private SigningKeys(PrivateKey k, X509Certificate c) {
        this.privateKey = k;
        this.certificate = c;
    }

    public static SigningKeys loadOrCreate(File dir) throws Exception {
        File keyFile = new File(dir, "signing.pk8");
        File certFile = new File(dir, "signing.x509.der");
        if (keyFile.isFile() && certFile.isFile()) {
            try {
                return load(keyFile, certFile);
            } catch (Exception broken) {
                // Bozuk dosyalar: yeniden üret.
            }
        }
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Klasör oluşturulamadı: " + dir);
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        KeyPair kp = gen.generateKeyPair();
        byte[] certDer = createSelfSignedCertificate(kp, "CN=JavaToAPK, O=JavaToAPK, C=TR");
        write(keyFile, kp.getPrivate().getEncoded());
        write(certFile, certDer);
        return load(keyFile, certFile);
    }

    private static SigningKeys load(File keyFile, File certFile) throws Exception {
        byte[] pk8 = Files.readAllBytes(keyFile.toPath());
        byte[] der = Files.readAllBytes(certFile.toPath());
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pk8));
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        return new SigningKeys(key, cert);
    }

    private static void write(File f, byte[] data) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
    }

    // ------------------------------------------------------------------ DER

    static byte[] createSelfSignedCertificate(KeyPair kp, String dn) throws Exception {
        byte[] sigAlg = seq(oid(new int[]{1, 2, 840, 113549, 1, 1, 11}), new byte[]{0x05, 0x00});
        byte[] name = name(dn);
        long now = System.currentTimeMillis();
        byte[] validity = seq(utcTime(now - 24L * 3600 * 1000), utcTime(2524607999000L /* 2049-12-31 23:59:59 UTC */));
        byte[] serial = integer(new BigInteger(64, new SecureRandom()).abs().add(BigInteger.ONE));
        byte[] version = tlv(0xA0, integer(BigInteger.valueOf(2)));
        byte[] tbs = seq(version, serial, sigAlg, name, validity, name, kp.getPublic().getEncoded());

        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(kp.getPrivate());
        sig.update(tbs);
        byte[] sigBytes = sig.sign();
        byte[] sigBits = new byte[sigBytes.length + 1];
        System.arraycopy(sigBytes, 0, sigBits, 1, sigBytes.length);
        return seq(tbs, sigAlg, tlv(0x03, sigBits));
    }

    private static byte[] name(String dn) {
        ByteArrayOutputStream rdns = new ByteArrayOutputStream();
        String[] parts = dn.split(",\\s*");
        for (String part : parts) {
            String[] kv = part.split("=", 2);
            int[] oid;
            int strTag = 0x0C; // UTF8String
            switch (kv[0]) {
                case "CN": oid = new int[]{2, 5, 4, 3}; break;
                case "O": oid = new int[]{2, 5, 4, 10}; break;
                case "C": oid = new int[]{2, 5, 4, 6}; strTag = 0x13; break; // PrintableString
                default: continue;
            }
            byte[] atv = seq(oid(oid), tlv(strTag, kv[1].getBytes(StandardCharsets.UTF_8)));
            byte[] set = tlv(0x31, atv);
            rdns.write(set, 0, set.length);
        }
        return tlv(0x30, rdns.toByteArray());
    }

    /** UTCTime (1950-2049 arası). */
    private static byte[] utcTime(long millis) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyMMddHHmmss'Z'", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return tlv(0x17, f.format(new java.util.Date(millis)).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] integer(BigInteger v) {
        return tlv(0x02, v.toByteArray());
    }

    private static byte[] oid(int[] parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(parts[0] * 40 + parts[1]);
        for (int i = 2; i < parts.length; i++) {
            long v = parts[i];
            byte[] tmp = new byte[10];
            int n = 0;
            tmp[n++] = (byte) (v & 0x7F);
            v >>>= 7;
            while (v > 0) {
                tmp[n++] = (byte) ((v & 0x7F) | 0x80);
                v >>>= 7;
            }
            for (int k = n - 1; k >= 0; k--) o.write(tmp[k]);
        }
        return tlv(0x06, o.toByteArray());
    }

    private static byte[] seq(byte[]... items) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] b : items) o.write(b, 0, b.length);
        return tlv(0x30, o.toByteArray());
    }

    private static byte[] tlv(int tag, byte[] content) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int len = content.length;
        if (len < 0x80) {
            o.write(len);
        } else if (len <= 0xFF) {
            o.write(0x81);
            o.write(len);
        } else if (len <= 0xFFFF) {
            o.write(0x82);
            o.write(len >>> 8);
            o.write(len & 0xFF);
        } else {
            o.write(0x83);
            o.write(len >>> 16);
            o.write((len >>> 8) & 0xFF);
            o.write(len & 0xFF);
        }
        o.write(content, 0, content.length);
        return o.toByteArray();
    }
          }
              
