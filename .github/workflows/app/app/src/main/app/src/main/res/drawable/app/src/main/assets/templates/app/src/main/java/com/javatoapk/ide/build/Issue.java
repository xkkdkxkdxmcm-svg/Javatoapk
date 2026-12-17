package com.javatoapk.ide.build;

/** Derleme sırasında bulunan hata / uyarı / bilgi kaydı. */
public final class Issue {
    public enum Severity { ERROR, WARNING, INFO }

    public final Severity severity;
    /** Proje köküne göre göreli yol (yoksa null). */
    public final String file;
    /** 1 tabanlı satır numarası (yoksa 0). */
    public final int line;
    public final String message;
    /** Kullanıcıya yol gösteren ek ipucu (yoksa null). */
    public final String hint;

    public Issue(Severity severity, String file, int line, String message, String hint) {
        this.severity = severity;
        this.file = file;
        this.line = line;
        this.message = message;
        this.hint = hint;
    }

    public static Issue error(String file, int line, String message, String hint) {
        return new Issue(Severity.ERROR, file, line, message, hint);
    }

    public static Issue warning(String file, int line, String message, String hint) {
        return new Issue(Severity.WARNING, file, line, message, hint);
    }

    public static Issue info(String message) {
        return new Issue(Severity.INFO, null, 0, message, null);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(severity == Severity.ERROR ? "HATA" : severity == Severity.WARNING ? "UYARI" : "BİLGİ");
        if (file != null) {
            sb.append(' ').append(file);
            if (line > 0) sb.append(':').append(line);
        }
        sb.append(" - ").append(message);
        if (hint != null) sb.append("\n    ipucu: ").append(hint);
        return sb.toString();
    }
}
