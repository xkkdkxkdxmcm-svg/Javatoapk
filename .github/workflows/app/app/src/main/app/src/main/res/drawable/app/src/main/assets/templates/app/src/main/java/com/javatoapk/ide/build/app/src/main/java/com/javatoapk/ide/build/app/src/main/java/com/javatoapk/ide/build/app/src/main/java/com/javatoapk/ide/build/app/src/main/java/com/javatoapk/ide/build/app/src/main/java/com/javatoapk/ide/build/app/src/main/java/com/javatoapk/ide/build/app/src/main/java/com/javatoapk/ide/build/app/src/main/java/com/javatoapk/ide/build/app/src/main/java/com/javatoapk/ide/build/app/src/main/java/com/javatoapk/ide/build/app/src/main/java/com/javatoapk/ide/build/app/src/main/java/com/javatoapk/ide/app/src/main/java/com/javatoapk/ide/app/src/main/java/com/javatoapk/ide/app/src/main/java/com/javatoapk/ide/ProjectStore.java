package com.javatoapk.ide;

import com.javatoapk.ide.build.ProjectConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Projeler: filesDir/projects/&lt;ad&gt;/ altında; Maven benzeri src/main/java düzeni kullanılır. */
final class ProjectStore {
    static final int TEMPLATE_CONSOLE = 0;
    static final int TEMPLATE_ACTIVITY = 1;
    static final int TEMPLATE_EMPTY = 2;

    static final class Entry {
        final File file;
        final int depth;

        Entry(File file, int depth) {
            this.file = file;
            this.depth = depth;
        }
    }

    private final File root;

    ProjectStore(File filesDir) {
        this.root = new File(filesDir, "projects");
        if (!root.isDirectory()) root.mkdirs();
    }

    List<File> listProjects() {
        File[] dirs = root.listFiles();
        List<File> out = new ArrayList<>();
        if (dirs != null) {
            for (File d : dirs) if (d.isDirectory()) out.add(d);
        }
        Collections.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return out;
    }

    static boolean isValidName(String n) {
        return n != null && n.matches("[\\p{L}\\p{N}_ .-]{1,48}") && !n.startsWith(".") && !n.trim().isEmpty();
    }

    File createProject(String name, int template) throws IOException {
        if (!isValidName(name)) throw new IOException("Geçersiz proje adı (harf, rakam, boşluk, _ - . kullanın).");
        File dir = new File(root, name.trim());
        if (dir.exists()) throw new IOException("Bu adla bir proje zaten var.");
        ProjectConfig c = new ProjectConfig();
        c.appName = name.trim();
        c.packageName = "com.example." + ProjectConfig.sanitizeSegment(name);
        File src = new File(dir, "src/main/java/" + c.packageName.replace('.', '/'));
        if (!src.mkdirs()) throw new IOException("Klasör oluşturulamadı.");
        new File(dir, "libs").mkdirs();
        if (template == TEMPLATE_CONSOLE) {
            c.mode = "CONSOLE";
            write(new File(src, "Main.java"), consoleTemplate(c.packageName));
        } else if (template == TEMPLATE_ACTIVITY) {
            c.mode = "ACTIVITY";
            c.permissions = "";
            write(new File(src, "MainActivity.java"), activityTemplate(c.packageName));
        } else {
            c.mode = "AUTO";
        }
        c.save(dir);
        return dir;
    }

    File sourceRoot(File project) {
        return new File(project, "src/main/java");
    }

    /** Proje dosya ağacı (build klasörü gizlenir). */
    List<Entry> tree(File project) {
        List<Entry> out = new ArrayList<>();
        walk(project, 0, out, true);
        return out;
    }

    private void walk(File dir, int depth, List<Entry> out, boolean top) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        Arrays.sort(kids, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (File k : kids) {
            if (k.getName().startsWith(".")) continue;
            if (top && k.getName().equals("build")) continue;
            out.add(new Entry(k, depth));
            if (k.isDirectory()) walk(k, depth + 1, out, false);
        }
    }

    static boolean isTextFile(File f) {
        String n = f.getName().toLowerCase();
        String[] ext = {".java", ".txt", ".xml", ".properties", ".md", ".json", ".gradle", ".kts", ".pom",
                ".html", ".css", ".js", ".csv", ".yml", ".yaml", ".kt", ".gitignore", ".cfg", ".ini"};
        for (String e : ext) if (n.endsWith(e)) return true;
        return !n.contains(".");
    }

    static String read(File f) throws IOException {
        if (f.length() > 1024 * 1024) throw new IOException("Dosya çok büyük (en fazla 1 MB düzenlenebilir).");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    static void write(File f, String text) throws IOException {
        File p = f.getParentFile();
        if (p != null && !p.isDirectory() && !p.mkdirs()) throw new IOException("Klasör oluşturulamadı: " + p);
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Yeni dosya oluşturur. ".java" (veya uzantısız) adlar src/main/java altına, paket noktalı
     * ("com.ornek.Sinif") veya yollu ("com/ornek/Sinif") yazılabilir. Diğer uzantılar proje köküne göredir.
     */
    File createFile(File project, String input) throws IOException {
        String in = input.trim().replace('\\', '/');
        if (in.isEmpty() || in.contains("..")) throw new IOException("Geçersiz dosya adı.");
        boolean java = in.endsWith(".java") || !in.substring(in.lastIndexOf('/') + 1).contains(".")
                || in.matches("[\\w.]+");
        File target;
        String className = null;
        String pkg = "";
        if (java) {
            String s = in.endsWith(".java") ? in.substring(0, in.length() - 5) : in;
            if (!s.contains("/")) s = s.replace('.', '/');
            int slash = s.lastIndexOf('/');
            className = s.substring(slash + 1);
            if (!className.matches("[A-Za-z_$][\\w$]*")) throw new IOException("Geçersiz sınıf adı: " + className);
            pkg = slash < 0 ? "" : s.substring(0, slash).replace('/', '.');
            target = new File(sourceRoot(project), s + ".java");
        } else {
            target = new File(project, in);
        }
        if (target.exists()) throw new IOException("Bu dosya zaten var.");
        if (java) {
            StringBuilder sb = new StringBuilder();
            if (!pkg.isEmpty()) sb.append("package ").append(pkg).append(";\n\n");
            sb.append("public class ").append(className).append(" {\n\n}\n");
            write(target, sb.toString());
        } else {
            write(target, "");
        }
        return target;
    }

    static boolean delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        return f.delete();
    }

    static File rename(File f, String newName) throws IOException {
        if (newName.contains("/") || newName.contains("\\") || newName.trim().isEmpty()) {
            throw new IOException("Geçersiz ad.");
        }
        File t = new File(f.getParentFile(), newName.trim());
        if (t.exists()) throw new IOException("Bu ad zaten kullanılıyor.");
        if (!f.renameTo(t)) throw new IOException("Yeniden adlandırılamadı.");
        return t;
    }

    // ------------------------------------------------------------------ içe aktarma

    private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");

    /** .java dosyasını paket bildirimine göre src/main/java altına koyar. */
    File importJava(File project, String fileName, byte[] data) throws IOException {
        String text = new String(data, StandardCharsets.UTF_8);
        Matcher m = PACKAGE.matcher(text);
        String rel = m.find() ? m.group(1).replace('.', '/') + "/" : "";
        File t = new File(sourceRoot(project), rel + safeName(fileName));
        write(t, text);
        return t;
    }

    File importJar(File project, String fileName, byte[] data) throws IOException {
        File t = new File(project, "libs/" + safeName(fileName));
        File p = t.getParentFile();
        if (!p.isDirectory() && !p.mkdirs()) throw new IOException("libs oluşturulamadı.");
        try (FileOutputStream out = new FileOutputStream(t)) {
            out.write(data);
        }
        return t;
    }

    File importAsset(File project, String fileName, byte[] data) throws IOException {
        File t = new File(project, "assets/" + safeName(fileName));
        File p = t.getParentFile();
        if (!p.isDirectory() && !p.mkdirs()) throw new IOException("assets oluşturulamadı.");
        try (FileOutputStream out = new FileOutputStream(t)) {
            out.write(data);
        }
        return t;
    }

    /** ZIP'i yeni bir proje olarak açar (tek üst klasör varsa soyulur). Zip-slip korumalıdır. */
    File importZip(InputStream in, String zipName) throws IOException {
        String base = zipName.replaceAll("(?i)\\.zip$", "");
        if (!isValidName(base)) base = "iceri-aktarilan";
        File dir = new File(root, base);
        int n = 2;
        while (dir.exists()) dir = new File(root, base + "-" + (n++));
        List<String> names = new ArrayList<>();
        List<byte[]> blobs = new ArrayList<>();
        long total = 0;
        try (ZipInputStream zin = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int r;
                while ((r = zin.read(buf)) > 0) {
                    bo.write(buf, 0, r);
                    total += r;
                    if (total > 200L * 1024 * 1024) throw new IOException("ZIP çok büyük.");
                }
                names.add(e.getName().replace('\\', '/'));
                blobs.add(bo.toByteArray());
            }
        }
        String strip = "";
        if (!names.isEmpty()) {
            String first = names.get(0);
            int s = first.indexOf('/');
            if (s > 0) {
                String cand = first.substring(0, s + 1);
                boolean all = true;
                for (String nm : names) if (!nm.startsWith(cand)) { all = false; break; }
                if (all) strip = cand;
            }
        }
        for (int i = 0; i < names.size(); i++) {
            String nm = names.get(i).substring(strip.length());
            if (nm.isEmpty() || nm.startsWith("/") || nm.contains("../") || nm.startsWith("__MACOSX")) continue;
            File t = new File(dir, nm);
            if (!t.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator)) continue;
            write2(t, blobs.get(i));
        }
        if (!dir.isDirectory()) throw new IOException("ZIP boş.");
        if (!new File(dir, ProjectConfig.FILE_NAME).isFile()) {
            ProjectConfig c = ProjectConfig.load(dir); // varsayılanlar: dizin adından
            c.save(dir);
        }
        return dir;
    }

    private static void write2(File t, byte[] data) throws IOException {
        File p = t.getParentFile();
        if (p != null && !p.isDirectory() && !p.mkdirs()) throw new IOException("Klasör oluşturulamadı: " + p);
        try (FileOutputStream out = new FileOutputStream(t)) {
            out.write(data);
        }
    }

    private static String safeName(String n) {
        String s = n.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1);
        return s.isEmpty() ? "dosya" : s;
    }

    // ------------------------------------------------------------------ şablonlar

    private static String consoleTemplate(String pkg) {
        return "package " + pkg + ";\n\n"
                + "import java.util.Scanner;\n\n"
                + "public class Main {\n"
                + "    public static void main(String[] args) {\n"
                + "        System.out.println(\"Merhaba Dünya!\");\n"
                + "        Scanner sc = new Scanner(System.in);\n"
                + "        System.out.print(\"Adınız: \");\n"
                + "        String ad = sc.nextLine();\n"
                + "        System.out.println(\"Merhaba, \" + ad + \"!\");\n"
                + "    }\n"
                + "}\n";
    }

    private static String activityTemplate(String pkg) {
        return "package " + pkg + ";\n\n"
                + "import android.app.Activity;\n"
                + "import android.graphics.Color;\n"
                + "import android.os.Bundle;\n"
                + "import android.view.Gravity;\n"
                + "import android.view.View;\n"
                + "import android.widget.Button;\n"
                + "import android.widget.LinearLayout;\n"
                + "import android.widget.TextView;\n\n"
                + "public class MainActivity extends Activity {\n"
                + "    private int sayac = 0;\n\n"
                + "    @Override\n"
                + "    protected void onCreate(Bundle savedInstanceState) {\n"
                + "        super.onCreate(savedInstanceState);\n"
                + "        LinearLayout kok = new LinearLayout(this);\n"
                + "        kok.setOrientation(LinearLayout.VERTICAL);\n"
                + "        kok.setGravity(Gravity.CENTER);\n"
                + "        kok.setBackgroundColor(Color.WHITE);\n\n"
                + "        final TextView yazi = new TextView(this);\n"
                + "        yazi.setTextSize(32);\n"
                + "        yazi.setTextColor(Color.BLACK);\n"
                + "        yazi.setText(\"Sayaç: 0\");\n\n"
                + "        Button dugme = new Button(this);\n"
                + "        dugme.setText(\"Artır\");\n"
                + "        dugme.setOnClickListener(new View.OnClickListener() {\n"
                + "            @Override\n"
                + "            public void onClick(View v) {\n"
                + "                sayac++;\n"
                + "                yazi.setText(\"Sayaç: \" + sayac);\n"
                + "            }\n"
                + "        });\n\n"
                + "        kok.addView(yazi);\n"
                + "        kok.addView(dugme);\n"
                + "        setContentView(kok);\n"
                + "    }\n"
                + "}\n";
    }
                                                              }
      
