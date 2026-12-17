package com.javatoapk.ide;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.database.Cursor;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.javatoapk.ide.build.BuildListener;
import com.javatoapk.ide.build.BuildPipeline;
import com.javatoapk.ide.build.Issue;
import com.javatoapk.ide.build.ProjectConfig;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** JavaToAPK ana ekranı: proje/dosya yöneticisi, kod editörü, derleme paneli. */
public class MainActivity extends Activity {
    private static final int REQ_IMPORT = 11;
    private static final int REQ_EXPORT = 12;
    private static final String APK_MIME = "application/vnd.android.package-archive";

    private SharedPreferences prefs;
    private Palette pal;
    private ProjectStore store;
    private File project;
    private File currentFile;
    private File lastApk;
    private boolean dirty;
    private volatile boolean building;
    private boolean toolchainBusy;

    private CodeEditor editor;
    private TextView projectTitle, fileTitle, statusText, logView, apkInfo;
    private ProgressBar progress;
    private ListView fileList, problemList;
    private LinearLayout sidePanel, bottomPanel, apkBar;
    private ScrollView logScroll;
    private Button buildBtn, tabProblems, tabLog;
    private BaseAdapter fileAdapter, problemAdapter;
    private List<ProjectStore.Entry> entries = new ArrayList<>();
    private final List<Issue> issues = new ArrayList<>();
    private final StringBuilder log = new StringBuilder();

    // ------------------------------------------------------------------ yaşam döngüsü

    @Override
    protected void onCreate(Bundle b) {
        prefs = getSharedPreferences("ide", MODE_PRIVATE);
        boolean dark = prefs.getBoolean("dark", true);
        setTheme(dark ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        super.onCreate(b);
        pal = Palette.get(dark);
        store = new ProjectStore(getFilesDir());
        styleSystemBars();
        buildUi();

        List<File> ps = store.listProjects();
        if (ps.isEmpty()) {
            try {
                store.createProject("Merhaba", ProjectStore.TEMPLATE_CONSOLE);
            } catch (IOException e) {
                toast(e.getMessage());
            }
            ps = store.listProjects();
        }
        File open = null;
        String last = prefs.getString("project", null);
        for (File p : ps) if (p.getName().equals(last)) open = p;
        if (open == null && !ps.isEmpty()) open = ps.get(0);
        if (open != null) openProject(open);
        ensureToolchain(null);
    }

    @Override
    protected void onPause() {
        saveCurrent();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (sidePanel.getVisibility() == View.VISIBLE) {
            sidePanel.setVisibility(View.GONE);
        } else if (bottomPanel.getVisibility() == View.VISIBLE) {
            bottomPanel.setVisibility(View.GONE);
        } else {
            saveCurrent();
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------------ arayüz

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void styleSystemBars() {
        getWindow().setStatusBarColor(pal.surface);
        getWindow().setNavigationBarColor(pal.bg);
        if (!pal.dark) {
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    private Button button(String label, boolean primary, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTextColor(primary ? pal.onAccent : pal.text);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        g.setColor(primary ? pal.accent : pal.surfaceAlt);
        b.setBackground(g);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight, int l, int t, int r, int bt) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(l, t, r, bt);
        return p;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pal.bg);

        // --- üst çubuk
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(pal.surface);
        top.setPadding(dp(8), dp(6), dp(8), dp(6));

        top.addView(button("☰", false, v -> togglePanel()), lp(-2, -2, 0, 0, 0, dp(8), 0));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        projectTitle = new TextView(this);
        projectTitle.setTextColor(pal.text);
        projectTitle.setTypeface(Typeface.DEFAULT_BOLD);
        projectTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        projectTitle.setSingleLine(true);
        fileTitle = new TextView(this);
        fileTitle.setTextColor(pal.textDim);
        fileTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        fileTitle.setSingleLine(true);
        titles.addView(projectTitle);
        titles.addView(fileTitle);
        top.addView(titles, lp(0, -2, 1f, 0, 0, 0, 0));
        top.addView(button("↶", false, v -> editor.undo()), lp(-2, -2, 0, dp(4), 0, 0, 0));
        top.addView(button("↷", false, v -> editor.redo()), lp(-2, -2, 0, dp(4), 0, 0, 0));
        buildBtn = button("▶ Derle", true, v -> startBuild());
        top.addView(buildBtn, lp(-2, -2, 0, dp(8), 0, 0, 0));
        final Button more = button("⋮", false, null);
        more.setOnClickListener(v -> showMenu(more));
        top.addView(more, lp(-2, -2, 0, dp(4), 0, 0, 0));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        // --- ilerleme
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(4)));
        statusText = new TextView(this);
        statusText.setTextColor(pal.textDim);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusText.setPadding(dp(10), dp(2), dp(10), dp(2));
        statusText.setSingleLine(true);
        statusText.setText("Hazır");
        root.addView(statusText, new LinearLayout.LayoutParams(-1, -2));

        // --- orta alan: editör + sembol çubuğu, üstte yan panel
        FrameLayout middle = new FrameLayout(this);
        LinearLayout editorCol = new LinearLayout(this);
        editorCol.setOrientation(LinearLayout.VERTICAL);
        editor = new CodeEditor(this, pal);
        editor.setChangeListener(() -> {
            if (!dirty) {
                dirty = true;
                updateTitles();
            }
        });
        editorCol.addView(editor, new LinearLayout.LayoutParams(-1, 0, 1f));
        editorCol.addView(symbolBar(), new LinearLayout.LayoutParams(-1, -2));
        middle.addView(editorCol, new FrameLayout.LayoutParams(-1, -1));

        sidePanel = new LinearLayout(this);
        sidePanel.setOrientation(LinearLayout.VERTICAL);
        sidePanel.setBackgroundColor(pal.surface);
        sidePanel.setVisibility(View.GONE);
        sidePanel.setClickable(true);
        LinearLayout sideHead = new LinearLayout(this);
        sideHead.setOrientation(LinearLayout.HORIZONTAL);
        sideHead.setPadding(dp(8), dp(8), dp(8), dp(8));
        sideHead.addView(button("+ Dosya", false, v -> newFileDialog()), lp(0, -2, 1f, 0, 0, dp(4), 0));
        sideHead.addView(button("⇪ Yükle", false, v -> pickFiles()), lp(0, -2, 1f, dp(4), 0, 0, 0));
        sidePanel.addView(sideHead);
        fileList = new ListView(this);
        fileList.setDividerHeight(0);
        fileAdapter = new BaseAdapter() {
            @Override public int getCount() { return entries.size(); }
            @Override public Object getItem(int i) { return entries.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) {
                TextView t = cv instanceof TextView ? (TextView) cv : new TextView(MainActivity.this);
                ProjectStore.Entry e = entries.get(i);
                t.setText((e.file.isDirectory() ? "📁 " : "📄 ") + e.file.getName());
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                t.setSingleLine(true);
                t.setPadding(dp(12 + e.depth * 14), dp(9), dp(8), dp(9));
                boolean cur = e.file.equals(currentFile);
                t.setTextColor(cur ? pal.accent : pal.text);
                t.setBackgroundColor(cur ? pal.surfaceAlt : 0);
                return t;
            }
        };
        fileList.setAdapter(fileAdapter);
        fileList.setOnItemClickListener((p, v, i, id) -> {
            File f = entries.get(i).file;
            if (f.isFile()) {
                openFile(f);
                sidePanel.setVisibility(View.GONE);
            }
        });
        fileList.setOnItemLongClickListener((p, v, i, id) -> {
            fileMenu(entries.get(i).file);
            return true;
        });
        sidePanel.addView(fileList, new LinearLayout.LayoutParams(-1, 0, 1f));
        FrameLayout.LayoutParams sideLp = new FrameLayout.LayoutParams(dp(290), -1, Gravity.START);
        middle.addView(sidePanel, sideLp);
        root.addView(middle, new LinearLayout.LayoutParams(-1, 0, 1f));

        // --- APK çubuğu
        apkBar = new LinearLayout(this);
        apkBar.setOrientation(LinearLayout.HORIZONTAL);
        apkBar.setGravity(Gravity.CENTER_VERTICAL);
        apkBar.setBackgroundColor(pal.surface);
        apkBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        apkBar.setVisibility(View.GONE);
        apkInfo = new TextView(this);
        apkInfo.setTextColor(pal.ok);
        apkInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        apkBar.addView(apkInfo, lp(0, -2, 1f, 0, 0, dp(4), 0));
        apkBar.addView(button("Kur", true, v -> installApk()), lp(-2, -2, 0, dp(4), 0, 0, 0));
        apkBar.addView(button("Paylaş", false, v -> shareApk()), lp(-2, -2, 0, dp(4), 0, 0, 0));
        apkBar.addView(button("İndir", false, v -> exportApk()), lp(-2, -2, 0, dp(4), 0, 0, 0));
        root.addView(apkBar, new LinearLayout.LayoutParams(-1, -2));

        // --- alt panel: sorunlar / günlük
        bottomPanel = new LinearLayout(this);
        bottomPanel.setOrientation(LinearLayout.VERTICAL);
        bottomPanel.setBackgroundColor(pal.surface);
        bottomPanel.setVisibility(View.GONE);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(8), dp(6), dp(8), dp(6));
        tabProblems = button("Sorunlar", false, v -> showTab(true));
        tabLog = button("Günlük", false, v -> showTab(false));
        tabs.addView(tabProblems, lp(-2, -2, 0, 0, 0, dp(6), 0));
        tabs.addView(tabLog, lp(-2, -2, 0, 0, 0, dp(6), 0));
        View spacer = new View(this);
        tabs.addView(spacer, lp(0, 1, 1f, 0, 0, 0, 0));
        tabs.addView(button("✕", false, v -> bottomPanel.setVisibility(View.GONE)), lp(-2, -2, 0, 0, 0, 0, 0));
        bottomPanel.addView(tabs);

        problemList = new ListView(this);
        problemList.setDividerHeight(1);
        problemAdapter = new BaseAdapter() {
            @Override public int getCount() { return issues.size(); }
            @Override public Object getItem(int i) { return issues.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) {
                TextView t = cv instanceof TextView ? (TextView) cv : new TextView(MainActivity.this);
                Issue is = issues.get(i);
                String tag = is.severity == Issue.Severity.ERROR ? "✖ " : is.severity == Issue.Severity.WARNING ? "⚠ " : "ℹ ";
                StringBuilder sb = new StringBuilder(tag);
                if (is.file != null) {
                    sb.append(is.file);
                    if (is.line > 0) sb.append(':').append(is.line);
                    sb.append("\n");
                }
                sb.append(is.message);
                if (is.hint != null) sb.append("\n→ ").append(is.hint);
                t.setText(sb.toString());
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                t.setPadding(dp(12), dp(8), dp(12), dp(8));
                t.setTextColor(is.severity == Issue.Severity.ERROR ? pal.error
                        : is.severity == Issue.Severity.WARNING ? pal.warning : pal.text);
                return t;
            }
        };
        problemList.setAdapter(problemAdapter);
        problemList.setOnItemClickListener((p, v, i, id) -> goToIssue(issues.get(i)));
        logScroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        logView.setTextColor(pal.text);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(10), dp(6), dp(10), dp(6));
        logScroll.addView(logView);
        bottomPanel.addView(problemList, new LinearLayout.LayoutParams(-1, dp(210)));
        bottomPanel.addView(logScroll, new LinearLayout.LayoutParams(-1, dp(210)));
        root.addView(bottomPanel, new LinearLayout.LayoutParams(-1, -2));
        showTab(true);

        setContentView(root);
    }

    private View symbolBar() {
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setBackgroundColor(pal.surface);
        sv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        String[][] keys = {{"Tab", "\t"}, {"{ }", "{}"}, {"( )", "()"}, {"[ ]", "[]"}, {"\" \"", "\"\""},
                {";", ";"}, {"=", "="}, {".", "."}, {",", ","}, {"<>", "<>"}, {"!", "!"}, {"&", "&"},
                {"|", "|"}, {"+", "+"}, {"-", "-"}, {"*", "*"}, {"/", "/"}, {"_", "_"}};
        for (final String[] k : keys) {
            Button b = button(k[0], false, v -> editor.insertSymbol(k[1]));
            row.addView(b, lp(-2, -2, 0, dp(3), 0, dp(3), 0));
        }
        sv.addView(row);
        return sv;
    }

    private void togglePanel() {
        refreshTree();
        sidePanel.setVisibility(sidePanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    private void showTab(boolean problems) {
        problemList.setVisibility(problems ? View.VISIBLE : View.GONE);
        logScroll.setVisibility(problems ? View.GONE : View.VISIBLE);
        tabProblems.setText("Sorunlar (" + issues.size() + ")");
        tabProblems.setTextColor(problems ? pal.accent : pal.text);
        tabLog.setTextColor(problems ? pal.text : pal.accent);
    }

    private void showMenu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        String[] items = {"Yeni proje", "Proje aç", "Yeni dosya", "İçe aktar (.java / .jar / .zip)",
                "Proje ayarları", "Kaydet", "Projeyi sil", "Yazı boyutu +", "Yazı boyutu −",
                pal.dark ? "Açık tema" : "Koyu tema", "Hakkında"};
        for (int i = 0; i < items.length; i++) m.getMenu().add(0, i, i, items[i]);
        m.setOnMenuItemClickListener(it -> {
            switch (it.getItemId()) {
                case 0: newProjectDialog(); break;
                case 1: openProjectDialog(); break;
                case 2: newFileDialog(); break;
                case 3: pickFiles(); break;
                case 4: settingsDialog(); break;
                case 5: saveCurrent(); toast("Kaydedildi"); break;
                case 6: deleteProjectDialog(); break;
                case 7: editor.changeTextSize(1); break;
                case 8: editor.changeTextSize(-1); break;
                case 9:
                    saveCurrent();
                    prefs.edit().putBoolean("dark", !pal.dark).apply();
                    recreate();
                    break;
                default: aboutDialog();
            }
            return true;
        });
        m.show();
    }

    // ------------------------------------------------------------------ proje / dosya işlemleri

    private void updateTitles() {
        projectTitle.setText(project == null ? "JavaToAPK" : project.getName());
        String f = currentFile == null ? "dosya seçilmedi" : relPath(currentFile);
        fileTitle.setText((dirty ? "● " : "") + f);
    }

    private String relPath(File f) {
        String p = f.getAbsolutePath();
        String base = project == null ? "" : project.getAbsolutePath();
        return p.startsWith(base) ? p.substring(base.length() + 1) : f.getName();
    }

    private void refreshTree() {
        entries = project == null ? new ArrayList<ProjectStore.Entry>() : store.tree(project);
        fileAdapter.notifyDataSetChanged();
    }

    private void openProject(File dir) {
        saveCurrent();
        project = dir;
        currentFile = null;
        dirty = false;
        lastApk = null;
        apkBar.setVisibility(View.GONE);
        issues.clear();
        problemAdapter.notifyDataSetChanged();
        prefs.edit().putString("project", dir.getName()).apply();
        refreshTree();
        File first = null;
        for (ProjectStore.Entry e : entries) {
            if (e.file.isFile() && e.file.getName().endsWith(".java")) {
                if (first == null || e.file.getName().equals("Main.java")
                        || e.file.getName().equals("MainActivity.java")) first = e.file;
            }
        }
        if (first != null) openFile(first);
        else {
            editor.setContent("");
            updateTitles();
        }
        File apk = apkFile();
        if (apk != null && apk.isFile()) {
            lastApk = apk;
            showApkBar();
        }
    }

    private void openFile(File f) {
        if (!ProjectStore.is
