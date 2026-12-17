package com.javatoapk.ide.build;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Kaynak kodlardan Activity alt sınıflarını ve main() giriş noktalarını bulur. */
public final class EntryPoints {
    public final List<String> activities = new ArrayList<>();
    public final List<String> mains = new ArrayList<>();

    private static final Set<String> ACTIVITY_BASES = new HashSet<>(Arrays.asList(
            "Activity", "ListActivity", "TabActivity", "PreferenceActivity", "ExpandableListActivity",
            "FragmentActivity", "AppCompatActivity", "ComponentActivity", "NativeActivity"));

    private static final Pattern COMMENTS = Pattern.compile("(?s)/\\*.*?\\*/|//[^\\n]*");
    private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");
    private static final Pattern TOP_CLASS = Pattern.compile(
            "(?m)^(?:(?:public|final|abstract|sealed|non-sealed|strictfp)\\s+)*(?:class|enum|interface|record)\\s+(\\w+)([^{]*)\\{?");
    private static final Pattern EXTENDS = Pattern.compile("\\bextends\\s+([\\w.]+)");
    private static final Pattern MAIN = Pattern.compile(
            "\\bvoid\\s+main\\s*\\(\\s*(?:final\\s+)?"
                    + "(?:String\\s*(?:\\[\\s*\\]\\s*\\w+|\\.\\.\\.\\s*\\w+|\\w+\\s*\\[\\s*\\])\\s*)?\\)");

    public static EntryPoints scan(List<File> sources) {
        EntryPoints ep = new EntryPoints();
        for (File f : sources) {
            if (f.getName().equals("module-info.java") || f.getName().equals("package-info.java")) continue;
            String text;
            try {
                text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                continue;
            }
            text = COMMENTS.matcher(text).replaceAll(" ");
            Matcher pm = PACKAGE.matcher(text);
            String pkg = pm.find() ? pm.group(1) : "";
            String prefix = pkg.isEmpty() ? "" : pkg + ".";

            List<int[]> classPos = new ArrayList<>();
            List<String> classNames = new ArrayList<>();
            Matcher cm = TOP_CLASS.matcher(text);
            while (cm.find()) {
                String name = cm.group(1);
                classPos.add(new int[]{cm.start()});
                classNames.add(name);
                Matcher em = EXTENDS.matcher(cm.group(2));
                if (em.find()) {
                    String sup = em.group(1);
                    String simple = sup.substring(sup.lastIndexOf('.') + 1);
                    if (ACTIVITY_BASES.contains(simple)) ep.activities.add(prefix + name);
                }
            }
            Matcher mm = MAIN.matcher(text);
            if (mm.find()) {
                String owner = null;
                for (int i = 0; i < classPos.size(); i++) {
                    if (classPos.get(i)[0] < mm.start()) owner = classNames.get(i);
                }
                if (owner == null) { // Java 25 "kompakt kaynak dosyası": sınıf adı dosya adıdır
                    owner = f.getName().replaceAll("\\.java$", "");
                }
                String fq = prefix + owner;
                if (!ep.mains.contains(fq)) ep.mains.add(fq);
            }
        }
        return ep;
    }
}
