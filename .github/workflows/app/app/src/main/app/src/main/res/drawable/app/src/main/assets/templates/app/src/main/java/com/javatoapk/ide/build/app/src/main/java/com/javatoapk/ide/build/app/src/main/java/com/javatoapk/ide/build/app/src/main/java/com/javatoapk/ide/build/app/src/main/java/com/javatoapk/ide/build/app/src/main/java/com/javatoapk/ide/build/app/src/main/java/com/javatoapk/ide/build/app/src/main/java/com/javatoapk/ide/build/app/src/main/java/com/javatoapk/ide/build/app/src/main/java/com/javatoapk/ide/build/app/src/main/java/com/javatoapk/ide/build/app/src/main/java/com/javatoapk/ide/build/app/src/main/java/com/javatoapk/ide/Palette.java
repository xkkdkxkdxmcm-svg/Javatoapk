package com.javatoapk.ide;

/** Açık ve koyu tema renkleri. */
final class Palette {
    final boolean dark;
    final int bg, surface, surfaceAlt, text, textDim, accent, onAccent, divider;
    final int gutterBg, gutterText;
    final int keyword, type, string, comment, number, annotation;
    final int error, warning, ok;

    private Palette(boolean dark, int bg, int surface, int surfaceAlt, int text, int textDim, int accent,
                    int onAccent, int divider, int gutterBg, int gutterText, int keyword, int type, int string,
                    int comment, int number, int annotation, int error, int warning, int ok) {
        this.dark = dark;
        this.bg = bg;
        this.surface = surface;
        this.surfaceAlt = surfaceAlt;
        this.text = text;
        this.textDim = textDim;
        this.accent = accent;
        this.onAccent = onAccent;
        this.divider = divider;
        this.gutterBg = gutterBg;
        this.gutterText = gutterText;
        this.keyword = keyword;
        this.type = type;
        this.string = string;
        this.comment = comment;
        this.number = number;
        this.annotation = annotation;
        this.error = error;
        this.warning = warning;
        this.ok = ok;
    }

    static Palette get(boolean dark) {
        if (dark) {
            return new Palette(true, 0xFF14171C, 0xFF1D2128, 0xFF262B33, 0xFFE3E6EA, 0xFF8B94A1,
                    0xFF4C9AFF, 0xFF06121F, 0xFF303640, 0xFF191D23, 0xFF5E6877,
                    0xFFFF7B72, 0xFF79C0FF, 0xFFA5D6A7, 0xFF6E7B8B, 0xFFD2A8FF, 0xFFFFB86C,
                    0xFFFF6B6B, 0xFFFFC857, 0xFF5FD38D);
        }
        return new Palette(false, 0xFFFFFFFF, 0xFFF3F5F8, 0xFFE6EAF0, 0xFF1F2328, 0xFF6A7380,
                0xFF0B63CE, 0xFFFFFFFF, 0xFFD5DAE1, 0xFFF3F5F8, 0xFF8A94A3,
                0xFFC2185B, 0xFF0B5CAD, 0xFF2E7D32, 0xFF7A8594, 0xFF6F42C1, 0xFFB35900,
                0xFFC62828, 0xFFB26A00, 0xFF1B8A4B);
    }
}
