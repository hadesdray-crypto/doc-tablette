package fr.doctablette;

import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.net.Uri;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;

import fr.doctablette.adb.AdbConnection;
import fr.doctablette.adb.Fastboot;
import fr.doctablette.adb.UsbAdbChannel;

/**
 * Assistant « Installer un nouveau système » : tout se fait depuis le téléphone, sans ordinateur.
 * 1. Mode bootloader : on installe puis on démarre le menu de secours (TWRP, fichier .img).
 * 2. Menu de secours : on efface la tablette, puis on passe en réception de fichier.
 * 3. Réception de fichier : on envoie le système (.zip), puis le petit paquet Google si voulu.
 */
final class SystemInstall {
    static final int REQ_RECOVERY = 31, REQ_ZIP = 32;

    private final MainActivity a;
    Uri recoveryImg, zip;
    String recoveryName = "", zipName = "";
    long zipSize = -1;
    volatile boolean busy;
    String info = "";
    TextView line;
    int sent = 0; // nombre de paquets .zip installés dans cette séance

    SystemInstall(MainActivity a) {
        this.a = a;
    }

    void say(String m) {
        info = m;
        a.ui.post(() -> {
            if (line != null) line.setText(m);
        });
    }

    private UsbDevice fastbootDevice() {
        if (a.usb == null) return null;
        for (UsbDevice d : a.usb.getDeviceList().values())
            if (UsbAdbChannel.hasFastbootInterface(d)) return d;
        return null;
    }

    private UsbDevice adbDevice() {
        if (a.usb == null) return null;
        for (UsbDevice d : a.usb.getDeviceList().values())
            if (UsbAdbChannel.hasAdbInterface(d)) return d;
        return null;
    }

    private String banner() {
        AdbConnection c = a.link.cx;
        return c != null && !c.isClosed() && c.banner() != null ? c.banner() : "";
    }

    void screen(LinearLayout c) {
        c.addView(a.tv("Remplace le système de la tablette par un autre, plus récent et plus léger, directement depuis ce téléphone. TOUT ce qui est dans la tablette sera effacé.", 16, MainActivity.TEXT, false));
        LinearLayout need = a.card(0);
        need.addView(a.tv("Fichiers à mettre d'abord sur ce téléphone", 16, MainActivity.ACCENT, true));
        need.addView(a.tv("1. Le menu de secours TWRP de CE modèle (fichier .img).\n2. Le système (fichier .zip) prévu pour CE modèle.\n3. Si vous voulez le Play Store : le plus petit paquet Google (« pico », fichier .zip) de la même version d'Android.", 15, MainActivity.TEXT, false));
        c.addView(need);

        line = a.tv(info.isEmpty() ? "Branchez la tablette." : info, 15, MainActivity.MUTED, false);
        LinearLayout k = a.card(0);
        k.addView(line);
        c.addView(k);
        if (busy) {
            c.addView(a.btn("Arrêter", false, v -> a.link.abortCurrent()));
            return;
        }

        UsbDevice fb = fastbootDevice();
        String b = banner();
        boolean inRecovery = a.link.isConnected() && b.startsWith("recovery");
        boolean inSideload = a.link.isConnected() && b.startsWith("sideload");

        if (fb != null) {
            stepTitle(c, "Étape 1 sur 3 : le menu de secours");
            c.addView(a.tv("La tablette est en mode bootloader. On y installe le menu de secours TWRP, puis on le démarre.", 15, MainActivity.TEXT, false));
            if (!a.usb.hasPermission(fb)) {
                c.addView(a.btn("Autoriser l'accès USB à la tablette", true, v -> askPerm(fb)));
                return;
            }
            c.addView(a.btn(recoveryImg == null ? "Choisir le fichier TWRP (.img)" : "Fichier : " + recoveryName + " (changer)", recoveryImg == null, v -> pick(REQ_RECOVERY)));
            if (recoveryImg != null)
                c.addView(a.btn("Installer et démarrer le menu de secours", true, v -> a.ask("Installer le menu de secours ?",
                        "Le fichier « " + recoveryName + " » va remplacer le menu de secours de la tablette, puis la tablette va le démarrer.\n\nIl doit être fait pour CE modèle exact. Rien d'autre n'est effacé à cette étape.",
                        "Installer", this::flashRecovery)));
        } else if (inSideload) {
            stepTitle(c, "Étape 3 sur 3 : envoyer le système");
            c.addView(a.tv("La tablette attend un fichier. Envoyez d'abord le système, puis (si voulu) le paquet Google.", 15, MainActivity.TEXT, false));
            c.addView(a.btn(zip == null ? "Choisir le fichier à envoyer (.zip)" : "Fichier : " + zipName + " (changer)", zip == null, v -> pick(REQ_ZIP)));
            if (zip != null)
                c.addView(a.btn("Envoyer et installer ce fichier", true, v -> a.ask("Installer ce fichier ?",
                        "« " + zipName + " » (" + mo(zipSize) + ") va être installé sur la tablette.\n\nLe système doit être fait pour CE modèle exact.",
                        "Installer", this::sideload)));
        } else if (inRecovery) {
            stepTitle(c, "Étape 2 sur 3 : préparer la tablette");
            if (sent > 0) {
                c.addView(a.tv(sent + " fichier(s) installé(s). Pour ajouter le paquet Google, touchez « Recevoir un fichier ». Sinon, redémarrez.", 15, MainActivity.C_OK, true));
            } else {
                c.addView(a.btn("Tout effacer (système, données, caches)", true, v -> a.ask("EFFACER TOUT ?",
                        "Toutes les photos, vidéos, applis et réglages de la tablette seront effacés pour toujours. Le propriétaire doit être d'accord.",
                        "Tout effacer", this::wipe)));
            }
            c.addView(a.btn("Recevoir un fichier (mode « sideload »)", sent == 0, v -> startSideload()));
            if (sent > 0)
                c.addView(a.btn("Redémarrer la tablette sur le nouveau système", true, v -> a.ask("Redémarrer ?",
                        "Le premier démarrage peut durer 10 minutes : ne touchez à rien pendant ce temps.", "Redémarrer", this::reboot)));
            c.addView(a.tv("Conseil vitesse (facultatif, sur l'écran de la tablette, AVANT d'envoyer le système) : Wipe → Advanced Wipe → cochez Data → Repair or Change File System → Change File System → F2FS. Faites de même pour Cache.", 14, MainActivity.MUTED, false));
        } else if (adbDevice() != null) {
            c.addView(a.tv("La tablette est branchée mais pas encore connectée.", 15, MainActivity.TEXT, false));
            c.addView(a.btn("Se connecter à la tablette", true, v -> {
                a.scanUsb(true);
                a.render();
            }));
        } else {
            c.addView(a.tv("Pour commencer : éteignez la tablette, puis maintenez Volume bas + Marche jusqu'à l'écran avec le robot (« FASTBOOT MODE »). Branchez-la ensuite à ce téléphone.", 15, MainActivity.TEXT, false));
            c.addView(a.tv("Le bootloader doit être déverrouillé (« LOCK STATE - UNLOCKED » écrit en rouge). Sinon, ouvrez « Mode bootloader (fastboot) ».", 14, MainActivity.MUTED, false));
        }
        c.addView(a.btn("Chercher à nouveau", false, v -> {
            a.scanUsb(true);
            a.render();
        }));
    }

    private void stepTitle(LinearLayout c, String t) {
        c.addView(a.tv(t, 18, MainActivity.ACCENT, true));
    }

    static String mo(long n) {
        return n < 0 ? "taille inconnue" : String.format(java.util.Locale.FRANCE, "%.1f Mo", n / 1048576.0);
    }

    private void askPerm(UsbDevice d) {
        android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(a, 0,
                new Intent(MainActivity.ACTION_USB_PERM).setPackage(a.getPackageName()),
                android.app.PendingIntent.FLAG_MUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        a.usb.requestPermission(d, pi);
    }

    private void pick(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            a.startActivityForResult(i, req);
        } catch (Exception ex) {
            a.toast("Aucun sélecteur de fichiers");
        }
    }

    void onPicked(int req, Uri u) {
        if (u == null) return;
        String name = nameOf(u);
        long size = sizeOf(u);
        if (req == REQ_RECOVERY) {
            if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".img")) {
                a.toast("Ce n'est pas un fichier .img");
                return;
            }
            recoveryImg = u;
            recoveryName = name;
        } else {
            if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                a.toast("Ce n'est pas un fichier .zip");
                return;
            }
            zip = u;
            zipName = name;
            zipSize = size;
        }
        a.render();
    }

    private String nameOf(Uri u) {
        try (android.database.Cursor cu = a.getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cu != null && cu.moveToFirst()) return cu.getString(0);
        } catch (Exception ignored) {
        }
        String p = u.getLastPathSegment();
        return p == null ? "fichier" : p;
    }

    private long sizeOf(Uri u) {
        try (android.content.res.AssetFileDescriptor afd = a.getContentResolver().openAssetFileDescriptor(u, "r")) {
            return afd == null ? -1 : afd.getLength();
        } catch (Exception e) {
            return -1;
        }
    }

    interface Job {
        void run() throws Exception;
    }

    private void run(Job j) {
        busy = true;
        say("En cours…");
        a.render();
        a.io.execute(() -> {
            try {
                j.run();
            } catch (Exception ex) {
                say("Échec : " + (ex.getMessage() == null ? ex.toString() : ex.getMessage()));
            } finally {
                a.ui.post(() -> {
                    busy = false;
                    a.render();
                });
            }
        });
    }

    private void flashRecovery() {
        final Uri u = recoveryImg;
        run(() -> {
            UsbDevice d = fastbootDevice();
            if (d == null) throw new IOException("Tablette débranchée ou sortie du mode bootloader");
            long len = sizeOf(u);
            if (len <= 0) throw new IOException("Taille du fichier inconnue");
            UsbAdbChannel ch = new UsbAdbChannel(a.usb, d, 3);
            try {
                Fastboot f = new Fastboot(ch);
                Fastboot.Reply r;
                try (java.io.InputStream in = a.getContentResolver().openInputStream(u)) {
                    r = f.flash("recovery", in, len, (s, t) -> say("Installation du menu de secours : " + (100 * s / t) + " %"));
                }
                if (!r.ok) throw new IOException("Refusé par la tablette : " + r.text + " (bootloader verrouillé ?)");
                say("Menu de secours installé. Démarrage…");
                // Méthode 1 : démarrer directement l'image envoyée (marche sur la plupart des tablettes).
                Fastboot.Reply bt;
                try (java.io.InputStream in = a.getContentResolver().openInputStream(u)) {
                    bt = f.boot(in, len, (s, t) -> say("Démarrage du menu de secours : " + (100 * s / t) + " %"));
                }
                if (bt.ok) {
                    say("Le menu de secours démarre (environ 30 secondes). Sur la tablette, s'il le demande, faites glisser « Swipe to Allow Modifications ». Le téléphone se reconnecte tout seul.");
                    return;
                }
                // Méthode 2 : commande de redémarrage en récupération.
                Fastboot.Reply rr = f.command("reboot-recovery", 8000);
                if (rr.ok) {
                    say("Redémarrage dans le menu de secours. Le téléphone se reconnecte tout seul.");
                    return;
                }
                // Méthode 3 : à la main.
                say("Menu de secours installé. Sur la tablette : touches Volume pour choisir « Recovery mode », puis touche Marche.");
            } finally {
                try {
                    ch.close();
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void wipe() {
        run(() -> {
            for (String p : new String[]{"system", "data", "cache", "dalvik"}) {
                say("Effacement : " + p + "…");
                a.link.sh("twrp wipe " + p, 600000);
            }
            say("Tablette effacée. Touchez « Recevoir un fichier ».");
        });
    }

    private void startSideload() {
        run(() -> {
            say("Passage en réception de fichier…");
            try {
                a.link.sh("twrp sideload", 15000);
            } catch (IOException ignored) {
                // la connexion se coupe quand le menu de secours change de mode : c'est normal
            }
            a.link.disconnect();
            Thread.sleep(4000);
            a.ui.post(() -> a.scanUsb(true));
            say("La tablette attend un fichier. Le téléphone se reconnecte ; sinon touchez « Chercher à nouveau ».");
        });
    }

    private void sideload() {
        final Uri u = zip;
        final long size = zipSize;
        final String name = zipName;
        run(() -> {
            AdbConnection cx = a.link.cx;
            if (cx == null || cx.isClosed()) throw new IOException("Tablette débranchée");
            if (size <= 0) throw new IOException("Taille du fichier inconnue");
            cx.setProgress(v -> say("Envoi de « " + name + " » : " + (100 * v / size) + " %. Ne débranchez pas."));
            boolean ok;
            try (android.os.ParcelFileDescriptor pfd = a.getContentResolver().openFileDescriptor(u, "r")) {
                if (pfd == null) throw new IOException("Fichier illisible");
                final java.nio.channels.FileChannel fc = new java.io.FileInputStream(pfd.getFileDescriptor()).getChannel();
                // Méthode 1 : protocole actuel (le menu de secours demande les morceaux un par un).
                ok = cx.sideloadHost(size, (off, b, len) -> fc.read(java.nio.ByteBuffer.wrap(b, 0, len), off), 15 * 60000L);
            }
            if (!ok) {
                // Méthode 2 : ancien protocole (envoi du fichier d'un bloc).
                cx.setIdleExtend(15 * 60000L);
                try (java.io.InputStream in = a.getContentResolver().openInputStream(u)) {
                    cx.stream("sideload:" + size, in, new java.io.ByteArrayOutputStream(), 60 * 60000L);
                }
            }
            cx.setProgress(null);
            sent++;
            zip = null;
            zipName = "";
            zipSize = -1;
            a.link.disconnect();
            Thread.sleep(4000);
            a.ui.post(() -> a.scanUsb(true));
            say("« " + name + " » est installé. Le téléphone se reconnecte au menu de secours ; sinon touchez « Chercher à nouveau ».");
        });
    }

    private void reboot() {
        run(() -> {
            try {
                a.link.sh("twrp reboot", 10000);
            } catch (IOException ignored) {
            }
            a.link.disconnect();
            sent = 0;
            say("La tablette redémarre sur le nouveau système. Premier démarrage : jusqu'à 10 minutes.");
        });
    }
}
