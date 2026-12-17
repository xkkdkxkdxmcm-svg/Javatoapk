package com.javatoapk.ide.build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Properties;

/** Proje kökündeki project.properties dosyasının modeli. */
public final class ProjectConfig {
    public static final String FILE_NAME = "project.properties";
    public static final int[] JAVA_LEVELS = {8, 11, 17, 21, 25};

    public String appName = "Uygulamam";
    public String packageName = "com.example.app";
    public int javaVersion = 17;
    public int minSdk = 26;
    public int targetSdk = 34;
    public int versionCode = 1;
    public String versionName = "1.0";
    /** AUTO, ACTIVITY veya CONSOLE */
    public String mode = "AUTO";
    /** Boş ise otomatik bulunur. Tam sınıf adı (ör. com.example.Main). */
    public String mainClass = "";
    /** Virgülle ayrılmış izinler (ör. INTERNET,VIBRATE). */
    public String permissions = "";

    public static ProjectConfig load(File projectDir) {
        ProjectConfig c = new ProjectConfig();
        File f = new File(projectDir, FILE_NAME);
        if (!f.isFile()) {
            c.appName = projectDir.getName();
            c.packageName = "com.example." + sanitizeSegment(projectDir.getName());
            return c;
        }
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(f)) {
            p.load(new java.io.InputStreamReader(in, "UTF-8"));
        } catch (IOException e) {
            return c;
        }
        c.appName = p.getProperty("appName", projectDir.getName());
        c.packageName = p.getProperty("packageName", "com.example." + sanitizeSegment(projectDir.getName()));
        c.javaVersion = parseInt(p.getProperty("javaVersion"), 17);
        c.minSdk = parseInt(p.getProperty("minSdk"), 26);
        c.targetSdk = parseInt(p.getProperty("targetSdk"), 34);
        c.versionCode = parseInt(p.getProperty("versionCode"), 1);
        c.versionName = p.getProperty("versionName", "1.0");
        c.mode = p.getProperty("mode", "AUTO").trim().toUpperCase();
        c.mainClass = p.getProperty("mainClass", "").trim();
        c.permissions = p.getProperty("permissions", "").trim();
        if (c.minSdk < 26) c.minSdk = 26; // D8 + java.nio için en düşük sınır
        return c;
    }

    public void save(File projectDir) throws IOException {
        Properties p = new Properties();
        p.setProperty("appName", appName);
        p.setProperty("packageName", packageName);
        p.setProperty("javaVersion", String.valueOf(javaVersion));
        p.setProperty("minSdk", String.valueOf(minSdk));
        p.setProperty("targetSdk", String.valueOf(targetSdk));
        p.setProperty("versionCode", String.valueOf(versionCode));
        p.setProperty("versionName", versionName);
        p.setProperty("mode", mode);
        p.setProperty("mainClass", mainClass);
        p.setProperty("permissions", permissions);
        try (OutputStream out = new FileOutputStream(new File(projectDir, FILE_NAME))) {
            p.store(new java.io.OutputStreamWriter(out, "UTF-8"), "JavaToAPK proje ayarları");
        }
    }

    public static String sanitizeSegment(String s) {
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toLowerCase().toCharArray()) {
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) sb.append(ch);
        }
        if (sb.length() == 0 || Character.isDigit(sb.charAt(0))) sb.insert(0, 'p');
        return sb.toString();
    }

    public static boolean isValidPackage(String pkg) {
        if (pkg == null || !pkg.contains(".")) return false;
        for (String seg : pkg.split("\\.", -1)) {
            if (seg.isEmpty() || !Character.isJavaIdentifierStart(seg.charAt(0))) return false;
            for (int i = 1; i < seg.length(); i++) {
                if (!Character.isJavaIdentifierPart(seg.charAt(i))) return false;
            }
        }
        return true;
    }

    private static int parseInt(String s, int def) {
        try {
            return s == null ? def : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
  }
