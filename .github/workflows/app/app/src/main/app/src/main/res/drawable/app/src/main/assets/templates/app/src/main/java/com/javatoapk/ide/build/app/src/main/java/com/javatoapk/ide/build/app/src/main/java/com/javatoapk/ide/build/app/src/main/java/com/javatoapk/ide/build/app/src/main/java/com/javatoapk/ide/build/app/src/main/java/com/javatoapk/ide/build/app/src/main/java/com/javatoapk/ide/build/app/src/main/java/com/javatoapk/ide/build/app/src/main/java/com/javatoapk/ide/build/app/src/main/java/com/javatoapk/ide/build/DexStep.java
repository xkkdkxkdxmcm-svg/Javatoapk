package com.javatoapk.ide.build;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.Diagnostic;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.OutputMode;

/**
 * .class dosyalarını ve JAR'ları D8 ile Dalvik bayt koduna (classes.dex) çevirir.
 * D8 aynı zamanda lambda, metot referansı, try-with-resources, record vb. dil özelliklerini
 * ve Java 8+ kütüphane çağrılarını hedef API düzeyine göre indirger (desugar).
 */
public final class DexStep {
    private DexStep() {}

    public static List<Issue> run(File classesDir, List<File> jars, File androidJar,
                                  File dexOutDir, int minApi) {
        final List<Issue> issues = new ArrayList<>();
        try {
            if (!dexOutDir.isDirectory() && !dexOutDir.mkdirs()) {
                throw new IOException("Klasör oluşturulamadı: " + dexOutDir);
            }
            final List<Path> inputs = new ArrayList<>();
            if (classesDir.isDirectory()) {
                Files.walkFileTree(classesDir.toPath(), new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (file.toString().endsWith(".class")) inputs.add(file);
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            for (File j : jars) inputs.add(j.toPath());
            if (inputs.isEmpty()) {
                issues.add(Issue.error(null, 0, "Dex'e çevrilecek sınıf bulunamadı.", null));
                return issues;
            }

            DiagnosticsHandler handler = new DiagnosticsHandler() {
                @Override
                public void error(Diagnostic d) {
                    String m = d.getDiagnosticMessage();
                    issues.add(Issue.error(null, 0, "D8: " + m, CompatChecker.d8Hint(m)));
                }

                @Override
                public void warning(Diagnostic d) {
                    String m = d.getDiagnosticMessage();
                    // Tipik gürültü: "Missing class ... (referenced from ...)" kütüphane uyarıları
                    issues.add(Issue.warning(null, 0, "D8: " + m, CompatChecker.d8Hint(m)));
                }

                @Override
                public void info(Diagnostic d) {
                    // bilgi mesajları yok sayılır
                }
            };

            D8Command.Builder b = D8Command.builder(handler);
            b.addProgramFiles(inputs);
            b.addLibraryFiles(androidJar.toPath());
            b.setMinApiLevel(minApi);
            b.setMode(CompilationMode.DEBUG);
            b.setOutput(dexOutDir.toPath(), OutputMode.DexIndexed);
            D8.run(b.build());
        } catch (Throwable t) {
            boolean has = false;
            for (Issue i : issues) if (i.severity == Issue.Severity.ERROR) has = true;
            if (!has) {
                String m = String.valueOf(t.getMessage() != null ? t.getMessage() : t);
                if (t instanceof OutOfMemoryError) m = "Bellek yetersiz (D8).";
                issues.add(Issue.error(null, 0, "D8 başarısız: " + m, CompatChecker.d8Hint(m)));
            }
        }
        return issues;
    }
        }
