package com.perry.signalbubble;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.security.MessageDigest;

/**
 * Basic anti-tamper: the release build knows the SHA-256 of its own signing certificate (injected by CI).
 * If someone unpacks the APK, changes it and re-signs it, the certificate no longer matches and the app
 * refuses to give calls. A determined attacker can patch this check out; it raises the bar, nothing more.
 */
public final class Integrity {
    public static String certSha256(Signature s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray());
            StringBuilder sb = new StringBuilder(); for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    static Signature[] signatures(PackageInfo pi) {
        if (pi == null) return null;
        if (Build.VERSION.SDK_INT >= 28) return pi.signingInfo == null ? null : pi.signingInfo.getApkContentsSigners();
        return pi.signatures;
    }

    @SuppressWarnings("deprecation")
    static int flags() { return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES; }

    /** True when this copy of the app is signed with the expected key (always true for local test builds). */
    public static boolean genuine(Context c) {
        String expected = BuildConfig.EXPECTED_CERT_SHA256;
        if (expected == null || expected.isEmpty()) return true;
        try {
            Signature[] sigs = signatures(c.getPackageManager().getPackageInfo(c.getPackageName(), flags()));
            if (sigs == null) return false;
            for (Signature s : sigs) if (!expected.equalsIgnoreCase(certSha256(s))) return false;
            return sigs.length > 0;
        } catch (Exception e) { return false; }
    }

    /** True when a downloaded APK is signed with the same certificate as the running app. */
    public static boolean sameSigner(Context c, String apkPath) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo mine = pm.getPackageInfo(c.getPackageName(), flags());
            PackageInfo other = pm.getPackageArchiveInfo(apkPath, flags());
            if (other == null || !c.getPackageName().equals(other.packageName)) return false;
            Signature[] a = signatures(mine), b = signatures(other);
            if (a == null || b == null || a.length == 0 || a.length != b.length) return false;
            for (int i = 0; i < a.length; i++) if (!certSha256(a[i]).equals(certSha256(b[i]))) return false;
            return true;
        } catch (Exception e) { return false; }
    }
    private Integrity() {}
}
