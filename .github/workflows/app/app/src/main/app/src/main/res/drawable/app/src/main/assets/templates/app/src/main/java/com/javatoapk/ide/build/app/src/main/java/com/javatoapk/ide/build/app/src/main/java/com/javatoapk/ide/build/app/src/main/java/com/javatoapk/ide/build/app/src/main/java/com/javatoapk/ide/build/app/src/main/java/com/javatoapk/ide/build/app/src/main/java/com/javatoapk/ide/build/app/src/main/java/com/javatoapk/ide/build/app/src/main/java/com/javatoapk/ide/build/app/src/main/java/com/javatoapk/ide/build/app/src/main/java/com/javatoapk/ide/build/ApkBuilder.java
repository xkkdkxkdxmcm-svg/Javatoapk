package com.javatoapk.ide.build;

import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** classes.dex + ikili manifest + varlıklardan APK paketler ve apksig ile v1+v2+v3 imzalar. */
public final class ApkBuilder {
    private ApkBuilder() {}

    public static void pack(File unsignedApk, byte[] binaryManifest, List<File> dexFiles,
                            File assetsDir, File javaResourcesDir, List<File> jars) throws IOException {
        Set<String> written = new HashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(unsignedApk)))) {
            zip.setLevel(6);
            put(zip, written, "AndroidManifest.xml", binaryManifest);
            for (File dex : dexFiles) {
                putFile(zip, written, dex.getName(), dex);
            }
            if (assetsDir != null && assetsDir.isDirectory()) addDir(zip, written, assetsDir, "assets/");
            if (javaResourcesDir != null && javaResourcesDir.isDirectory()) {
                addDir(zip, written, javaResourcesDir, "");
            }
            for (File jar : jars) {
                try (ZipFile zf = new ZipFile(jar)) {
                    Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        String n = e.getName();
                        if (e.isDirectory() || n.endsWith(".class") || n.startsWith("META-INF/")
                                || n.equals("AndroidManifest.xml") || n.endsWith(".java")) continue;
                        if (!written.add(n)) continue;
                        zip.putNextEntry(new ZipEntry(n));
                        try (InputStream in = zf.getInputStream(e)) {
                            copy(in, zip);
                        }
                        zip.closeEntry();
                    }
                } catch (IOException ex) {
                    // Bozuk JAR kaynakları atlanır; sınıflar zaten dex'e girdi.
                }
            }
        }
    }

    /** @return doğrulama özeti (örn. "v1 v2 v3"). */
    public static String sign(File unsignedApk, File signedApk, SigningKeys keys, int minSdk) throws Exception {
        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder(
                "JAVATOAPK", keys.privateKey, Collections.singletonList(keys.certificate)).build();
        ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(cfg))
                .setInputApk(unsignedApk)
                .setOutputApk(signedApk)
                .setMinSdkVersion(minSdk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setCreatedBy("JavaToAPK")
                .build();
        signer.sign();

        ApkVerifier.Result r = new ApkVerifier.Builder(signedApk).setMinCheckedPlatformVersion(minSdk).build().verify();
        if (!r.isVerified()) {
            StringBuilder sb = new StringBuilder("İmza doğrulaması başarısız:");
            for (ApkVerifier.IssueWithParams p : r.getErrors()) sb.append(' ').append(p);
            throw new IOException(sb.toString());
        }
        List<String> schemes = new ArrayList<>();
        if (r.isVerifiedUsingV1Scheme()) schemes.add("v1");
        if (r.isVerifiedUsingV2Scheme()) schemes.add("v2");
        if (r.isVerifiedUsingV3Scheme()) schemes.add("v3");
        return String.join(" ", schemes);
    }

    private static void addDir(ZipOutputStream zip, Set<String> written, File dir, String prefix) throws IOException {
        File[] children = dir.listFiles();
        if (children == null) return;
        java.util.Arrays.sort(children);
        for (File c : children) {
            if (c.isDirectory()) {
                addDir(zip, written, c, prefix + c.getName() + "/");
            } else if (!c.getName().endsWith(".java") && !c.getName().endsWith(".class")) {
                putFile(zip, written, prefix + c.getName(), c);
            }
        }
    }

    private static void put(ZipOutputStream zip, Set<String> written, String name, byte[] data) throws IOException {
        if (!written.add(name)) return;
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    private static void putFile(ZipOutputStream zip, Set<String> written, String name, File f) throws IOException {
        if (!written.add(name)) return;
        zip.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            copy(in, zip);
        }
        zip.closeEntry();
    }

    private static void copy(InputStream in, java.io.OutputStream out) throws IOException {
        byte[] buf = new byte[32 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
