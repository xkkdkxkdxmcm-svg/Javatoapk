package com.javatoapk.ide;

import android.text.Editable;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Java için hafif sözdizimi renklendirici (Editable üzerine ForegroundColorSpan koyar). */
final class JavaHighlighter {
    private JavaHighlighter() {}

    /** Kendi renk aralıklarımızı ayırt etmek için işaretçi sınıf. */
    static final class Mark extends ForegroundColorSpan {
        Mark(int color) {
            super(color);
        }
    }

    private static final int MAX_CHARS = 200_000;

    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
            "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
            "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
            "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
            "volatile", "while", "var", "record", "sealed", "permits", "yield", "true", "false", "null",
            "when", "non-sealed"));

    static void apply(Editable e, Palette p) {
        Mark[] old = e.getSpans(0, e.length(), Mark.class);
        for (Mark m : old) e.removeSpan(m);
        int n = e.length();
        if (n == 0 || n > MAX_CHARS) return;
        char[] c = new char[n];
        e.getChars(0, n, c, 0);

        int i = 0;
        while (i < n) {
            char ch = c[i];
            if (ch == '/' && i + 1 < n && c[i + 1] == '/') {
                int j = i;
                while (j < n && c[j] != '\n') j++;
                span(e, p.comment, i, j);
                i = j;
            } else if (ch == '/' && i + 1 < n && c[i + 1] == '*') {
                int j = i + 2;
                while (j + 1 < n && !(c[j] == '*' && c[j + 1] == '/')) j++;
                j = Math.min(n, j + 2);
                span(e, p.comment, i, j);
                i = j;
            } else if (ch == '"') {
                int j;
                if (i + 2 < n && c[i + 1] == '"' && c[i + 2] == '"') { // metin bloğu
                    j = i + 3;
                    while (j + 2 < n && !(c[j] == '"' && c[j + 1] == '"' && c[j + 2] == '"')) {
                        if (c[j] == '\\') j++;
                        j++;
                    }
                    j = Math.min(n, j + 3);
                } else {
                    j = i + 1;
                    while (j < n && c[j] != '"' && c[j] != '\n') {
                        if (c[j] == '\\') j++;
                        j++;
                    }
                    j = Math.min(n, j + 1);
                }
                span(e, p.string, i, j);
                i = j;
            } else if (ch == '\'') {
                int j = i + 1;
                while (j < n && c[j] != '\'' && c[j] != '\n') {
                    if (c[j] == '\\') j++;
                    j++;
                }
                j = Math.min(n, j + 1);
                span(e, p.string, i, j);
                i = j;
            } else if (ch == '@' && i + 1 < n && Character.isJavaIdentifierStart(c[i + 1])) {
                int j = i + 1;
                while (j < n && (Character.isJavaIdentifierPart(c[j]) || c[j] == '.')) j++;
                span(e, p.annotation, i, j);
                i = j;
            } else if (Character.isDigit(ch)) {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(c[j]) || c[j] == '.' || c[j] == '_')) j++;
                span(e, p.number, i, j);
                i = j;
            } else if (Character.isJavaIdentifierStart(ch)) {
                int j = i + 1;
                while (j < n && Character.isJavaIdentifierPart(c[j])) j++;
                String w = new String(c, i, j - i);
                if (KEYWORDS.contains(w)) {
                    span(e, p.keyword, i, j);
                } else if (Character.isUpperCase(ch) && w.length() > 1 && !isAllUpper(w)) {
                    span(e, p.type, i, j);
                }
                i = j;
            } else {
                i++;
            }
        }
    }

    private static boolean isAllUpper(String w) {
        for (int i = 0; i < w.length(); i++) {
            char ch = w.charAt(i);
            if (Character.isLowerCase(ch)) return false;
        }
        return true;
    }

    private static void span(Editable e, int color, int start, int end) {
        if (end > start) e.setSpan(new Mark(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    }
              
