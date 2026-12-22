package fr.doctablette.logic;

/** Noms de fabricants d'après l'identifiant USB (utile quand la tablette n'a pas le débogage activé). */
public final class UsbIds {
    private UsbIds() {
    }

    /** Nom du fabricant, ou null s'il n'est pas dans la liste. */
    public static String vendor(int id) {
        switch (id) {
            case 0x04e8: return "Samsung";
            case 0x0b05: return "ASUS";
            case 0x18d1: return "Google";
            case 0x17ef: return "Lenovo";
            case 0x12d1: return "Huawei";
            case 0x2717: return "Xiaomi";
            case 0x1949: return "Amazon";
            case 0x0502: return "Acer";
            case 0x0bb4: return "HTC";
            case 0x1004: return "LG";
            case 0x054c: return "Sony";
            case 0x0e79: return "Archos";
            case 0x22b8: return "Motorola";
            case 0x0955: return "NVIDIA";
            case 0x22d9: return "Oppo";
            case 0x2a70: return "OnePlus";
            case 0x0930: return "Toshiba";
            case 0x413c: return "Dell";
            case 0x04c5: return "Fujitsu";
            case 0x2d95: return "Vivo";
            case 0x2a45: return "Meizu";
            case 0x1bbb: return "Alcatel / TCL";
            case 0x0fce: return "Sony Ericsson";
            case 0x05c6: return "Qualcomm";
            case 0x0e8d: return "MediaTek";
            case 0x2207: return "Rockchip";
            case 0x1f3a: return "Allwinner";
            case 0x1782: return "Unisoc";
            case 0x2b0e: return "Nokia / HMD";
            case 0x0489: return "Foxconn / Nokia";
            case 0x1d4d: return "Pegatron";
            default: return null;
        }
    }
}
