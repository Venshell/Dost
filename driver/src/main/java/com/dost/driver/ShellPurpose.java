package com.dost.driver;

import android.content.Context;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain-language final purpose for a shell command, shown as the
 * approval card headline so a user who cannot read shell still knows
 * what they are approving. The agent's own {@code purpose} argument
 * wins when present; this classifier is the fallback for agents that
 * do not state one. Deterministic pattern matching only — it describes
 * the command, it never gates it (gating lives in policy/ApprovalGate).
 * Strings are localized resources (en / zh-CN / ko).
 */
final class ShellPurpose {
    private ShellPurpose() {
    }

    static String describe(Context ctx, String command) {
        String c = command == null ? "" : command.trim();
        String low = c.toLowerCase(Locale.ROOT);
        if (matches(low, "\\b(pm\\s+install|cmd\\s+package\\s+install)\\b"))
            return ctx.getString(R.string.shell_purpose_install);
        if (matches(low, "\\bpm\\s+uninstall\\b"))
            return ctx.getString(R.string.shell_purpose_uninstall, target(c, "uninstall"));
        if (matches(low, "\\brm\\s+-[a-z]*r") || matches(low, "(^|[;&|]\\s*)rm\\s"))
            return ctx.getString(R.string.shell_purpose_delete, lastToken(c));
        if (matches(low, "\\b(reboot|svc\\s+power)\\b"))
            return ctx.getString(R.string.shell_purpose_reboot);
        if (matches(low, "\\bsettings\\s+(put|delete)\\b"))
            return ctx.getString(R.string.shell_purpose_settings_write);
        if (matches(low, "\\bsettings\\s+(get|list)\\b"))
            return ctx.getString(R.string.shell_purpose_settings_read);
        if (matches(low, "\\b(pm\\s+grant|appops\\s+set)\\b"))
            return ctx.getString(R.string.shell_purpose_grant);
        if (matches(low, "\\blogcat\\b"))
            return ctx.getString(R.string.shell_purpose_logcat);
        if (matches(low, "\\bdumpsys\\b"))
            return ctx.getString(R.string.shell_purpose_dumpsys);
        if (matches(low, "\\bpm\\s+(list|path|dump)\\b"))
            return ctx.getString(R.string.shell_purpose_list_apps);
        if (matches(low, "\\bam\\s+force-stop\\b") || matches(low, "\\bkill(all)?\\b"))
            return ctx.getString(R.string.shell_purpose_stop_app, lastToken(c));
        if (matches(low, "\\b(am\\s+start|monkey\\b.*-p\\s)"))
            return ctx.getString(R.string.shell_purpose_open_app);
        if (matches(low, "\\binput\\s+(tap|swipe|text|keyevent|draganddrop)\\b"))
            return ctx.getString(R.string.shell_purpose_input);
        if (matches(low, "\\bscreencap\\b"))
            return ctx.getString(R.string.shell_purpose_screenshot);
        if (matches(low, "\\b(svc\\s+(wifi|data)|cmd\\s+wifi)\\b"))
            return ctx.getString(R.string.shell_purpose_network);
        if (matches(low, "\\bsetprop\\b"))
            return ctx.getString(R.string.shell_purpose_prop_write);
        if (matches(low, "\\bgetprop\\b"))
            return ctx.getString(R.string.shell_purpose_prop_read);
        if (matches(low, "(^|[;&|]\\s*)(cp|mv)\\s"))
            return ctx.getString(R.string.shell_purpose_copy_move);
        if (matches(low, "(^|[;&|]\\s*)(mkdir|touch)\\s"))
            return ctx.getString(R.string.shell_purpose_create_file);
        if (matches(low, "\\b(chmod|chown)\\b"))
            return ctx.getString(R.string.shell_purpose_permissions);
        if (matches(low, "(^|[;&|]\\s*)(cat|head|tail)\\s"))
            return ctx.getString(R.string.shell_purpose_read_file);
        if (matches(low, "(^|[;&|]\\s*)ls(\\s|$)"))
            return ctx.getString(R.string.shell_purpose_list_files);
        if (matches(low, "(^|[;&|]\\s*)(id|whoami|uname|date|getenforce)(\\s|;|$)"))
            return ctx.getString(R.string.shell_purpose_device_info);
        return ctx.getString(R.string.shell_purpose_generic);
    }

    private static boolean matches(String low, String regex) {
        return Pattern.compile(regex).matcher(low).find();
    }

    /** First non-flag token after the given verb, e.g. the package in "pm uninstall com.x". */
    private static String target(String command, String verb) {
        Matcher m = Pattern.compile("(?i)\\b" + verb + "\\b\\s+(.*)$").matcher(command);
        if (m.find()) {
            for (String tok : m.group(1).trim().split("\\s+")) {
                if (!tok.startsWith("-") && !tok.isEmpty()) return shorten(tok);
            }
        }
        return shorten(lastToken(command));
    }

    private static String lastToken(String command) {
        String[] toks = command.trim().split("\\s+");
        for (int i = toks.length - 1; i >= 0; i--) {
            String t = toks[i].replaceAll("[;|&]+$", "");
            if (!t.isEmpty() && !t.startsWith("-")) return shorten(t);
        }
        return "";
    }

    private static String shorten(String s) {
        return s.length() > 48 ? s.substring(0, 48) + "…" : s;
    }
}
