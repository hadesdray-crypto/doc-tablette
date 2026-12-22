package fr.doctablette;

import android.content.ClipData;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import fr.doctablette.adb.AdbConnection;
import fr.doctablette.logic.ApkInfo;
import fr.doctablette.logic.Compat;

/** Écran « Envoyer des applis » : fichiers .apk ou applis installées sur le téléphone, envoyées par le câble. */
final class SendApps {
    static final int REQ_APKS = MainActivity.REQ_APK;

    /** Un morceau d'appli : un fichier choisi (uri) ou un fichier installé sur le téléphone (file). */
    static final class Src {
        long size;
        Uri uri;
        File file;
    }

    static final class Job {
        String label = "", pkg = "";
        boolean fromFile, checked, system;
        int appMin = -1;
        final List<Src> src = new ArrayList<>();
        Drawable icon;
        volatile int state; // 0 en attente, 1 en cours, 2 installée, 3 refusée, 4 non envoyée (incompatible), 5 annulée
        volatile String status = "";
        volatile int percent = -1;
        TextView statusView;
        ProgressBar bar;
        long totalSize() {
            long t = 0;
            for (Src s : src) t += s.size;
            return t;
        }
    }

    private final MainActivity a;
    final List<Job> files = new ArrayList<>();
    List<Job> apps;
    boolean loadingApps, showSystem;
    String query = "";

    // envoi en cours ou terminé
    final List<Job> jobs = new ArrayList<>();
    volatile boolean running, cancel;
    volatile String head = "";
    TextView headView;

    // vues de la sélection
    private LinearLayout appsBox, filesBox;
    private android.widget.Button sendBtn;

    SendApps(MainActivity a) {
        this.a = a;
    }

    // ------------------------------------------------------------------
    // Écran
    // ------------------------------------------------------------------
    void screen(LinearLayout c) {
        if (!a.needLicense(c)) return;
        if (!a.needTablet(c)) return;
        if (!jobs.isEmpty()) {
            progressScreen(c);
            return;
        }
        selectionScreen(c);
    }

    private void selectionScreen(LinearLayout c) {
        c.addView(a.tv("Envoyez des applis vers la tablette, par le câble. Avant l'envoi, Doc Tablette vérifie que la tablette peut les installer (version d'Android et processeur).", 15, MainActivity.MUTED, false));
        LinearLayout k = a.card(0);
        k.addView(a.tv("Tablette : " + a.link.label, 16, MainActivity.TEXT, true));
        if (a.bilan != null && a.bilan.sdk > 0) {
            k.addView(a.tv("Android " + Compat.androidName(a.bilan.sdk) + ", processeur " + String.join(", ", a.bilan.abis()), 14, MainActivity.MUTED, false));
        }
        c.addView(k);

        c.addView(a.btn("Choisir des fichiers .apk", false, v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            a.startActivityForResult(i, REQ_APKS);
        }));
        filesBox = new LinearLayout(a);
        filesBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(filesBox, new LinearLayout.LayoutParams(MainActivity.MATCH, MainActivity.WRAP));

        sendBtn = a.btn("Envoyer les applis choisies", true, v -> confirmSend());
        c.addView(sendBtn);

        c.addView(a.tv("Applis installées sur ce téléphone", 17, MainActivity.ACCENT, true));
        final EditText search = new EditText(a);
        search.setHint("Chercher une appli");
        search.setHintTextColor(MainActivity.MUTED);
        search.setTextColor(MainActivity.TEXT);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        a.keepDraft("send_search", search);
        query = search.getText().toString();
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int x, int y, int z) {
            }

            public void onTextChanged(CharSequence s, int x, int y, int z) {
                query = s.toString();
                fillApps();
            }

            public void afterTextChanged(android.text.Editable e) {
            }
        });
        c.addView(search, new LinearLayout.LayoutParams(MainActivity.MATCH, MainActivity.WRAP));
        CheckBox sys = new CheckBox(a);
        sys.setText("Afficher aussi les applis du système");
        sys.setTextColor(MainActivity.TEXT);
        sys.setTextSize(15);
        sys.setButtonTintList(ColorStateList.valueOf(MainActivity.ACCENT));
        sys.setChecked(showSystem);
        sys.setOnCheckedChangeListener((b, on) -> {
            showSystem = on;
            fillApps();
        });
        c.addView(sys);
        appsBox = new LinearLayout(a);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(appsBox, new LinearLayout.LayoutParams(MainActivity.MATCH, MainActivity.WRAP));
        fillFiles();
        fillApps();
        updateSend();
        if (apps == null && !loadingApps) loadApps();
    }

    private static String norm(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).trim();
    }

    private void fillFiles() {
        if (filesBox == null) return;
        filesBox.removeAllViews();
        for (Job j : files) filesBox.addView(row(j));
    }

    private void fillApps() {
        if (appsBox == null) return;
        appsBox.removeAllViews();
        if (apps == null) {
            appsBox.addView(a.tv("Lecture des applis du téléphone…", 15, MainActivity.MUTED, false));
            return;
        }
        String q = norm(query);
        int shown = 0;
        for (Job j : apps) {
            if (j.system && !showSystem) continue;
            if (!q.isEmpty() && !norm(j.label + " " + j.pkg).contains(q)) continue;
            appsBox.addView(row(j));
            shown++;
        }
        if (shown == 0) appsBox.addView(a.tv("Aucune appli trouvée.", 15, MainActivity.MUTED, false));
    }

    private LinearLayout row(final Job j) {
        LinearLayout r = a.card(0);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        if (!j.fromFile) {
            final ImageView iv = new ImageView(a);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(a.dp(40), a.dp(40));
            ip.rightMargin = a.dp(10);
            iv.setLayoutParams(ip);
            r.addView(iv);
            if (j.icon != null) iv.setImageDrawable(j.icon);
            else a.net.execute(() -> {
                try {
                    Drawable d = a.getPackageManager().getApplicationIcon(j.pkg);
                    j.icon = d;
                    a.ui.post(() -> iv.setImageDrawable(d));
                } catch (Exception ignored) {
                }
            });
        }
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(a.tv(j.label, 16, MainActivity.TEXT, true));
        String sub = j.fromFile ? "Fichier · " : j.pkg + " · ";
        sub += String.format(Locale.FRANCE, "%.1f Mo", j.totalSize() / 1048576.0);
        if (j.src.size() > 1) sub += " · " + j.src.size() + " morceaux";
        t.addView(a.tv(sub, 12, MainActivity.MUTED, false));
        r.addView(t, new LinearLayout.LayoutParams(0, MainActivity.WRAP, 1f));
        final CheckBox cb = new CheckBox(a);
        cb.setButtonTintList(ColorStateList.valueOf(MainActivity.ACCENT));
        cb.setChecked(j.checked);
        cb.setOnCheckedChangeListener((b, on) -> {
            j.checked = on;
            updateSend();
        });
        r.addView(cb);
        r.setOnClickListener(v -> cb.toggle());
        return r;
    }

    private List<Job> selected() {
        List<Job> r = new ArrayList<>();
        for (Job j : files) if (j.checked) r.add(j);
        if (apps != null) for (Job j : apps) if (j.checked) r.add(j);
        return r;
    }

    private void updateSend() {
        if (sendBtn == null) return;
        int n = selected().size();
        sendBtn.setText(n == 0 ? "Envoyer les applis choisies" : "Envoyer les applis choisies (" + n + ")");
        sendBtn.setEnabled(n > 0);
        sendBtn.setAlpha(n > 0 ? 1f : 0.5f);
    }

    // ------------------------------------------------------------------
    // Lecture des applis installées sur le téléphone
    // ------------------------------------------------------------------
    private void loadApps() {
        loadingApps = true;
        a.net.execute(() -> {
            List<Job> out = new ArrayList<>();
            try {
                PackageManager pm = a.getPackageManager();
                for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                    try {
                        if (ai.sourceDir == null) continue;
                        Job j = new Job();
                        j.pkg = ai.packageName;
                        j.label = String.valueOf(pm.getApplicationLabel(ai));
                        j.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                        j.appMin = ai.minSdkVersion;
                        addFile(j, ai.sourceDir);
                        if (ai.splitSourceDirs != null) for (String s : ai.splitSourceDirs) addFile(j, s);
                        if (!j.src.isEmpty()) out.add(j);
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
            Collections.sort(out, (x, y) -> x.label.compareToIgnoreCase(y.label));
            a.ui.post(() -> {
                apps = out;
                loadingApps = false;
                fillApps();
                updateSend();
            });
        });
    }

    private static void addFile(Job j, String path) {
        File f = new File(path);
        if (!f.isFile()) return;
        Src s = new Src();
        s.file = f;
        s.size = f.length();
        j.src.add(s);
    }

    // ------------------------------------------------------------------
    // Fichiers .apk choisis (plusieurs à la fois)
    // ------------------------------------------------------------------
    void onPicked(Intent data) {
        if (data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        for (Uri u : uris) {
            if (u == null) continue;
            boolean dup = false;
            for (Job f : files) if (f.src.get(0).uri.equals(u)) dup = true;
            if (dup) continue;
            String name = "fichier.apk";
            long size = -1;
            try (Cursor cu = a.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (cu != null && cu.moveToFirst()) {
                    if (!cu.isNull(0)) name = cu.getString(0);
                    if (!cu.isNull(1)) size = cu.getLong(1);
                }
            } catch (Exception ignored) {
            }
            if (size <= 0) {
                try (AssetFileDescriptor f = a.getContentResolver().openAssetFileDescriptor(u, "r")) {
                    if (f != null) size = f.getLength();
                } catch (Exception ignored) {
                }
            }
            Job j = new Job();
            j.fromFile = true;
            j.label = name;
            j.checked = true;
            Src s = new Src();
            s.uri = u;
            s.size = Math.max(size, 0);
            j.src.add(s);
            files.add(j);
        }
        if (a.top().equals("ENVOI")) a.render();
    }

    // ------------------------------------------------------------------
    // Confirmation puis envoi
    // ------------------------------------------------------------------
    private void confirmSend() {
        final List<Job> sel = selected();
        if (sel.isEmpty()) {
            a.toast("Cochez au moins une appli.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Job j : sel) {
            if (n++ >= 12) {
                sb.append("… et ").append(sel.size() - 12).append(" autre(s)\n");
                break;
            }
            sb.append("- ").append(j.label).append(String.format(Locale.FRANCE, " (%.1f Mo)\n", j.totalSize() / 1048576.0));
        }
        a.ask("Envoyer sur la tablette ?", sb + "\nSera installé sur : " + a.link.label
                + "\nSi une appli du même nom existe déjà, elle sera remplacée (ses données sont gardées).", "Envoyer", () -> start(sel));
    }

    private void start(List<Job> sel) {
        if (!a.licensed()) {
            a.info("Licence", "Cette fonction demande une licence.");
            return;
        }
        if (!a.link.isConnected()) {
            a.info("Tablette", "Connectez d'abord la tablette.");
            return;
        }
        if (running) return;
        for (Job j : sel) {
            j.state = 0;
            j.status = "En attente";
            j.percent = -1;
        }
        jobs.clear();
        jobs.addAll(sel);
        running = true;
        cancel = false;
        head = "Envoi en cours…";
        a.render();
        a.io.execute(this::runAll);
    }

    private void progressScreen(LinearLayout c) {
        headView = a.tv(head, 17, MainActivity.TEXT, true);
        c.addView(headView);
        if (running) {
            c.addView(a.btn("Arrêter", false, v -> {
                cancel = true;
                a.link.abortCurrent();
                a.toast("Arrêt demandé…");
            }));
        }
        for (Job j : jobs) {
            int col = j.state == 2 ? MainActivity.C_OK : j.state == 3 ? MainActivity.C_BAD : j.state == 4 || j.state == 5 ? MainActivity.C_WARN : 0;
            LinearLayout k = a.card(col);
            k.addView(a.tv(j.label, 16, MainActivity.TEXT, true));
            j.statusView = a.tv(j.status, 14, col == 0 ? MainActivity.MUTED : col, false);
            k.addView(j.statusView);
            j.bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            j.bar.setMax(100);
            k.addView(j.bar, new LinearLayout.LayoutParams(MainActivity.MATCH, MainActivity.WRAP));
            showBar(j);
            c.addView(k);
        }
        if (!running) {
            c.addView(a.btn("Envoyer d'autres applis", true, v -> {
                jobs.clear();
                files.clear();
                if (apps != null) for (Job j : apps) j.checked = false;
                a.render();
            }));
        }
    }

    private void showBar(Job j) {
        if (j.bar == null) return;
        boolean active = j.state == 1;
        j.bar.setVisibility(active ? android.view.View.VISIBLE : android.view.View.GONE);
        j.bar.setIndeterminate(active && j.percent < 0);
        if (j.percent >= 0) j.bar.setProgress(j.percent);
    }

    private void set(Job j, int st, String text, int pct) {
        j.state = st;
        j.status = text;
        j.percent = pct;
        a.ui.post(() -> {
            if (j.statusView != null) j.statusView.setText(text);
            showBar(j);
        });
    }

    private void setHead(String t) {
        head = t;
        a.ui.post(() -> {
            if (headView != null && a.top().equals("ENVOI")) headView.setText(t);
        });
    }

    // ------------------------------------------------------------------
    // Travail en arrière-plan
    // ------------------------------------------------------------------
    private InputStream open(Src s) throws IOException {
        if (s.file != null) return new FileInputStream(s.file);
        InputStream in = a.getContentResolver().openInputStream(s.uri);
        if (in == null) throw new IOException("Fichier introuvable");
        return in;
    }

    private static int toInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private void runAll() {
        int ok = 0, bad = 0;
        try {
            int sdk;
            List<String> abis;
            try {
                String o = a.link.sh("getprop ro.build.version.sdk; echo ---; getprop ro.product.cpu.abilist; echo ---; getprop ro.product.cpu.abi", 15000);
                String[] p = o.split("---");
                sdk = toInt(p[0]);
                abis = Compat.parseAbis(p.length > 1 ? p[1] : "");
                if (abis.isEmpty() && p.length > 2) abis = Compat.parseAbis(p[2]);
            } catch (IOException e) {
                throw new LinkLost(e);
            }
            for (int i = 0; i < jobs.size(); i++) {
                Job j = jobs.get(i);
                if (cancel) {
                    set(j, 5, "Annulée.", -1);
                    continue;
                }
                setHead("Envoi en cours… (" + (i + 1) + " sur " + jobs.size() + ")");
                try {
                    processOne(j, sdk, abis);
                } catch (IOException e) {
                    String m = String.valueOf(e.getMessage());
                    if (m.contains("Arrêté à votre demande")) {
                        set(j, 5, "Annulée.", -1);
                        cancel = true;
                        continue;
                    }
                    throw new LinkLost(e);
                }
                if (j.state == 2) ok++;
                else bad++;
            }
        } catch (LinkLost l) {
            final IOException e = l.getCause() instanceof IOException ? (IOException) l.getCause() : new IOException(String.valueOf(l.getMessage()));
            String why = TabletLink.explain(e);
            for (Job j : jobs) {
                if (j.state == 0 || j.state == 1) {
                    set(j, 3, j.state == 1 ? "Interrompue : " + why : "Non envoyée : " + why, -1);
                    bad++;
                }
            }
            a.ui.post(() -> a.lost(e));
        } catch (Exception e) {
            for (Job j : jobs) {
                if (j.state == 0 || j.state == 1) {
                    set(j, 3, "Erreur : " + e.getMessage(), -1);
                    bad++;
                }
            }
        }
        running = false;
        head = "Terminé : " + ok + " installée(s), " + bad + " refusée(s) ou non envoyée(s)." + (cancel ? " (arrêté à votre demande)" : "");
        a.ui.post(() -> {
            if (a.top().equals("ENVOI")) a.render();
        });
    }

    /** Coupure du câble ou de la tablette : on arrête tout. */
    private static final class LinkLost extends RuntimeException {
        LinkLost(Throwable t) {
            super(t);
        }
    }

    private void processOne(Job j, int sdk, List<String> abis) throws IOException {
        set(j, 1, "Vérification de la compatibilité…", -1);
        ApkInfo info = new ApkInfo();
        for (Src s : j.src) {
            try (InputStream in = open(s)) {
                info.merge(ApkInfo.scan(in));
            } catch (IOException e) {
                set(j, 3, "Fichier illisible : " + e.getMessage(), -1);
                return;
            }
        }
        if (!info.hasManifest) {
            set(j, 3, "Ce fichier n'est pas une appli (.apk).", -1);
            return;
        }
        if (j.appMin > info.minSdk) info.minSdk = j.appMin;
        String why = Compat.check(info.minSdk, info.abis, sdk, abis);
        if (why != null) {
            set(j, 4, "Non envoyée. " + why, -1);
            return;
        }
        AdbConnection cx = a.link.cx;
        if (cx == null) throw new IOException("Pas de connexion");
        String out;
        try {
            out = j.src.size() == 1 ? installSingle(cx, j) : installSession(cx, j);
        } finally {
            cx.setProgress(null);
            try {
                a.link.sh(Compat.cleanupCommand(), 15000);
            } catch (IOException ignored) {
            }
        }
        if (out.contains("Success")) set(j, 2, "Installée sur la tablette.", 100);
        else set(j, 3, "Refusée. " + Compat.installError(out), -1);
    }

    private void progress(Job j, String text, long sent, long total) {
        int pct = total > 0 ? (int) Math.min(100, 100L * sent / total) : 0;
        set(j, 1, text + pct + " %", pct);
    }

    private String installSingle(AdbConnection cx, Job j) throws IOException {
        final Src s = j.src.get(0);
        cx.setProgress(sent -> progress(j, "Envoi vers la tablette… ", sent, s.size));
        String out;
        try (InputStream in = open(s)) {
            out = cx.execWithInput("cmd package install -r -S " + s.size, in, 900000);
        }
        if (!out.contains("Success") && !out.contains("Failure")) {
            set(j, 1, "Nouvel essai (méthode 2)…", 0);
            try (InputStream in = open(s)) {
                cx.execWithInput(Compat.pushCommand(0, s.size), in, 900000);
            }
            cx.setProgress(null);
            set(j, 1, "Installation sur la tablette…", -1);
            out = a.link.sh("pm install -r " + Compat.tmpPath(0), 300000);
        }
        return out;
    }

    /** Appli en plusieurs morceaux : session pm (create, write pour chaque morceau, commit). */
    private String installSession(AdbConnection cx, Job j) throws IOException {
        final int n = j.src.size();
        final long total = j.totalSize();
        long done = 0;
        for (int i = 0; i < n; i++) {
            if (cancel) throw new IOException("Arrêté à votre demande");
            final Src s = j.src.get(i);
            final int idx = i;
            final long base = done;
            cx.setProgress(sent -> {
                int pct = total > 0 ? (int) (85L * (base + sent) / total) : 0;
                set(j, 1, "Envoi du morceau " + (idx + 1) + " sur " + n + "… " + pct + " %", pct);
            });
            try (InputStream in = open(s)) {
                cx.execWithInput(Compat.pushCommand(i, s.size), in, 900000);
            }
            String w = a.link.sh("wc -c < " + Compat.tmpPath(i), 15000).trim();
            if (w.matches("\\d+") && Long.parseLong(w) != s.size) return "Failure [envoi incomplet : " + w + " octets reçus sur " + s.size + "]";
            done += s.size;
        }
        cx.setProgress(null);
        set(j, 1, "Installation sur la tablette…", 90);
        String cr = a.link.sh(Compat.sessionCreate(total), 30000);
        int sid = Compat.parseSessionId(cr);
        if (sid < 0) return cr.trim().isEmpty() ? "Failure [session refusée]" : cr;
        try {
            for (int i = 0; i < n; i++) {
                String w = a.link.sh(Compat.sessionWrite(sid, i, j.src.get(i).size), 600000);
                if (!w.contains("Success")) {
                    abandon(sid);
                    return w;
                }
            }
            String cm = a.link.sh(Compat.sessionCommit(sid), 300000);
            if (!cm.contains("Success")) abandon(sid);
            return cm;
        } catch (IOException e) {
            abandon(sid);
            throw e;
        }
    }

    private void abandon(int sid) {
        try {
            a.link.sh(Compat.sessionAbandon(sid), 15000);
        } catch (IOException ignored) {
        }
    }
}
