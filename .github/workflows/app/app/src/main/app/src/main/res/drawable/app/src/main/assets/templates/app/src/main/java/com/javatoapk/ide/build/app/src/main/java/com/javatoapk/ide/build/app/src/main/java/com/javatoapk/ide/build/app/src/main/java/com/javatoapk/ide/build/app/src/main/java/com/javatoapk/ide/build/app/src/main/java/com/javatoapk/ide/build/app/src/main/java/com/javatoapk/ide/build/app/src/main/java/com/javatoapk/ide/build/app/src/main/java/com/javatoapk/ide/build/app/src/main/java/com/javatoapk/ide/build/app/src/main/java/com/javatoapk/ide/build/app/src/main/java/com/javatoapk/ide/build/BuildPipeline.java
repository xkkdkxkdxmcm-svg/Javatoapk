package com.javatoapk.ide.build;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cihaz üzerinde tam derleme hattı (internet gerekmez):
 * kaynakları tara → uyumluluk denetimi → manifest üret → ECJ → D8 → APK paketle → imzala.
 * Bu sınıf Android API'si kullanmaz; masaüstü JVM'de de test edilebilir.
 */
public final class BuildPipeline {
    private BuildPipeline() {}

    public static final class Options {
        public File projectDir;
        public File workDir;
        public File androidJar;
        public File signingDir;
        public File outputApk;
        /** RunnerActivity.java.txt içeriği. */
        public String runnerTemplate;
    }

    public static final class Result {
        public boolean success;
        public File apk;
        public final List<Issue> issues = new ArrayList<>();
        public String summary = "";
    }

    /** Yalnızca proje kökünde atlanan klasörler (kullanıcının paket adlarıyla çakışmaması için). */
    private static final Set<String> SKIP_ROOT_DIRS = new HashSet<>(Arrays.asList(
            "build", "out", "bin", "target", "libs", "lib", "node_modules"));

    public static Result run(Options o, BuildListener l) {
        Result r = new Result();
        long t0 = System.currentTimeMillis();
        try {
            execute(o, l, r);
        } catch (Throwable t) {
            add(r, l, Issue.error(null, 0, "Beklenmeyen hata: " + t, t instanceof OutOfMemoryError
                    ? "Bellek yetersiz: başka uygulamaları kapatıp tekrar deneyin." : null));
            l.onLog(stack(t));
        }
        boolean errors = false;
        for (Issue i : r.issues) if (i.severity == Issue.Severity.ERROR) errors = true;
        r.success = !errors && r.apk != null && r.apk.isFile();
        long sec = (System.currentTimeMillis() - t0) / 1000;
        r.summary = r.success ? "Derleme başarılı (" + sec + " sn)" : "Derleme başarısız (" + sec + " sn)";
        l.onStage(r.summary, r.success ? 100 : 0);
        return r;
    }

    private static void execute(Options o, BuildListener l, Result r) throws Exception {
        ProjectConfig cfg = ProjectConfig.load(o.projectDir);
        l.onStage("Proje taranıyor", 3);
        deleteRecursively(o.workDir);
        File classesDir = new File(o.workDir, "classes");
        File dexDir = new File(o.workDir, "dex");
        File genDir = new File(o.workDir, "gen");
        for (File d : new File[]{classesDir, dexDir, genDir}) {
            if (!d.mkdirs()) throw new IOException("Klasör oluşturulamadı: " + d);
        }

        if (!o.androidJar.isFile()) {
            add(r, l, Issue.error(null, 0, "android.jar bulunamadı (araç zinciri kurulmamış).", null));
            return;
        }

        List<File> sources = new ArrayList<>();
        collectSources(o.projectDir, o.projectDir, sources);
        Collections.sort(sources);
        if (sources.isEmpty()) {
            add(r, l, Issue.error(null, 0, "Projede .java dosyası yok.", "Yeni bir Java dosyası oluşturun."));
            return;
        }
        List<File> jars = new ArrayList<>();
        for (String d : new String[]{"libs", "lib"}) {
            File[] fs = new File(o.projectDir, d).listFiles();
            if (fs != null) {
                Arrays.sort(fs);
                for (File f : fs) if (f.isFile() && f.getName().endsWith(".jar")) jars.add(f);
            }
        }
        l.onLog(sources.size() + " kaynak dosyası, " + jars.size() + " JAR bulundu.");
        detectBuildSystem(o.projectDir, r, l);
        if (new File(o.projectDir, "res").isDirectory() || new File(o.projectDir, "src/main/res").isDirectory()) {
            add(r, l, Issue.warning("res/", 0,
                    "res/ klasörü yok sayıldı: cihaz içi derlemede XML kaynakları (aapt2) desteklenmez.",
                    "Arayüzü Java koduyla oluşturun (new LinearLayout(this) ...). Ham dosyalar için assets/ kullanın."));
        }

        // ---- 1) uyumluluk ön denetimi
        l.onStage("Android uyumluluğu denetleniyor", 8);
        for (Issue i : CompatChecker.scan(o.projectDir, sources)) add(r, l, i);
        if (hasErrors(r)) return;

        // ---- 2) giriş noktası ve manifest
        l.onStage("Manifest hazırlanıyor", 12);
        EntryPoints ep = EntryPoints.scan(sources);
        String mode = cfg.mode;
        if (mode.equals("AUTO")) {
            mode = !ep.activities.isEmpty() ? "ACTIVITY" : (!ep.mains.isEmpty() ? "CONSOLE" : "NONE");
        }
        String manifestXml;
        List<File> compileSources = new ArrayList<>(sources);
        File userManifest = findUserManifest(o.projectDir);
        List<String> notes = new ArrayList<>();
        if (userManifest != null) {
            manifestXml = ManifestBuilder.repairUserManifest(
                    new String(Files.readAllBytes(userManifest.toPath()), StandardCharsets.UTF_8), cfg, notes);
            for (String n : notes) add(r, l, Issue.warning(userManifest.getName(), 0, n, null));
            l.onLog("Kullanıcının AndroidManifest.xml dosyası kullanılıyor.");
            if (mode.equals("CONSOLE")) {
                prepareRunner(o, cfg, ep, genDir, compileSources, r, l);
            }
        } else if (mode.equals("ACTIVITY")) {
            List<String> acts = orderedActivities(ep.activities, cfg.mainClass);
            manifestXml = ManifestBuilder.generate(cfg, acts, false);
            l.onLog("Başlatıcı Activity: " + acts.get(0));
        } else if (mode.equals("CONSOLE")) {
            prepareRunner(o, cfg, ep, genDir, compileSources, r, l);
            manifestXml = ManifestBuilder.generate(cfg, Collections.<String>emptyList(), true);
        } else {
            add(r, l, Issue.error(null, 0, "Giriş noktası bulunamadı.",
                    "public static void main(String[] args) içeren bir sınıf yazın veya Activity'den türetin."));
            return;
        }
        if (!ProjectConfig.isValidPackage(cfg.packageName)) {
            add(r, l, Issue.error(null, 0, "Geçersiz paket adı: " + cfg.packageName,
                    "Proje ayarlarında 'com.ornek.uygulama' biçiminde bir paket adı girin."));
            return;
        }
        if (hasErrors(r)) return;
        List<String> xmlWarnings = new ArrayList<>();
        byte[] binaryManifest = BinaryXml.encode(manifestXml, xmlWarnings);
        for (String w : xmlWarnings) add(r, l, Issue.warning("AndroidManifest.xml", 0, w, null));

        // ---- 3) Java derleme (ECJ)
        l.onStage("Java derleniyor (Java " + cfg.javaVersion + ")", 20);
        List<Issue> javac = JavaCompilerStep.compile(o.projectDir, compileSources, jars, o.androidJar,
                classesDir, cfg.javaVersion);
        String genPrefix = o.workDir.getAbsolutePath().replace('\\', '/');
        for (Issue i : javac) {
            // Üretilen çalıştırıcı kaynağının uyarıları kullanıcıyı ilgilendirmez.
            if (i.severity == Issue.Severity.WARNING && i.file != null && i.file.startsWith(genPrefix)) continue;
            add(r, l, i);
        }
        if (hasErrors(r)) return;

        // ---- 4) D8
        l.onStage("D8 ile dex'e çevriliyor", 55);
        List<Issue> d8 = DexStep.run(classesDir, jars, o.androidJar, dexDir, cfg.minSdk);
        for (Issue i : d8) add(r, l, i);
        if (hasErrors(r)) return;
        File[] dexFiles = dexDir.listFiles();
        if (dexFiles == null || dexFiles.length == 0) {
            add(r, l, Issue.error(null, 0, "D8 hiç dex dosyası üretmedi.", null));
            return;
        }
        List<File> dexList = new ArrayList<>(Arrays.asList(dexFiles));
        Collections.sort(dexList);

        // ---- 5) paketle
        l.onStage("APK paketleniyor", 80);
        File assets = firstDir(o.projectDir, "assets", "src/main/assets");
        File resources = firstDir(o.projectDir, "src/main/resources");
        File unsigned = new File(o.workDir, "unsigned.apk");
        ApkBuilder.pack(unsigned, binaryManifest, dexList, assets, resources, jars);

        // ---- 6) imzala
        l.onStage("APK imzalanıyor", 90);
        SigningKeys keys = SigningKeys.loadOrCreate(o.signingDir);
        File outDir = o.outputApk.getParentFile();
        if (outDir != null) outDir.mkdirs();
        String schemes = ApkBuilder.sign(unsigned, o.outputApk, keys, cfg.minSdk);
        l.onLog("İmza şemaları: " + schemes + " — " + o.outputApk.length() / 1024 + " KB");
        r.apk = o.outputApk;
    }

    // ------------------------------------------------------------------ yardımcılar

    private static void prepareRunner(Options o, ProjectConfig cfg, EntryPoints ep, File genDir,
                                      List<File> compileSources, Result r, BuildListener l) throws IOException {
        String main = cfg.mainClass;
        if (main.isEmpty()) {
            if (ep.mains.isEmpty()) {
                add(r, l, Issue.error(null, 0, "main() yöntemi bulunamadı.",
                        "public static void main(String[] args) içeren bir sınıf ekleyin."));
                return;
            }
            main = ep.mains.get(0);
            for (String m : ep.mains) {
                if (m.equals("Main") || m.endsWith(".Main")) {
                    main = m;
                    break;
                }
            }
            if (ep.mains.size() > 1) {
                add(r, l, Issue.info("Birden çok main() bulundu; '" + main + "' çalıştırılacak. "
                        + "Değiştirmek için proje ayarlarında mainClass belirleyin."));
            }
        }
        l.onLog("Çalıştırılacak sınıf: " + main);
        File dir = new File(genDir, "javatoapk/gen");
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("Klasör oluşturulamadı: " + dir);
        File f = new File(dir, "RunnerActivity.java");
        String src = o.runnerTemplate.replace("__MAIN_CLASS__", main);
        Files.write(f.toPath(), src.getBytes(StandardCharsets.UTF_8));
        compileSources.add(f);
    }

    private static List<String> orderedActivities(List<String> acts, String preferred) {
        List<String> out = new ArrayList<>(acts);
        String first = null;
        if (!preferred.isEmpty() && out.contains(preferred)) first = preferred;
        if (first == null) {
            for (String a : out) {
                if (a.equals("MainActivity") || a.endsWith(".MainActivity")) {
                    first = a;
                    break;
                }
            }
        }
        if (first != null) {
            out.remove(first);
            out.add(0, first);
        }
        return out;
    }

    private static File findUserManifest(File root) {
        for (String p : new String[]{"AndroidManifest.xml", "src/main/AndroidManifest.xml"}) {
            File f = new File(root, p);
            if (f.isFile()) return f;
        }
        return null;
    }

    private static File firstDir(File root, String... names) {
        for (String n : names) {
            File f = new File(root, n);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static void collectSources(File root, File dir, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (c.isDirectory()) {
                String n = c.getName();
                if (n.startsWith(".")) continue;
                if (dir.equals(root) && SKIP_ROOT_DIRS.contains(n)) continue;
                if (n.equals("test") && dir.getName().equals("src")) continue; // src/test (JUnit) derlenmez
                collectSources(root, c, out);
            } else if (c.getName().endsWith(".java")) {
                out.add(c);
            }
        }
    }

    private static final Pattern GRADLE_DEP =
            Pattern.compile("(?m)^\\s*(?:implementation|api|compileOnly|runtimeOnly|compile)\\s*\\(?\\s*[\"']([^\"':]+:[^\"':]+:[^\"']+)[\"']");
    private static final Pattern POM_DEP =
            Pattern.compile("(?s)<dependency>\\s*<groupId>([^<]+)</groupId>\\s*<artifactId>([^<]+)</artifactId>");

    private static void detectBuildSystem(File root, Result r, BuildListener l) {
        List<String> deps = new ArrayList<>();
        String kind = null;
        try {
            File pom = new File(root, "pom.xml");
            if (pom.isFile()) {
                kind = "Maven";
                Matcher m = POM_DEP.matcher(new String(Files.readAllBytes(pom.toPath()), StandardCharsets.UTF_8));
                while (m.find()) deps.add(m.group(1).trim() + ":" + m.group(2).trim());
            }
            for (String g : new String[]{"build.gradle", "build.gradle.kts", "app/build.gradle", "app/build.gradle.kts"}) {
                File f = new File(root, g);
                if (f.isFile()) {
                    kind = "Gradle";
                    Matcher m = GRADLE_DEP.matcher(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                    while (m.find()) deps.add(m.group(1));
                }
            }
        } catch (IOException ignored) {
            return;
        }
        if (kind == null) return;
        add(r, l, Issue.info(kind + " projesi algılandı: Java kaynakları klasör yapısından alındı. "
                + "Uzak bağımlılıklar internet olmadan indirilemez."));
        for (String d : deps) {
            add(r, l, Issue.warning(null, 0, "Bağımlılık çözülmedi: " + d,
                    "Bu kütüphanenin .jar dosyasını projenin libs/ klasörüne ekleyin (kaynak kodu aynı projedeyse gerekmez)."));
        }
    }

    private static boolean hasErrors(Result r) {
        for (Issue i : r.issues) if (i.severity == Issue.Severity.ERROR) return true;
        return false;
    }

    private static void add(Result r, BuildListener l, Issue i) {
        r.issues.add(i);
        l.onIssue(i);
    }

    private static String stack(Throwable t) {
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }

    public static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursively(k);
        f.delete();
    }
    }
             
