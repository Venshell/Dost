package com.dost.driver;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Version comparison for the GitHub-Releases update check. Dost
 * versionNames look like "0.1.0-m3.32" and release tags like
 * "v0.1.0-m3.32" (or plain "v0.2.0"). The milestone suffix is the
 * ordering that matters while the base version stays 0.1.0, so it is
 * compared after the numeric base. Pure logic, unit-tested; the
 * network fetch lives in the app shell and fails silently.
 */
public final class UpdateCheck {
    private UpdateCheck() {
    }

    private static final Pattern MILESTONE = Pattern.compile("m(\\d+)\\.(\\d+)");
    private static final Pattern BASE = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");

    /** Parsed version: base triple plus milestone (major, minor); -1 when absent. */
    static final class V {
        int a, b, c;
        int mMajor = -1, mMinor = -1;
    }

    static V parse(String s) {
        if (s == null) return null;
        V v = new V();
        Matcher base = BASE.matcher(s);
        if (base.find()) {
            v.a = Integer.parseInt(base.group(1));
            v.b = Integer.parseInt(base.group(2));
            v.c = Integer.parseInt(base.group(3));
        }
        Matcher m = MILESTONE.matcher(s);
        if (m.find()) {
            v.mMajor = Integer.parseInt(m.group(1));
            v.mMinor = Integer.parseInt(m.group(2));
        }
        if (!base.reset().find() && v.mMajor < 0) return null;
        return v;
    }

    /** Negative/zero/positive like Comparable; unparseable counts as oldest. */
    public static int compare(String x, String y) {
        V a = parse(x);
        V b = parse(y);
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        int d = Integer.compare(a.a, b.a);
        if (d != 0) return d;
        d = Integer.compare(a.b, b.b);
        if (d != 0) return d;
        d = Integer.compare(a.c, b.c);
        if (d != 0) return d;
        d = Integer.compare(a.mMajor, b.mMajor);
        if (d != 0) return d;
        return Integer.compare(a.mMinor, b.mMinor);
    }

    /** True when the release tag names a newer build than the installed one. */
    public static boolean isNewer(String releaseTag, String installedVersionName) {
        if (releaseTag == null || installedVersionName == null) return false;
        return compare(releaseTag, installedVersionName) > 0;
    }
}
