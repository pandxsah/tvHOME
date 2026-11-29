package com.pandxsah.tvhome;

/** Pure Java ordering used by the updater and host-side tests. */
final class VersionOrder {
    static int compareVersions(String a, String b) {
        int dashA = a.indexOf('-'), dashB = b.indexOf('-');
        String coreA = dashA >= 0 ? a.substring(0, dashA) : a;
        String coreB = dashB >= 0 ? b.substring(0, dashB) : b;
        String preA = dashA >= 0 ? a.substring(dashA + 1) : "";
        String preB = dashB >= 0 ? b.substring(dashB + 1) : "";
        String[] ap = coreA.split("[^0-9]+");
        String[] bp = coreB.split("[^0-9]+");
        int len = Math.max(ap.length, bp.length);
        for (int i = 0; i < len; i++) {
            int av = numAt(ap, i);
            int bv = numAt(bp, i);
            if (av != bv) return av > bv ? 1 : -1;
        }
        // Same numbers: a version without a pre-release tag is newer than one with it.
        if (preA.isEmpty() && preB.isEmpty()) return 0;
        if (preA.isEmpty()) return 1;
        if (preB.isEmpty()) return -1;
        String[] pa = preA.split("[^0-9]+");
        String[] pb = preB.split("[^0-9]+");
        int pl = Math.max(pa.length, pb.length);
        for (int i = 0; i < pl; i++) {
            int av = numAt(pa, i);
            int bv = numAt(pb, i);
            if (av != bv) return av > bv ? 1 : -1;
        }
        return 0;
    }

    private static int numAt(String[] parts, int i) {
        try {
            if (i < parts.length && !parts[i].isEmpty()) return Integer.parseInt(parts[i]);
        } catch (NumberFormatException ignored) {
        }
        return 0;
    }

}
