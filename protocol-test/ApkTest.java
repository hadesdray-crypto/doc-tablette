import fr.doctablette.logic.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Tests sans appareil : lecture d'un APK factice (minSdk, processeurs), compatibilité, session pm, messages en français. */
public class ApkTest {
    static int fails = 0;
    static void check(String n, boolean ok) { System.out.println((ok ? "OK    " : "ECHEC ") + n); if (!ok) fails++; }

    static void w16(ByteArrayOutputStream o, int v) { o.write(v & 0xFF); o.write((v >> 8) & 0xFF); }
    static void w32(ByteArrayOutputStream o, int v) { w16(o, v & 0xFFFF); w16(o, (v >>> 16) & 0xFFFF); }

    /** Manifeste binaire minimal : <manifest><uses-sdk minSdkVersion=min/></manifest>, nom d'attribut + identifiant de ressource, chaînes UTF-16 ou UTF-8. */
    static byte[] axml(int min, int dataType, boolean utf8, boolean withResIds) throws IOException {
        String[] str = {"minSdkVersion", "manifest", "uses-sdk", "android"};
        ByteArrayOutputStream sp = new ByteArrayOutputStream();
        int[] offs = new int[str.length];
        for (int i = 0; i < str.length; i++) {
            offs[i] = sp.size();
            if (utf8) {
                byte[] b = str[i].getBytes(StandardCharsets.UTF_8);
                sp.write(b.length); sp.write(b.length); sp.write(b); sp.write(0);
            } else {
                w16(sp, str[i].length());
                for (char c : str[i].toCharArray()) w16(sp, c);
                w16(sp, 0);
            }
        }
        while (sp.size() % 4 != 0) sp.write(0);
        ByteArrayOutputStream pool = new ByteArrayOutputStream();
        w16(pool, 1); w16(pool, 28); w32(pool, 28 + 4 * str.length + sp.size());
        w32(pool, str.length); w32(pool, 0); w32(pool, utf8 ? 0x100 : 0); w32(pool, 28 + 4 * str.length); w32(pool, 0);
        for (int o : offs) w32(pool, o);
        pool.write(sp.toByteArray());
        ByteArrayOutputStream res = new ByteArrayOutputStream();
        if (withResIds) { w16(res, 0x180); w16(res, 8); w32(res, 8 + 4); w32(res, 0x0101020c); }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        // <manifest>
        w16(body, 0x102); w16(body, 16); w32(body, 36); w32(body, 1); w32(body, -1); w32(body, -1); w32(body, 1);
        w16(body, 20); w16(body, 20); w16(body, 0); w16(body, 0); w16(body, 0); w16(body, 0);
        // <uses-sdk minSdkVersion=…>
        w16(body, 0x102); w16(body, 16); w32(body, 56); w32(body, 2); w32(body, -1); w32(body, -1); w32(body, 2);
        w16(body, 20); w16(body, 20); w16(body, 1); w16(body, 0); w16(body, 0); w16(body, 0);
        w32(body, -1); w32(body, 0); w32(body, dataType == 3 ? 3 : -1); w16(body, 8); body.write(0); body.write(dataType); w32(body, min);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        w16(all, 3); w16(all, 8); w32(all, 8 + pool.size() + res.size() + body.size());
        all.write(pool.toByteArray()); all.write(res.toByteArray()); all.write(body.toByteArray());
        return all.toByteArray();
    }

    static byte[] zip(byte[] manifest, String... entries) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            if (manifest != null) { z.putNextEntry(new ZipEntry("AndroidManifest.xml")); z.write(manifest); z.closeEntry(); }
            for (String e : entries) { z.putNextEntry(new ZipEntry(e)); z.write(new byte[]{1, 2, 3}); z.closeEntry(); }
        }
        return bo.toByteArray();
    }

    static ApkInfo scan(byte[] b) throws IOException { return ApkInfo.scan(new ByteArrayInputStream(b)); }

    public static void main(String[] a) throws Exception {
        ApkInfo i1 = scan(zip(axml(26, 0x10, false, true), "classes.dex", "lib/arm64-v8a/libx.so", "lib/armeabi-v7a/libx.so", "res/a.png"));
        check("minSdk 26 lu dans le manifeste binaire (chaines UTF-16, identifiant de ressource)", i1.minSdk == 26 && i1.hasManifest);
        check("processeurs lus : arm64-v8a et armeabi-v7a", i1.abis.size() == 2 && i1.abis.contains("arm64-v8a") && i1.abis.contains("armeabi-v7a"));
        check("minSdk 21 lu (chaines UTF-8, sans table d'identifiants)", scan(zip(axml(21, 0x10, true, false))).minSdk == 21);
        check("minSdk en version preliminaire (texte) = inconnu, sans plantage", scan(zip(axml(0, 3, false, true))).minSdk == -1);
        check("appli sans code natif : aucun processeur", scan(zip(axml(19, 0x10, false, true), "classes.dex")).abis.isEmpty());
        ApkInfo nm = scan(zip(null, "lib/x86/liby.so"));
        check("fichier sans manifeste detecte (pas une appli)", !nm.hasManifest && nm.abis.contains("x86"));
        check("manifeste tronque ou n'importe quoi : -1, pas de plantage", ApkInfo.minSdkOf(new byte[]{3, 0, 8, 0, 1, 0, 0, 0, 9, 9, 9, 9, 9, 9, 9, 9}) == -1 && ApkInfo.minSdkOf(new byte[0]) == -1);
        byte[] cut = axml(26, 0x10, false, true);
        check("manifeste coupe en deux : -1", ApkInfo.minSdkOf(Arrays.copyOf(cut, cut.length - 12)) == -1);
        ApkInfo base = scan(zip(axml(24, 0x10, false, true), "classes.dex"));
        ApkInfo split = scan(zip(axml(-1, 0x10, false, true), "lib/arm64-v8a/libz.so"));
        base.merge(split);
        check("appli en plusieurs morceaux : minSdk maximal et processeurs reunis", base.minSdk == 24 && base.abis.contains("arm64-v8a"));
        // vrai APK (celui de Doc Tablette) si fourni en argument
        if (a.length > 0 && new File(a[0]).exists()) {
            try (InputStream in = new FileInputStream(a[0])) {
                ApkInfo r = ApkInfo.scan(in);
                check("vrai APK " + a[0] + " : minSdk=" + r.minSdk + " abis=" + r.abis, r.hasManifest && r.minSdk == 26);
            }
        }

        // Compatibilite
        List<String> tab71 = Compat.parseAbis("armeabi-v7a,armeabi");
        String m = Compat.check(26, new HashSet<>(), 25, tab71);
        check("Android 8.0 demande, tablette 7.1 : message clair et exact", "Cette appli demande Android 8.0, la tablette a Android 7.1 : elle ne peut pas l'installer.".equals(m));
        check("Android 7.1 demande, tablette 7.1 : accepte", Compat.check(25, new HashSet<>(), 25, tab71) == null);
        check("minSdk inconnu : on ne bloque pas", Compat.check(-1, new HashSet<>(), 25, tab71) == null);
        Set<String> arm64 = new HashSet<>(Arrays.asList("arm64-v8a"));
        String m2 = Compat.check(21, arm64, 25, tab71);
        check("appli arm64 seulement sur tablette 32 bits : refusee avec message", m2 != null && m2.contains("arm64-v8a") && m2.contains("armeabi-v7a") && m2.contains("ne peut pas l'installer"));
        check("appli armeabi-v7a sur tablette arm64 (liste complete) : acceptee", Compat.check(21, new HashSet<>(Arrays.asList("armeabi-v7a")), 30, Compat.parseAbis("arm64-v8a,armeabi-v7a,armeabi")) == null);
        check("tablette x86 sans traduction, appli arm : refusee", Compat.check(21, arm64, 30, Compat.parseAbis("x86_64,x86")) != null);
        check("tablette non lue : on ne bloque pas", Compat.check(30, arm64, -1, new ArrayList<>()) == null);
        check("noms d'Android", Compat.androidName(25).equals("7.1") && Compat.androidName(26).equals("8.0") && Compat.androidName(34).equals("14"));
        check("liste de processeurs : doublons et espaces ignores", Compat.parseAbis(" arm64-v8a, armeabi-v7a ,arm64-v8a\n").size() == 2);

        // Session pm
        check("decoupage : creation de session avec la taille totale", Compat.sessionCreate(12345).equals("pm install-create -r -S 12345"));
        check("decoupage : ecriture du morceau de base", Compat.sessionWrite(77, 0, 1000).equals("pm install-write -S 1000 77 base.apk /data/local/tmp/dt-envoi-0.apk"));
        check("decoupage : ecriture d'un 2e morceau avec nom unique", Compat.sessionWrite(77, 2, 55).equals("pm install-write -S 55 77 split_2.apk /data/local/tmp/dt-envoi-2.apk"));
        check("decoupage : validation, abandon, envoi et nettoyage", Compat.sessionCommit(77).equals("pm install-commit 77") && Compat.sessionAbandon(77).equals("pm install-abandon 77")
                && Compat.pushCommand(1, 9).equals("head -c 9 > /data/local/tmp/dt-envoi-1.apk") && Compat.cleanupCommand().contains("rm -f /data/local/tmp/dt-envoi-"));
        check("numero de session lu", Compat.parseSessionId("Success: created install session [1234567]\n") == 1234567);
        check("session refusee : -1", Compat.parseSessionId("Error: java.lang.SecurityException [12]") == -1 && Compat.parseSessionId("") == -1 && Compat.parseSessionId(null) == -1);

        // Messages en francais
        String[][] codes = {
            {"Failure [INSTALL_FAILED_OLDER_SDK]", "trop récente"},
            {"Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]", "Plus assez de place"},
            {"Failure [INSTALL_FAILED_VERSION_DOWNGRADE]", "version plus récente"},
            {"Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package x signatures do not match]", "signature différente"},
            {"Failure [INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract native libraries, res=-113]", "processeur"},
            {"Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]", "Installer via USB"},
            {"Failure [INSTALL_PARSE_FAILED_NO_CERTIFICATES]", "pas signée"},
            {"Failure [INSTALL_FAILED_MISSING_SPLIT]", "plusieurs fichiers"},
            {"Failure [INSTALL_FAILED_INVALID_APK]", "pas une appli valide"},
            {"Failure [INSTALL_FAILED_MISSING_FEATURE: feature x]", "fonction"},
            {"Failure [INSTALL_FAILED_TEST_ONLY]", "version de test"},
        };
        for (String[] c : codes) {
            String f = Compat.installError(c[0]);
            check("traduction " + c[0].replaceAll("Failure \\[(\\w+).*", "$1") + " -> " + f, f.contains(c[1]) && !f.contains("INSTALL_"));
        }
        check("erreur inconnue : texte garde, tronque", Compat.installError("Failure [BIZARRE]").startsWith("La tablette a refusé : ") && Compat.installError("").length() > 5);

        // Fiche de la tablette
        String out = "M=samsung\nN=SM-T510\nV=11\nS=30\nA=arm64-v8a\nANIM=1.0\nB=samsung\nD=gta3xlwifi\nL=arm64-v8a,armeabi-v7a,armeabi\nW=Physical size: 1200x1920\nWD=Physical density: 224\n===BAT\n  health: 2\n  level: 87\n===MEM\nMemTotal:        2889120 kB\nMemAvailable:     310000 kB\n===DF\n/dev/block/dm-6      51234560  41000000   10000000  81% /data\n===PKG\n47\n";
        Bilan b = Bilan.parse(out);
        StringBuilder fs = new StringBuilder();
        for (String[] r : b.fiche()) fs.append(r[0]).append('=').append(r[1]).append('|');
        System.out.println(fs);
        check("fiche : marque, modele, nom de code, Android, processeurs, RAM, stockage, batterie, ecran",
                fs.toString().contains("Marque=Samsung") && fs.toString().contains("Modèle=SM-T510") && fs.toString().contains("Nom de code=gta3xlwifi")
                        && fs.toString().contains("Android=11 (niveau d'API 30)") && fs.toString().contains("Processeur=arm64-v8a, armeabi-v7a, armeabi")
                        && fs.toString().contains("Mémoire vive (RAM)=2,8 Go") && fs.toString().contains("Stockage libre=") && fs.toString().contains("Batterie=87 %")
                        && fs.toString().contains("Écran=1200 x 1920 pixels, environ 10,") );
        check("fiche : abilist absente -> ancien champ A=", Bilan.parse("S=21\nA=armeabi-v7a\n").abis().equals(Arrays.asList("armeabi-v7a")));
        check("fiche vide : aucune ligne, pas de plantage", Bilan.parse("").fiche().isEmpty());
        check("fabricants USB", "Samsung".equals(UsbIds.vendor(0x04e8)) && UsbIds.vendor(0x1234) == null);
        System.out.println(fails == 0 ? "TOUT PASSE" : fails + " ECHEC(S)");
        System.exit(fails);
    }
}
