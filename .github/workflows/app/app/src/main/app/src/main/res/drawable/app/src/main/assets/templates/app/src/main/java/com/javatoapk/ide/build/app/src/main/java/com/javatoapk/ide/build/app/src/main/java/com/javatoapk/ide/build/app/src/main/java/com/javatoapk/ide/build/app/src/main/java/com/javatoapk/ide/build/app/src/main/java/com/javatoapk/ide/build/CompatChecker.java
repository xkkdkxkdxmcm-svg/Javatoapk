package com.javatoapk.ide.build;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android'de bulunmayan Java API'lerini ve uyumsuz kod kalıplarını tespit eder.
 * Gerçek tür denetimini ECJ, android.jar'a karşı derleyerek zaten yapar; bu sınıf
 * (1) derlemeden önce hızlı ve anlaşılır uyarılar verir,
 * (2) derleyici hatalarına Android'e özgü ipuçları ekler.
 */
public final class CompatChecker {
    private CompatChecker() {}

    private static final String[][] UNSUPPORTED = {
            {"java.awt.", "AWT Android'de yoktur. Arayüz için android.view / android.widget kullanın."},
            {"javax.swing.", "Swing Android'de yoktur. Arayüz için android.view / android.widget kullanın."},
            {"java.applet.", "Applet API'si Android'de yoktur."},
            {"javafx.", "JavaFX Android'de yoktur. Arayüz için android.view / android.widget kullanın."},
            {"javax.imageio.", "ImageIO Android'de yoktur. android.graphics.BitmapFactory kullanın."},
            {"java.rmi.", "RMI Android'de yoktur."},
            {"javax.rmi.", "RMI Android'de yoktur."},
            {"javax.script.", "Script engine API'si Android'de yoktur."},
            {"javax.management.", "JMX Android'de yoktur."},
            {"java.lang.management.", "Management API'si Android'de yoktur."},
            {"javax.naming.", "JNDI Android'de yoktur."},
            {"javax.print.", "Yazdırma API'si Android'de yoktur (android.print kullanın)."},
            {"javax.sound.", "javax.sound Android'de yoktur (android.media kullanın)."},
            {"java.net.http.", "java.net.http.HttpClient Android'de yoktur. HttpURLConnection kullanın."},
            {"javax.tools.", "Derleyici API'si Android'de yoktur."},
            {"javax.lang.model.", "Annotation processing API'si Android'de yoktur."},
            {"javax.annotation.processing.", "Annotation processing API'si Android'de yoktur."},
            {"java.lang.instrument.", "Instrumentation API'si Android'de yoktur."},
            {"java.lang.foreign.", "Foreign Function & Memory API'si Android'de yoktur."},
            {"jdk.", "jdk.* dahili/ek modülleri Android'de yoktur."},
            {"sun.", "sun.* dahili sınıfları Android'de yoktur."},
            {"com.sun.", "com.sun.* dahili sınıfları Android'de yoktur."},
            {"javax.xml.bind.", "JAXB Android'de yoktur; bir JSON/XML kütüphanesi (JAR) ekleyin."},
            {"java.sql.", null}, // aşağıda ayrıca ele alınır
    };

    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(?:static\\s+)?([\\w.]+)");

    public static List<Issue> scan(File projectRoot, List<File> sources) {
        List<Issue> issues = new ArrayList<>();
        for (File f : sources) {
            String rel = relative(projectRoot, f);
            if (f.getName().equals("module-info.java")) {
                issues.add(Issue.warning(rel, 1, "module-info.java Android'de kullanılmaz; yok sayıldı.",
                        "Modül bildirimini silebilirsiniz."));
                continue;
            }
            List<String> lines;
            try {
                lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                continue;
            }
            boolean inBlockComment = false;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String t = line.trim();
                if (inBlockComment) {
                    if (t.contains("*/")) inBlockComment = false;
                    continue;
                }
                if (t.startsWith("/*") && !t.contains("*/")) {
                    inBlockComment = true;
                    continue;
                }
                Matcher m = IMPORT.matcher(line);
                if (!m.find()) continue;
                String imp = m.group(1);
                for (String[] rule : UNSUPPORTED) {
                    if (rule[1] != null && (imp + ".").startsWith(rule[0])) {
                        issues.add(Issue.error(rel, i + 1, imp + " Android'de desteklenmiyor.", rule[1]));
                        break;
                    }
                }
                if (imp.startsWith("java.sql.") && !imp.startsWith("java.sql.Timestamp")
                        && !imp.startsWith("java.sql.Date") && !imp.startsWith("java.sql.Time")) {
                    issues.add(Issue.warning(rel, i + 1,
                            imp + ": JDBC arayüzleri Android'de kısmen vardır, sürücü yoktur.",
                            "SQLite için android.database.sqlite kullanın."));
                }
            }
        }
        return issues;
    }

    /** ECJ hata iletilerine Android'e özgü bir ipucu ekler. */
    public static Issue enrich(Issue i) {
        if (i.severity != Issue.Severity.ERROR || i.hint != null) return i;
        String m = i.message;
        String hint = null;
        if (m.contains("cannot be resolved") || m.contains("is undefined for the type")
                || m.contains("is not visible")) {
            if (m.contains("java.awt") || m.contains("javax.swing") || m.contains("javax.imageio")) {
                hint = "AWT/Swing Android'de yok; android.widget/android.view kullanın.";
            } else if (m.startsWith("The import ")) {
                hint = "Paket Android'de yoksa harici bir JAR ekleyin: dosyayı projenin libs/ klasörüne koyun.";
            } else if (m.contains("is undefined for the type")) {
                hint = "Bu yöntem, seçilen Android API düzeyinde (android.jar) bulunmuyor olabilir; "
                        + "Java sürümü yeni ise ilgili API Android'e henüz gelmemiş olabilir.";
            }
        } else if (m.contains("Syntax error") && m.contains("var")) {
            hint = "'var' için Java 10+ seçin (Proje ayarları → Java sürümü).";
        } else if (m.contains("Syntax error") && (m.contains("->") || m.contains("::"))) {
            hint = "Lambda ve metot referansları Java 8+ gerektirir.";
        } else if (m.contains("preview")) {
            hint = "Önizleme (preview) özellikleri desteklenmez.";
        }
        return hint == null ? i : new Issue(i.severity, i.file, i.line, i.message, hint);
    }

    /** D8 hatası iletisine ipucu ekler. */
    public static String d8Hint(String message) {
        String m = message.toLowerCase();
        if (m.contains("class file version") || m.contains("unsupported class file")
                || m.contains("major version")) {
            return "D8 bu Java sınıf dosyası sürümünü okuyamıyor. Proje ayarlarında Java sürümünü düşürün (ör. 17).";
        }
        if (m.contains("invoke-customs are only supported")) {
            return "Bu dil özelliği minSdk ≥ 26 gerektirir; minSdk değerini artırın.";
        }
        if (m.contains("defined multiple times") || m.contains("duplicate")) {
            return "Aynı sınıf birden çok yerde var (kaynak + JAR veya iki JAR). Birini kaldırın.";
        }
        if (m.contains("missing class") || m.contains("cannot be found")) {
            return "Eksik sınıf: ilgili bağımlılığın JAR'ını libs/ klasörüne ekleyin.";
        }
        return null;
    }

    static String relative(File root, File f) {
        String r = root.getAbsolutePath();
        String p = f.getAbsolutePath();
        if (p.startsWith(r)) {
            p = p.substring(r.length());
            while (p.startsWith("/") || p.startsWith("\\")) p = p.substring(1);
        }
        return p.replace('\\', '/');
    }
                        }
