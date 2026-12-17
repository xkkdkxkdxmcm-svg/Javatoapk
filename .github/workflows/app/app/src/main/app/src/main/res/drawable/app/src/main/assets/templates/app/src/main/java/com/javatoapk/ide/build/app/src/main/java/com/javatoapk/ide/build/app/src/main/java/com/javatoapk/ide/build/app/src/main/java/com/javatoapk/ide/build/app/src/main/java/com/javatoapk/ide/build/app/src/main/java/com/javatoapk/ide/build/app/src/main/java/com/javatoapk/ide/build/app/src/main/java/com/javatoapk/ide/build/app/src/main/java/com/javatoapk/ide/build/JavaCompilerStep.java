package com.javatoapk.ide.build;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.eclipse.jdt.core.compiler.CategorizedProblem;
import org.eclipse.jdt.internal.compiler.ClassFile;
import org.eclipse.jdt.internal.compiler.CompilationResult;
import org.eclipse.jdt.internal.compiler.Compiler;
import org.eclipse.jdt.internal.compiler.DefaultErrorHandlingPolicies;
import org.eclipse.jdt.internal.compiler.ICompilerRequestor;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFileReader;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFormatException;
import org.eclipse.jdt.internal.compiler.env.ICompilationUnit;
import org.eclipse.jdt.internal.compiler.env.INameEnvironment;
import org.eclipse.jdt.internal.compiler.env.NameEnvironmentAnswer;
import org.eclipse.jdt.internal.compiler.impl.CompilerOptions;
import org.eclipse.jdt.internal.compiler.problem.DefaultProblemFactory;

/**
 * Java kaynaklarını Eclipse derleyicisi (ECJ) ile derler.
 *
 * ECJ'nin komut satırı sınıfı (batch.Main) Java 9+ düzeyinde -bootclasspath kabul etmez ve
 * JDK'nın jrt/modules imajını arar; Android'de bu yoktur. Bu yüzden derleyici doğrudan
 * Compiler API'si ile çalıştırılır ve standart kütüphane olarak yalnızca android.jar
 * (+ kullanıcının JAR'ları) sunulur. Böylece Android'de olmayan her API derleme anında
 * "cannot be resolved" hatası olarak yakalanır.
 */
public final class JavaCompilerStep {
    private JavaCompilerStep() {}

    /** @return derleme sorunları; en az bir ERROR varsa derleme başarısızdır. */
    public static List<Issue> compile(final File projectRoot, List<File> sources, List<File> jars,
                                      File androidJar, final File outDir, int javaLevel) {
        final List<Issue> issues = new ArrayList<>();
        JarNameEnvironment env = null;
        try {
            List<File> libs = new ArrayList<>();
            libs.add(androidJar);
            libs.addAll(jars);
            env = new JarNameEnvironment(libs);

            String lvl = javaLevel <= 8 ? "1.8" : String.valueOf(javaLevel);
            Map<String, String> m = new CompilerOptions().getMap();
            m.put(CompilerOptions.OPTION_Compliance, lvl);
            m.put(CompilerOptions.OPTION_Source, lvl);
            m.put(CompilerOptions.OPTION_TargetPlatform, lvl);
            m.put(CompilerOptions.OPTION_LineNumberAttribute, CompilerOptions.GENERATE);
            m.put(CompilerOptions.OPTION_SourceFileAttribute, CompilerOptions.GENERATE);
            m.put(CompilerOptions.OPTION_LocalVariableAttribute, CompilerOptions.GENERATE);
            m.put(CompilerOptions.OPTION_Encoding, "UTF-8");
            CompilerOptions options = new CompilerOptions(m);

            List<ICompilationUnit> units = new ArrayList<>();
            for (File f : sources) {
                if (f.getName().equals("module-info.java")) continue;
                char[] text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).toCharArray();
                units.add(new org.eclipse.jdt.internal.compiler.batch.CompilationUnit(
                        text, f.getAbsolutePath(), "UTF-8"));
            }

            ICompilerRequestor requestor = new ICompilerRequestor() {
                @Override
                public void acceptResult(CompilationResult result) {
                    CategorizedProblem[] problems = result.getAllProblems();
                    if (problems != null) {
                        for (CategorizedProblem p : problems) {
                            if (p == null || p.getMessage() == null) continue;
                            String file = p.getOriginatingFileName() == null ? null
                                    : CompatChecker.relative(projectRoot, new File(new String(p.getOriginatingFileName())));
                            Issue i = p.isError()
                                    ? Issue.error(file, p.getSourceLineNumber(), p.getMessage(), null)
                                    : Issue.warning(file, p.getSourceLineNumber(), p.getMessage(), null);
                            issues.add(CompatChecker.enrich(i));
                        }
                    }
                    if (result.hasErrors()) return;
                    for (ClassFile cf : result.getClassFiles()) {
                        try {
                            String rel = new String(cf.fileName()).replace('\\', '/') + ".class";
                            File out = new File(outDir, rel);
                            File parent = out.getParentFile();
                            if (parent != null) parent.mkdirs();
                            Files.write(out.toPath(), cf.getBytes());
                        } catch (IOException e) {
                            issues.add(Issue.error(null, 0, "Sınıf dosyası yazılamadı: " + e.getMessage(), null));
                        }
                    }
                }
            };

            Compiler compiler = new Compiler(env,
                    DefaultErrorHandlingPolicies.proceedWithAllProblems(),
                    options, requestor,
                    new DefaultProblemFactory(Locale.ENGLISH));
            compiler.compile(units.toArray(new ICompilationUnit[0]));
        } catch (Throwable t) {
            issues.add(Issue.error(null, 0, "Derleyici çöktü: " + t,
                    t instanceof OutOfMemoryError
                            ? "Bellek yetersiz: daha az dosya/JAR ile deneyin veya diğer uygulamaları kapatın." : null));
        } finally {
            if (env != null) env.cleanup();
        }
        return issues;
    }

    /**
     * Yalnızca verilen JAR'lardan tür arayan ad ortamı. JDK'nın kendi sınıfları bilerek
     * kullanılmaz: derleme, Android'in android.jar'ına karşı yapılır.
     */
    static final class JarNameEnvironment implements INameEnvironment {
        private final List<ZipFile> zips = new ArrayList<>();
        private final Map<String, ZipFile> classIndex = new HashMap<>();
        private final Set<String> packages = new HashSet<>();
        /** android.jar'da bulunmayan, ama ECJ'nin invokedynamic üretirken adına ihtiyaç duyduğu sınıflar. */
        private final Map<String, byte[]> synthetic = new HashMap<>();

        private static final String[] BOOTSTRAP_STUBS = {
                "java/lang/invoke/LambdaMetafactory",
                "java/lang/invoke/StringConcatFactory",
                "java/lang/invoke/ConstantBootstraps",
                "java/lang/invoke/SerializedLambda",
                "java/lang/runtime/ObjectMethods",
                "java/lang/runtime/SwitchBootstraps",
        };

        JarNameEnvironment(List<File> jars) throws IOException {
            for (File jar : jars) {
                ZipFile zf = new ZipFile(jar);
                zips.add(zf);
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    String n = en.nextElement().getName();
                    if (!n.endsWith(".class") || n.startsWith("META-INF/")) continue;
                    String type = n.substring(0, n.length() - 6);
                    if (type.endsWith("module-info") || type.endsWith("package-info")) continue;
                    if (!classIndex.containsKey(type)) classIndex.put(type, zf);
                    int slash = type.lastIndexOf('/');
                    while (slash > 0) {
                        String pkg = type.substring(0, slash);
                        if (!packages.add(pkg)) break;
                        slash = pkg.lastIndexOf('/');
                    }
                }
            }
            // Lambda, string birleştirme, record ve switch kalıpları için gereken önyükleme sınıfları:
            // ECJ yalnızca bu türlerin var olmasını ister; gövdeleri D8 tarafından indirgenir (desugar).
            for (String name : BOOTSTRAP_STUBS) {
                if (classIndex.containsKey(name)) continue;
                synthetic.put(name, emptyClass(name));
                int slash = name.lastIndexOf('/');
                String pkg = name.substring(0, slash);
                while (pkg.length() > 0 && packages.add(pkg)) {
                    int k = pkg.lastIndexOf('/');
                    if (k < 0) break;
                    pkg = pkg.substring(0, k);
                }
            }
        }

        /** Gövdesiz, public final bir sınıf dosyası üretir (sürüm 52). */
        private static byte[] emptyClass(String internalName) {
            try {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                java.io.DataOutputStream o = new java.io.DataOutputStream(bo);
                o.writeInt(0xCAFEBABE);
                o.writeShort(0);
                o.writeShort(52);
                o.writeShort(5);                 // sabit havuzu: 4 kayıt
                o.writeByte(1); o.writeUTF(internalName);          // #1 Utf8
                o.writeByte(7); o.writeShort(1);                   // #2 Class
                o.writeByte(1); o.writeUTF("java/lang/Object");    // #3 Utf8
                o.writeByte(7); o.writeShort(3);                   // #4 Class
                o.writeShort(0x0001 | 0x0010 | 0x0020);            // public final super
                o.writeShort(2);                 // this
                o.writeShort(4);                 // super
                o.writeShort(0);                 // arayüz
                o.writeShort(0);                 // alan
                o.writeShort(0);                 // yöntem
                o.writeShort(0);                 // öznitelik
                o.flush();
                return bo.toByteArray();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public NameEnvironmentAnswer findType(char[][] compoundTypeName) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < compoundTypeName.length; i++) {
                if (i > 0) sb.append('/');
                sb.append(compoundTypeName[i]);
            }
            return find(sb.toString());
        }

        @Override
        public NameEnvironmentAnswer findType(char[] typeName, char[][] packageName) {
            StringBuilder sb = new StringBuilder();
            if (packageName != null) {
                for (char[] p : packageName) sb.append(p).append('/');
            }
            sb.append(typeName);
            return find(sb.toString());
        }

        private NameEnvironmentAnswer find(String internalName) {
            byte[] fake = synthetic.get(internalName);
            if (fake != null) {
                try {
                    return new NameEnvironmentAnswer(
                            new ClassFileReader(fake, (internalName + ".class").toCharArray(), true), null);
                } catch (ClassFormatException ex) {
                    return null;
                }
            }
            ZipFile zf = classIndex.get(internalName);
            if (zf == null) return null;
            ZipEntry e = zf.getEntry(internalName + ".class");
            if (e == null) return null;
            try (InputStream in = zf.getInputStream(e)) {
                byte[] buf = readAll(in);
                ClassFileReader reader = new ClassFileReader(buf, (internalName + ".class").toCharArray(), true);
                return new NameEnvironmentAnswer(reader, null);
            } catch (IOException | ClassFormatException ex) {
                return null;
            }
        }

        @Override
        public boolean isPackage(char[][] parentPackageName, char[] packageName) {
            StringBuilder sb = new StringBuilder();
            if (parentPackageName != null) {
                for (char[] p : parentPackageName) sb.append(p).append('/');
            }
            sb.append(packageName);
            return packages.contains(sb.toString());
        }

        @Override
        public void cleanup() {
            for (ZipFile z : zips) {
                try {
                    z.close();
                } catch (IOException ignored) {
                    // kapatma hatası önemsiz
                }
            }
            zips.clear();
        }

        private static byte[] readAll(InputStream in) throws IOException {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(8192);
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return bo.toByteArray();
        }
    }
                                                                           }
                  
