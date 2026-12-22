package fr.doctablette.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compatibilité appli / tablette, commandes d'installation en plusieurs morceaux, et messages d'erreur en français. */
public final class Compat {
    private Compat() {
    }

    /** Nom d'Android pour un niveau d'API (« 7.1 » pour 25). */
    public static String androidName(int sdk) {
        switch (sdk) {
            case 19: return "4.4";
            case 20: return "4.4W";
            case 21: return "5.0";
            case 22: return "5.1";
            case 23: return "6.0";
            case 24: return "7.0";
            case 25: return "7.1";
            case 26: return "8.0";
            case 27: return "8.1";
            case 28: return "9";
            case 29: return "10";
            case 30: return "11";
            case 31: return "12";
            case 32: return "12L";
            case 33: return "13";
            case 34: return "14";
            case 35: return "15";
            case 36: return "16";
            default: return sdk <= 18 && sdk > 0 ? "4.x ou plus ancien (niveau " + sdk + ")" : "niveau " + sdk;
        }
    }

    /** Liste de processeurs « arm64-v8a,armeabi-v7a » en liste propre. */
    public static List<String> parseAbis(String s) {
        List<String> r = new ArrayList<>();
        if (s == null) return r;
        for (String t : s.split("[,\\s]+")) {
            t = t.trim();
            if (!t.isEmpty() && !r.contains(t)) r.add(t);
        }
        return r;
    }

    /**
     * Vérifie avant l'envoi. Renvoie null si l'appli peut s'installer, sinon une phrase claire en français.
     * appMinSdk &lt;= 0 : inconnu (on ne bloque pas). appAbis vide : pas de code natif (compatible partout).
     * devSdk &lt;= 0 ou devAbis vide : tablette non lue (on ne bloque pas sur ce point).
     */
    public static String check(int appMinSdk, Set<String> appAbis, int devSdk, List<String> devAbis) {
        if (appMinSdk > 0 && devSdk > 0 && appMinSdk > devSdk) {
            return "Cette appli demande Android " + androidName(appMinSdk) + ", la tablette a Android " + androidName(devSdk)
                    + " : elle ne peut pas l'installer.";
        }
        if (appAbis != null && !appAbis.isEmpty() && devAbis != null && !devAbis.isEmpty()) {
            boolean ok = false;
            for (String a : appAbis) if (devAbis.contains(a)) ok = true;
            if (!ok) {
                return "Cette appli est faite pour le processeur " + String.join(", ", appAbis) + ", la tablette a un processeur "
                        + String.join(", ", devAbis) + " : elle ne peut pas l'installer.";
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Installation en plusieurs morceaux : session « pm »
    // ------------------------------------------------------------------
    public static String tmpPath(int index) {
        return "/data/local/tmp/dt-envoi-" + index + ".apk";
    }

    public static String splitName(int index) {
        return index == 0 ? "base.apk" : "split_" + index + ".apk";
    }

    public static String sessionCreate(long totalBytes) {
        return "pm install-create -r -S " + totalBytes;
    }

    public static String sessionWrite(int sessionId, int index, long size) {
        return "pm install-write -S " + size + " " + sessionId + " " + splitName(index) + " " + tmpPath(index);
    }

    public static String sessionCommit(int sessionId) {
        return "pm install-commit " + sessionId;
    }

    public static String sessionAbandon(int sessionId) {
        return "pm install-abandon " + sessionId;
    }

    public static String pushCommand(int index, long size) {
        return "head -c " + size + " > " + tmpPath(index);
    }

    public static String cleanupCommand() {
        return "rm -f /data/local/tmp/dt-envoi-*.apk";
    }

    private static final Pattern SESSION = Pattern.compile("\\[(\\d+)\\]");

    /** Numéro de session dans « Success: created install session [1234] », -1 sinon. */
    public static int parseSessionId(String out) {
        if (out == null || !out.contains("Success")) return -1;
        Matcher m = SESSION.matcher(out);
        if (!m.find()) return -1;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------
    // Messages d'erreur d'installation, en français
    // ------------------------------------------------------------------
    private static final Map<String, String> ERRORS = new LinkedHashMap<>();

    static {
        ERRORS.put("VERSION_DOWNGRADE", "La tablette a déjà une version plus récente de cette appli.");
        ERRORS.put("UPDATE_INCOMPATIBLE", "Cette appli a une signature différente de celle déjà installée. Désinstallez d'abord l'ancienne (dans « Applis de la tablette »).");
        ERRORS.put("SIGNATURE", "Cette appli a une signature différente de celle déjà installée. Désinstallez d'abord l'ancienne (dans « Applis de la tablette »).");
        ERRORS.put("INCONSISTENT_CERTIFICATES", "Les morceaux de cette appli n'ont pas la même signature : le fichier est abîmé ou modifié.");
        ERRORS.put("NO_CERTIFICATES", "Cette appli n'est pas signée : la tablette la refuse.");
        ERRORS.put("INSUFFICIENT_STORAGE", "Plus assez de place sur la tablette. Libérez de la place puis réessayez.");
        ERRORS.put("OLDER_SDK", "Cette appli est trop récente pour la version d'Android de la tablette.");
        ERRORS.put("DEPRECATED_SDK_VERSION", "Cette appli est trop ancienne : cette version d'Android refuse de l'installer.");
        ERRORS.put("NEWER_SDK", "Cette appli est trop ancienne pour la version d'Android de la tablette.");
        ERRORS.put("NO_MATCHING_ABIS", "Cette appli n'est pas compatible avec le processeur de la tablette.");
        ERRORS.put("CPU_ABI_INCOMPATIBLE", "Cette appli n'est pas compatible avec le processeur de la tablette.");
        ERRORS.put("MISSING_FEATURE", "La tablette n'a pas une fonction dont l'appli a besoin (par exemple un appareil photo ou le GPS).");
        ERRORS.put("MISSING_SHARED_LIBRARY", "Il manque sur la tablette un composant dont l'appli a besoin.");
        ERRORS.put("MISSING_SPLIT", "Il manque un morceau de l'appli : elle est livrée en plusieurs fichiers et tous sont nécessaires.");
        ERRORS.put("ALREADY_EXISTS", "Cette appli est déjà installée.");
        ERRORS.put("DUPLICATE_PACKAGE", "Cette appli est déjà installée.");
        ERRORS.put("TEST_ONLY", "Cette appli est une version de test : la tablette la refuse.");
        ERRORS.put("CONFLICTING_PROVIDER", "Cette appli est en conflit avec une autre appli déjà installée.");
        ERRORS.put("USER_RESTRICTED", "La tablette demande une autorisation : touchez « Installer » si une fenêtre s'affiche sur la tablette, ou activez « Installer via USB » dans les options pour développeurs (Xiaomi, Oppo, Vivo).");
        ERRORS.put("VERIFICATION_FAILURE", "La tablette a refusé l'appli lors de sa vérification de sécurité (Play Protect).");
        ERRORS.put("VERIFICATION_TIMEOUT", "La vérification de sécurité de la tablette a pris trop de temps. Réessayez.");
        ERRORS.put("ABORTED", "L'installation a été annulée sur la tablette.");
        ERRORS.put("MEDIA_UNAVAILABLE", "Le stockage de la tablette n'est pas disponible.");
        ERRORS.put("INVALID_INSTALL_LOCATION", "L'emplacement d'installation demandé par l'appli n'est pas possible sur cette tablette.");
        ERRORS.put("NO_SHARED_USER", "Cette appli dépend d'une autre appli absente de la tablette.");
        ERRORS.put("SHARED_USER_INCOMPATIBLE", "Cette appli est incompatible avec une appli déjà installée.");
        ERRORS.put("DEXOPT", "La tablette n'a pas réussi à préparer l'appli (manque de place ou fichier abîmé).");
        ERRORS.put("INVALID_APK", "Le fichier n'est pas une appli valide.");
        ERRORS.put("NOT_APK", "Le fichier n'est pas une appli valide.");
        ERRORS.put("MANIFEST_MALFORMED", "Le fichier n'est pas une appli valide (description abîmée).");
        ERRORS.put("BAD_MANIFEST", "Le fichier n'est pas une appli valide (description abîmée).");
        ERRORS.put("PARSE", "Le fichier n'est pas une appli valide.");
        ERRORS.put("PERMISSION_MODEL_DOWNGRADE", "La tablette a déjà une version plus récente de cette appli.");
        ERRORS.put("INSTALL_PACKAGES", "La tablette refuse les installations par câble. Activez « Installer via USB » dans les options pour développeurs.");
    }

    /** Traduit la réponse « Failure [INSTALL_FAILED_…] » de la tablette. */
    public static String installError(String out) {
        String o = out == null ? "" : out.trim();
        for (Map.Entry<String, String> e : ERRORS.entrySet()) {
            if (o.contains(e.getKey())) return e.getValue();
        }
        if (o.isEmpty()) return "La tablette n'a donné aucune réponse.";
        if (o.length() > 200) o = o.substring(0, 200) + "…";
        return "La tablette a refusé : " + o;
    }
}
