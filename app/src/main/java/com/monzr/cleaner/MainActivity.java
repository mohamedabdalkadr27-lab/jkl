package com.monzr.cleaner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int N = 7;
    private static final int REQ_PERM = 1;

    private static final String[] TITLES = {
            "ملفات مؤقتة وسجلات",
            "تحميلات ناقصة",
            "ملفات ومجلدات فارغة",
            "صور تالفة",
            "مخلفات تطبيقات محذوفة",
            "كاش التطبيقات",
            "ملفات APK"
    };
    private static final String[] DESCS = {
            "tmp / log / bak وصور مصغرة",
            "تحميلات لم تكتمل (crdownload / part)",
            "ملفات حجمها صفر ومجلدات خالية",
            "صور لا يمكن فتحها",
            "مجلدات متبقية في Android/data و obb",
            "ملفات مؤقتة داخل Android/data",
            "ملفات تثبيت قديمة (راجعها قبل الحذف)"
    };
    private static final boolean[] DEFAULT_ON = {true, true, true, true, true, true, false};

    private static final Set<String> STANDARD = new HashSet<>(Arrays.asList(
            "DCIM", "Download", "Pictures", "Music", "Movies", "Documents",
            "Alarms", "Notifications", "Ringtones", "Podcasts", "Audiobooks"));

    private final List<List<File>> files = new ArrayList<>();
    private final long[] sizes = new long[N];
    private final Set<File> contentsOnly = new HashSet<>();
    private final Set<String> installed = new HashSet<>();
    private boolean canDetectLeftovers = false;

    private final CheckBox[] boxes = new CheckBox[N];
    private final TextView[] infos = new TextView[N];
    private TextView tvStorage, tvStatus, tvTotal;
    private ProgressBar pbStorage, pbSpin;
    private Button btnScan, btnClean;

    private volatile boolean busy = false;
    private int scanned = 0;
    private File storageRoot;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        storageRoot = Environment.getExternalStorageDirectory();
        for (int i = 0; i < N; i++) files.add(new ArrayList<>());
        buildUi();
        updateStorage();
        if (Build.VERSION.SDK_INT >= 29 && !Environment.isExternalStorageLegacy()) {
            tvStatus.setText("تنبيه: النظام يقيّد الوصول لبعض الملفات على هذا الجهاز");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStorage();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_PERM) {
            if (hasPerm()) startScan();
            else Toast.makeText(this, "لازم توافق على صلاحية الملفات عشان الفحص يشتغل", Toast.LENGTH_LONG).show();
        }
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor("#F1F4F8"));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(28), dp(16), dp(28));
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        sv.addView(page, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        page.addView(tv("منظف الملفات", 26, "#1B2430", true));

        LinearLayout sc = card();
        tvStorage = tv("", 15, "#1B2430", false);
        pbStorage = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbStorage.setMax(100);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        pl.topMargin = dp(10);
        sc.addView(tvStorage);
        sc.addView(pbStorage, pl);
        page.addView(sc);

        LinearLayout br = new LinearLayout(this);
        br.setOrientation(LinearLayout.HORIZONTAL);
        btnScan = button("فحص الجهاز", "#1E88E5");
        btnClean = button("تنظيف المحدد", "#E53935");
        br.addView(btnScan);
        br.addView(btnClean);
        page.addView(br);
        setBtn(btnClean, false);

        btnScan.setOnClickListener(v -> {
            if (!hasPerm()) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERM);
            } else {
                startScan();
            }
        });
        btnClean.setOnClickListener(v -> confirmClean());

        LinearLayout st = new LinearLayout(this);
        st.setOrientation(LinearLayout.HORIZONTAL);
        st.setGravity(Gravity.CENTER_VERTICAL);
        st.setPadding(0, dp(12), 0, dp(2));
        pbSpin = new ProgressBar(this);
        pbSpin.setVisibility(View.GONE);
        st.addView(pbSpin, new LinearLayout.LayoutParams(dp(22), dp(22)));
        tvStatus = tv("اضغط \"فحص الجهاز\" للبدء", 13, "#6B7684", false);
        tvStatus.setPadding(dp(8), 0, dp(8), 0);
        st.addView(tvStatus);
        page.addView(st);

        for (int i = 0; i < N; i++) {
            final int idx = i;
            LinearLayout row = card();
            LinearLayout h = new LinearLayout(this);
            h.setOrientation(LinearLayout.HORIZONTAL);
            h.setGravity(Gravity.CENTER_VERTICAL);

            CheckBox cb = new CheckBox(this);
            cb.setEnabled(false);
            cb.setOnCheckedChangeListener((b, c) -> updateTotal());

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(8), 0, dp(8), 0);
            TextView t = tv(TITLES[i], 16, "#1B2430", true);
            TextView d = tv(DESCS[i], 12, "#6B7684", false);
            TextView inf = tv("—", 13, "#1E88E5", true);
            col.addView(t);
            col.addView(d);
            col.addView(inf);

            h.addView(cb);
            h.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(h);
            row.setOnClickListener(v -> showDetails(idx));
            page.addView(row);

            boxes[i] = cb;
            infos[i] = inf;
        }

        tvTotal = tv("", 15, "#2E7D32", true);
        tvTotal.setPadding(0, dp(14), 0, 0);
        page.addView(tvTotal);

        TextView note = tv("الملفات المحذوفة لا يمكن استرجاعها. اضغط على أي قسم لمراجعة الملفات قبل الحذف.",
                12, "#6B7684", false);
        note.setPadding(0, dp(10), 0, 0);
        page.addView(note);

        setContentView(sv);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView tv(String text, int sp, String color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(Color.parseColor(color));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(14));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    private Button button(String text, String color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(color));
        g.setCornerRadius(dp(12));
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1f);
        lp.setMargins(dp(4), dp(12), dp(4), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void setBtn(Button b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.45f);
    }

    private String fmt(long bytes) {
        return Formatter.formatFileSize(this, bytes);
    }

    private void updateStorage() {
        try {
            StatFs s = new StatFs(storageRoot.getPath());
            long total = s.getTotalBytes();
            long free = s.getAvailableBytes();
            long used = total - free;
            tvStorage.setText("المستخدم " + fmt(used) + " من " + fmt(total) + "\nالمتاح " + fmt(free));
            pbStorage.setProgress(total > 0 ? (int) (used * 100 / total) : 0);
        } catch (Exception e) {
            tvStorage.setText("تعذر قراءة المساحة");
        }
    }

    private void setUiBusy(boolean b, String msg) {
        pbSpin.setVisibility(b ? View.VISIBLE : View.GONE);
        tvStatus.setText(msg);
        setBtn(btnScan, !b);
        if (b) setBtn(btnClean, false);
    }

    private void updateTotal() {
        if (tvTotal == null || btnClean == null) return;
        long sel = 0;
        int cnt = 0;
        for (int i = 0; i < N; i++) {
            if (boxes[i] != null && boxes[i].isChecked()) {
                sel += sizes[i];
                cnt += files.get(i).size();
            }
        }
        tvTotal.setText(cnt == 0 ? "" : "المساحة التي سيتم تفريغها: " + fmt(sel));
        setBtn(btnClean, !busy && cnt > 0);
    }

    private void showDetails(int i) {
        List<File> l = files.get(i);
        if (l.isEmpty()) {
            Toast.makeText(this, "لا توجد عناصر. اضغط \"فحص الجهاز\" أولاً", Toast.LENGTH_SHORT).show();
            return;
        }
        String base = storageRoot.getPath();
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < l.size() && k < 100; k++) {
            String p = l.get(k).getPath();
            sb.append(p.startsWith(base) ? p.substring(base.length()) : p).append('\n');
        }
        if (l.size() > 100) sb.append("... و ").append(l.size() - 100).append(" عنصر آخر");
        new AlertDialog.Builder(this)
                .setTitle(TITLES[i])
                .setMessage(sb.toString())
                .setPositiveButton("تمام", null)
                .show();
    }

    private boolean hasPerm() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void startScan() {
        if (busy) return;
        busy = true;
        for (int i = 0; i < N; i++) {
            files.get(i).clear();
            sizes[i] = 0;
            infos[i].setText("—");
            boxes[i].setChecked(false);
            boxes[i].setEnabled(false);
        }
        contentsOnly.clear();
        scanned = 0;
        updateTotal();
        setUiBusy(true, "جاري الفحص...");

        new Thread(() -> {
            try {
                installed.clear();
                for (ApplicationInfo ai : getPackageManager().getInstalledApplications(0)) {
                    installed.add(ai.packageName);
                }
                canDetectLeftovers = installed.size() >= 10;
                scanDir(storageRoot, 0);
            } catch (Throwable ignored) {
            }
            runOnUiThread(this::finishScan);
        }).start();
    }

    private void finishScan() {
        for (int i = 0; i < N; i++) {
            int n = files.get(i).size();
            infos[i].setText(n == 0 ? "لا يوجد" : n + " عنصر • " + fmt(sizes[i]));
            boxes[i].setEnabled(n > 0);
            boxes[i].setChecked(n > 0 && DEFAULT_ON[i]);
        }
        busy = false;
        setUiBusy(false, "اكتمل الفحص");
        updateTotal();
        updateStorage();
    }

    private void postStatus(final String s) {
        runOnUiThread(() -> tvStatus.setText(s));
    }

    private void scanDir(File dir, int depth) {
        if (depth > 25) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        if (list.length == 0) {
            if (depth >= 2 || (depth == 1 && !STANDARD.contains(dir.getName()))) add(2, dir, 0);
            return;
        }
        for (File f : list) {
            if (++scanned % 400 == 0) postStatus("جاري الفحص... " + scanned + " ملف");
            String name = f.getName();
            if (f.isDirectory()) {
                if (isSymlink(f)) continue;
                if (depth == 0 && name.equals("Android")) {
                    scanAndroid(f);
                    continue;
                }
                if (name.equals(".thumbnails")) {
                    add(0, f, dirSize(f));
                    continue;
                }
                scanDir(f, depth + 1);
            } else {
                classify(f);
            }
        }
    }

    private void classify(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        long len = f.length();
        if (len == 0) {
            if (!n.equals(".nomedia")) add(2, f, 0);
            return;
        }
        if (endsAny(n, ".tmp", ".temp", ".log", ".bak", ".old", ".chk", ".dmp")
                || n.startsWith(".thumbdata") || n.equals("thumbs.db")) {
            add(0, f, len);
            return;
        }
        if (endsAny(n, ".crdownload", ".part", ".partial", ".download", ".!ut")) {
            add(1, f, len);
            return;
        }
        if (n.endsWith(".apk")) {
            add(6, f, len);
            return;
        }
        if (endsAny(n, ".jpg", ".jpeg", ".png", ".webp")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try {
                BitmapFactory.decodeFile(f.getPath(), o);
            } catch (Throwable ignored) {
            }
            if (o.outWidth <= 0 || o.outHeight <= 0) add(3, f, len);
        }
    }

    private void scanAndroid(File android) {
        for (String sub : new String[]{"data", "obb", "media"}) {
            File[] pkgs = new File(android, sub).listFiles();
            if (pkgs == null) continue;
            for (File p : pkgs) {
                if (!p.isDirectory()) continue;
                String pkg = p.getName();
                if (installed.contains(pkg) || pkg.equals(getPackageName())) {
                    if (sub.equals("data")) {
                        File c = new File(p, "cache");
                        if (c.isDirectory()) {
                            long s = dirSize(c);
                            if (s > 0) {
                                contentsOnly.add(c);
                                add(5, c, s);
                            }
                        }
                    }
                } else if (canDetectLeftovers && pkg.contains(".")) {
                    add(4, p, dirSize(p));
                }
            }
        }
    }

    private void add(int cat, File f, long size) {
        files.get(cat).add(f);
        sizes[cat] += size;
    }

    private static boolean endsAny(String s, String... suffixes) {
        for (String x : suffixes) if (s.endsWith(x)) return true;
        return false;
    }

    private static boolean isSymlink(File f) {
        try {
            File parent = f.getParentFile();
            if (parent == null) return false;
            return !f.getCanonicalPath().equals(new File(parent.getCanonicalFile(), f.getName()).getPath());
        } catch (IOException e) {
            return true;
        }
    }

    private long dirSize(File d) {
        long total = 0;
        File[] kids = d.listFiles();
        if (kids == null) return 0;
        for (File k : kids) {
            if (k.isDirectory()) {
                if (!isSymlink(k)) total += dirSize(k);
            } else {
                total += k.length();
            }
        }
        return total;
    }

    private void confirmClean() {
        long sel = 0;
        int cnt = 0;
        for (int i = 0; i < N; i++) {
            if (boxes[i].isChecked()) {
                sel += sizes[i];
                cnt += files.get(i).size();
            }
        }
        if (cnt == 0) return;
        new AlertDialog.Builder(this)
                .setTitle("تأكيد الحذف")
                .setMessage("سيتم حذف " + cnt + " عنصر (" + fmt(sel) + ") نهائياً ولا يمكن التراجع.")
                .setPositiveButton("احذف", (d, w) -> doClean())
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void doClean() {
        if (busy) return;
        final List<File> toDelete = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            if (boxes[i].isChecked()) toDelete.addAll(files.get(i));
        }
        busy = true;
        setUiBusy(true, "جاري التنظيف...");

        new Thread(() -> {
            long freed = 0;
            for (File f : toDelete) {
                try {
                    freed += deleteRec(f, contentsOnly.contains(f));
                } catch (Throwable ignored) {
                }
            }
            final long fr = freed;
            runOnUiThread(() -> {
                busy = false;
                updateStorage();
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("تم التنظيف")
                        .setMessage("تم تفريغ " + fmt(fr))
                        .setPositiveButton("تمام", null)
                        .show();
                startScan();
            });
        }).start();
    }

    private long deleteRec(File f, boolean onlyContents) {
        long freed = 0;
        if (f.isDirectory() && !isSymlink(f)) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) freed += deleteRec(k, false);
            }
            if (!onlyContents) f.delete();
        } else {
            long len = f.length();
            if (f.delete()) freed += len;
        }
        return freed;
    }
  }
