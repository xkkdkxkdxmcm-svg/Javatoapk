package com.javatoapk.ide.build;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** AndroidManifest.xml (düz metin) üretir ve gerekirse kullanıcının manifest'ini onarır. */
public final class ManifestBuilder {
    private ManifestBuilder() {}

    public static final String RUNNER_CLASS = "javatoapk.gen.RunnerActivity";

    /**
     * @param activities manifest'e yazılacak Activity sınıfları; ilki başlatıcı (launcher) olur.
     * @param console    true ise konsol çalıştırıcı (RunnerActivity) başlatıcı olur.
     */
    public static String generate(ProjectConfig c, List<String> activities, boolean console) {
        StringBuilder x = new StringBuilder();
        x.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        x.append("<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\"\n");
        x.append("    package=\"").append(esc(c.packageName)).append("\"\n");
        x.append("    android:versionCode=\"").append(c.versionCode).append("\"\n");
        x.append("    android:versionName=\"").append(esc(c.versionName)).append("\">\n");
        x.append("  <uses-sdk android:minSdkVersion=\"").append(c.minSdk)
                .append("\" android:targetSdkVersion=\"").append(c.targetSdk).append("\" />\n");
        if (c.permissions != null && !c.permissions.trim().isEmpty()) {
            for (String p : c.permissions.split(",")) {
                p = p.trim();
                if (p.isEmpty()) continue;
                if (!p.contains(".")) p = "android.permission." + p;
                x.append("  <uses-permission android:name=\"").append(esc(p)).append("\" />\n");
            }
        }
        x.append("  <application android:label=\"").append(esc(c.appName)).append("\"\n");
        x.append("      android:allowBackup=\"false\" android:largeHeap=\"true\"\n");
        x.append("      android:theme=\"@android:style/Theme.DeviceDefault\">\n");
        if (console) {
            activity(x, RUNNER_CLASS, true);
        } else {
            for (int i = 0; i < activities.size(); i++) activity(x, activities.get(i), i == 0);
        }
        x.append("  </application>\n</manifest>\n");
        return x.toString();
    }

    private static void activity(StringBuilder x, String cls, boolean launcher) {
        x.append("    <activity android:name=\"").append(esc(cls)).append("\"\n");
        x.append("        android:exported=\"").append(launcher ? "true" : "false").append("\"\n");
        x.append("        android:configChanges=\"orientation|screenSize|keyboardHidden|smallestScreenSize|screenLayout|uiMode\"");
        if (launcher) {
            x.append(">\n      <intent-filter>\n");
            x.append("        <action android:name=\"android.intent.action.MAIN\" />\n");
            x.append("        <category android:name=\"android.intent.category.LAUNCHER\" />\n");
            x.append("      </intent-filter>\n    </activity>\n");
        } else {
            x.append(" />\n");
        }
    }

    /**
     * Kullanıcının kendi manifest'ini onarır: uses-sdk yoksa ekler (Android 14+ targetSdk&lt;23
     * uygulamaların kurulumunu reddeder). Uyarıları listeye ekler.
     */
    public static String repairUserManifest(String xml, ProjectConfig c, List<String> notes) {
        Matcher pkg = Pattern.compile("<manifest[^>]*\\spackage\\s*=\\s*\"([^\"]+)\"").matcher(xml);
        if (!pkg.find()) {
            notes.add("Manifest'te package özniteliği yok; proje ayarlarındaki paket adı eklendi.");
            xml = xml.replaceFirst("<manifest", "<manifest package=\"" + esc(c.packageName) + "\"");
        }
        if (!xml.contains("<uses-sdk")) {
            notes.add("Manifest'te <uses-sdk> yok; minSdk=" + c.minSdk + ", targetSdk=" + c.targetSdk + " eklendi.");
            xml = xml.replaceFirst("(<manifest[^>]*>)",
                    "$1\n  <uses-sdk android:minSdkVersion=\"" + c.minSdk
                            + "\" android:targetSdkVersion=\"" + c.targetSdk + "\" />");
        } else {
            Matcher t = Pattern.compile("targetSdkVersion\\s*=\\s*\"(\\d+)\"").matcher(xml);
            if (!t.find()) {
                notes.add("Manifest'te targetSdkVersion yok; Android 14+ kurulumu reddedebilir.");
            } else if (Integer.parseInt(t.group(1)) < 24) {
                notes.add("targetSdkVersion=" + t.group(1) + " çok düşük; yeni Android sürümleri kurulumu reddeder.");
            }
        }
        return xml;
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
              }
