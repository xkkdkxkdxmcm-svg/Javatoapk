package com.javatoapk.ide;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;

import java.util.ArrayList;

/** Satır numaralı, renklendirmeli, otomatik girintili, geri al/yinele destekli kod editörü. */
final class CodeEditor extends android.widget.EditText {
    interface ChangeListener {
        void onUserEdit();
    }

    private final Paint gutterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Palette palette;
    private int gutterWidth;
    private boolean programmatic;
    private String pendingIndent;
    private int pendingIndentPos;
    private ChangeListener listener;

    private final ArrayList<String> undoStack = new ArrayList<>();
    private final ArrayList<String> redoStack = new ArrayList<>();
    private String lastSnapshot = "";

    private final Runnable highlightTask = new Runnable() {
        @Override
        public void run() {
            if (palette != null) JavaHighlighter.apply(getText(), palette);
        }
    };

    private final Runnable snapshotTask = new Runnable() {
        @Override
        public void run() {
            snapshot();
        }
    };

    CodeEditor(Context ctx, Palette p) {
        super(ctx);
        this.palette = p;
        setTypeface(Typeface.MONOSPACE);
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        setHorizontallyScrolling(true);
        setGravity(Gravity.TOP | Gravity.START);
        setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        setBackgroundColor(0x00000000);
        setLineSpacing(0, 1.1f);
        setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        setScrollbarFadingEnabled(true);
        setVerticalScrollBarEnabled(true);
        applyPalette(p);

        addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (programmatic) return;
                pendingIndent = null;
                if (count == 1 && before == 0 && s.charAt(start) == '\n') {
                    pendingIndent = computeIndent(s, start);
                    pendingIndentPos = start + 1;
                }
            }

            @Override
            public void afterTextChanged(Editable e) {
                if (programmatic) return;
                if (pendingIndent != null && !pendingIndent.isEmpty()) {
                    String ind = pendingIndent;
                    pendingIndent = null;
                    programmatic = true;
                    e.insert(pendingIndentPos, ind);
                    programmatic = false;
                }
                scheduleHighlight(120);
                handler.removeCallbacks(snapshotTask);
                handler.postDelayed(snapshotTask, 600);
                updateGutter();
                if (listener != null) listener.onUserEdit();
            }
        });
        lastSnapshot = "";
    }

    void setChangeListener(ChangeListener l) {
        this.listener = l;
    }

    void applyPalette(Palette p) {
        this.palette = p;
        setTextColor(p.text);
        setHighlightColor(p.dark ? 0x554C9AFF : 0x550B63CE);
        gutterPaint.setColor(p.gutterBg);
        numberPaint.setColor(p.gutterText);
        dividerPaint.setColor(p.divider);
        updateGutter();
        scheduleHighlight(0);
        invalidate();
    }

    /** Dosya içeriğini yükler (geri al geçmişini sıfırlar). */
    void setContent(String text) {
        programmatic = true;
        setText(text);
        programmatic = false;
        undoStack.clear();
        redoStack.clear();
        lastSnapshot = text;
        updateGutter();
        JavaHighlighter.apply(getText(), palette);
        setSelection(0);
        scrollTo(0, 0);
    }

    String content() {
        return getText().toString();
    }

    private void scheduleHighlight(long delay) {
        handler.removeCallbacks(highlightTask);
        handler.postDelayed(highlightTask, delay);
    }

    private void snapshot() {
        String now = getText().toString();
        if (!now.equals(lastSnapshot)) {
            undoStack.add(lastSnapshot);
            if (undoStack.size() > 80) undoStack.remove(0);
            redoStack.clear();
            lastSnapshot = now;
        }
    }

    void undo() {
        snapshot();
        if (undoStack.isEmpty()) return;
        redoStack.add(lastSnapshot);
        restore(undoStack.remove(undoStack.size() - 1));
    }

    void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.add(lastSnapshot);
        restore(redoStack.remove(redoStack.size() - 1));
    }

    private void restore(String text) {
        int sel = Math.min(getSelectionStart(), text.length());
        programmatic = true;
        setText(text);
        programmatic = false;
        lastSnapshot = text;
        setSelection(Math.max(0, sel));
        JavaHighlighter.apply(getText(), palette);
        updateGutter();
        if (listener != null) listener.onUserEdit();
    }

    /** Sembol çubuğundan metin ekler; çift ise imleci ortaya koyar. */
    void insertSymbol(String s) {
        int a = Math.max(0, getSelectionStart());
        int b = Math.max(0, getSelectionEnd());
        int lo = Math.min(a, b), hi = Math.max(a, b);
        Editable e = getText();
        if (s.equals("\t")) s = "    ";
        e.replace(lo, hi, s);
        if (s.length() == 2 && (s.equals("()") || s.equals("{}") || s.equals("[]") || s.equals("\"\"")
                || s.equals("<>"))) {
            setSelection(lo + 1);
        }
    }

    void goToLine(int line) {
        Layout layout = getLayout();
        if (layout == null || line < 1) return;
        int l = Math.min(line, layout.getLineCount()) - 1;
        int off = layout.getLineStart(l);
        requestFocus();
        setSelection(off);
        scrollTo(0, Math.max(0, layout.getLineTop(l) - getHeight() / 3));
    }

    void changeTextSize(float deltaSp) {
        float cur = getTextSize() / getResources().getDisplayMetrics().scaledDensity;
        float next = Math.max(9, Math.min(28, cur + deltaSp));
        setTextSize(TypedValue.COMPLEX_UNIT_SP, next);
        updateGutter();
    }

    private static String computeIndent(CharSequence s, int newlinePos) {
        int ls = newlinePos;
        while (ls > 0 && s.charAt(ls - 1) != '\n') ls--;
        StringBuilder ind = new StringBuilder();
        int k = ls;
        while (k < newlinePos && (s.charAt(k) == ' ' || s.charAt(k) == '\t')) {
            ind.append(s.charAt(k));
            k++;
        }
        int e = newlinePos - 1;
        while (e >= ls && (s.charAt(e) == ' ' || s.charAt(e) == '\t')) e--;
        if (e >= ls && s.charAt(e) == '{') ind.append("    ");
        return ind.toString();
    }

    private void updateGutter() {
        int lines = Math.max(1, getLineCount());
        int digits = Math.max(2, String.valueOf(lines).length());
        numberPaint.setTextSize(getTextSize() * 0.85f);
        numberPaint.setTypeface(Typeface.MONOSPACE);
        float charW = numberPaint.measureText("0");
        float pad = 8 * getResources().getDisplayMetrics().density;
        int w = (int) (charW * digits + pad * 2);
        if (w != gutterWidth) {
            gutterWidth = w;
            setPadding(gutterWidth + (int) pad, (int) pad, (int) pad, (int) pad * 6);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Layout layout = getLayout();
        if (layout == null) return;
        int sx = getScrollX(), sy = getScrollY();
        canvas.drawRect(sx, sy, sx + gutterWidth, sy + getHeight(), gutterPaint);
        canvas.drawRect(sx + gutterWidth - 1, sy, sx + gutterWidth, sy + getHeight(), dividerPaint);
        int first = layout.getLineForVertical(sy);
        int last = layout.getLineForVertical(sy + getHeight());
        numberPaint.setTextAlign(Paint.Align.RIGHT);
        float pad = 8 * getResources().getDisplayMetrics().density;
        int top = getExtendedPaddingTop();
        for (int i = first; i <= last && i < layout.getLineCount(); i++) {
            // Gerçek satır başlarında numara göster (kaydırma yok, sarma yok).
            canvas.drawText(String.valueOf(i + 1), sx + gutterWidth - pad, layout.getLineBaseline(i) + top, numberPaint);
        }
    }
          }
                        
