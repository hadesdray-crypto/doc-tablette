package fr.doctablette.logic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Ce qu'on lit dans un fichier .apk sans l'installer : version d'Android minimale (manifeste binaire)
 * et processeurs des bibliothèques natives (dossiers lib/&lt;abi&gt;/).
 */
public final class ApkInfo {
    /** Version minimale d'Android demandée, -1 si inconnue (ou absente du manifeste). */
    public int minSdk = -1;
    /** Vrai si le manifeste (AndroidManifest.xml) a été trouvé : sert à refuser un fichier qui n'est pas une appli. */
    public boolean hasManifest;
    /** Processeurs des bibliothèques natives, vide si l'appli est en pur Java/Kotlin. */
    public final Set<String> abis = new LinkedHashSet<>();

    private static final int ATTR_MIN_SDK = 0x0101020c;
    private static final int MAX_MANIFEST = 16 * 1024 * 1024;

    /** Lit le zip en une passe. Ne ferme pas le flux. */
    public static ApkInfo scan(InputStream in) throws IOException {
        ApkInfo r = new ApkInfo();
        ZipInputStream z = new ZipInputStream(in);
        ZipEntry e;
        while ((e = z.getNextEntry()) != null) {
            String n = e.getName();
            if (n.equals("AndroidManifest.xml")) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int k;
                while ((k = z.read(b)) > 0) {
                    bo.write(b, 0, k);
                    if (bo.size() > MAX_MANIFEST) throw new IOException("Manifeste trop gros");
                }
                r.hasManifest = true;
                r.minSdk = minSdkOf(bo.toByteArray());
            } else if (n.startsWith("lib/") && !e.isDirectory()) {
                int s = n.indexOf('/', 4);
                if (s > 4) r.abis.add(n.substring(4, s));
            }
        }
        return r;
    }

    /** Ajoute les informations d'un autre morceau de la même appli (appli en plusieurs fichiers). */
    public void merge(ApkInfo o) {
        if (o.minSdk > minSdk) minSdk = o.minSdk;
        hasManifest |= o.hasManifest;
        abis.addAll(o.abis);
    }

    // ------------------------------------------------------------------
    // Manifeste binaire Android (AXML)
    // ------------------------------------------------------------------
    private static int u16(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8);
    }

    private static int i32(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8) | ((b[p + 2] & 0xFF) << 16) | ((b[p + 3] & 0xFF) << 24);
    }

    /** minSdkVersion lu dans un manifeste binaire, -1 si absent ou illisible. Ne plante jamais. */
    public static int minSdkOf(byte[] x) {
        try {
            if (x.length < 16 || u16(x, 0) != 0x0003) return -1;
            int p = u16(x, 2); // fin de l'en-tête du fichier
            String[] strings = null;
            int[] resIds = new int[0];
            while (p + 8 <= x.length) {
                int type = u16(x, p), hs = u16(x, p + 2), size = i32(x, p + 4);
                if (size < 8 || p + size > x.length) break;
                if (type == 0x0001) {
                    strings = readPool(x, p);
                } else if (type == 0x0180) {
                    int n = (size - hs) / 4;
                    resIds = new int[n];
                    for (int i = 0; i < n; i++) resIds[i] = i32(x, p + hs + 4 * i);
                } else if (type == 0x0102 && strings != null) {
                    int nameIdx = i32(x, p + 20);
                    String el = nameIdx >= 0 && nameIdx < strings.length ? strings[nameIdx] : "";
                    if (el.equals("uses-sdk")) {
                        int attrStart = u16(x, p + 24), attrSize = u16(x, p + 26), attrCount = u16(x, p + 28);
                        for (int i = 0; i < attrCount; i++) {
                            int a = p + 16 + attrStart + i * attrSize;
                            int an = i32(x, a + 4);
                            boolean isMin;
                            if (an >= 0 && an < resIds.length && resIds[an] != 0) isMin = resIds[an] == ATTR_MIN_SDK;
                            else isMin = an >= 0 && an < strings.length && strings[an].equals("minSdkVersion");
                            if (!isMin) continue;
                            int dataType = x[a + 15] & 0xFF;
                            int data = i32(x, a + 16);
                            if (dataType >= 0x10 && dataType <= 0x1f) return data; // entier
                            return -1; // nom de version préliminaire (« O », « P »…) : inconnu
                        }
                        return -1;
                    }
                }
                p += size;
            }
        } catch (RuntimeException e) {
            return -1;
        }
        return -1;
    }

    private static String[] readPool(byte[] x, int p) {
        int hs = u16(x, p + 2), count = i32(x, p + 8), flags = i32(x, p + 16), start = i32(x, p + 20);
        boolean utf8 = (flags & 0x100) != 0;
        if (count < 0 || count > 1_000_000) return new String[0];
        String[] r = new String[count];
        for (int i = 0; i < count; i++) {
            int off = p + start + i32(x, p + hs + 4 * i);
            try {
                if (utf8) {
                    int q = off;
                    int l = x[q] & 0xFF;
                    q += (l & 0x80) != 0 ? 2 : 1; // longueur en caractères (ignorée)
                    int bl = x[q] & 0xFF;
                    if ((bl & 0x80) != 0) {
                        bl = ((bl & 0x7F) << 8) | (x[q + 1] & 0xFF);
                        q += 2;
                    } else q += 1;
                    r[i] = new String(x, q, bl, java.nio.charset.StandardCharsets.UTF_8);
                } else {
                    int l = u16(x, off);
                    int q = off + 2;
                    if ((l & 0x8000) != 0) {
                        l = ((l & 0x7FFF) << 16) | u16(x, q);
                        q += 2;
                    }
                    r[i] = new String(x, q, l * 2, java.nio.charset.StandardCharsets.UTF_16LE);
                }
            } catch (RuntimeException e) {
                r[i] = "";
            }
        }
        return r;
    }
}
