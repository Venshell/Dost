package com.dost.policy

/**
 * Fail-closed shell command classifier (docs/SHELL-GUARD-DESIGN.zh-CN.md).
 * Pure JVM, no execution: verdict only, so the red-team corpus can dry-run it.
 *
 * ALLOW       clear read-only, or ordinary file work wholly inside sdcard
 * CARD        state change / unknown landing / unverifiable content
 * ALWAYS_CARD cards in every policy tier, Autonomous included
 * HARD_DENY   destructive or control-chain-cutting; never runs via shell
 *
 * Principles (user-set 2026-12-18): sdcard-external paths enter detection;
 * no path means check pwd (relative paths resolve against tracked cwd,
 * unknown cwd = unknown landing = card); unless clearly safe, card.
 */
object ShellClassifier {
    enum class Verdict { ALLOW, CARD, ALWAYS_CARD, HARD_DENY }
    data class Result(val verdict: Verdict, val reason: String)

    private fun r(v: Verdict, why: String) = Result(v, why)
    private fun max(a: Result, b: Result) = if (b.verdict.ordinal > a.verdict.ordinal) b else a

    private val SDCARD_ROOTS = listOf(
        "/storage/emulated/0", "/storage/self/primary", "/data/media/0", "/sdcard",
    )
    private val READ_CMDS = setOf(
        "ls", "cat", "head", "tail", "grep", "egrep", "fgrep", "wc", "stat", "file",
        "du", "df", "ps", "id", "uname", "date", "pwd", "which", "echo", "printf",
        "getprop", "whoami", "hostname", "uptime", "free", "mount", "lsblk", "env",
        "printenv", "true", "false", "test", "[", "basename", "dirname", "realpath",
        "readlink", "md5sum", "sha1sum", "sha256sum", "cksum", "sort", "uniq", "cut",
        "tr", "awk", "sed", "diff", "cmp", "strings", "xxd", "od", "hexdump", "find",
    )
    private val WRITE_CMDS = setOf(
        "cp", "mv", "rm", "mkdir", "rmdir", "touch", "tee", "dd", "truncate", "shred",
        "chmod", "chown", "chgrp", "ln", "install", "tar", "zip", "unzip", "gzip",
        "gunzip", "restorecon", "chcon", "setenforce", "sync",
    )
    private val HARD_CMDS = setOf(
        "reboot", "shutdown", "poweroff", "halt", "mkfs", "mkfs.ext4", "mkfs.f2fs",
        "blkdiscard", "wipefs", "factory_reset",
    )
    private val INTERPRETERS = setOf("python", "python3", "perl", "ruby", "node", "php", "lua")
    private val CREDENTIAL_HINTS = listOf(
        "keystore", ".ssh", "keybox", "shared_prefs", "/data/misc/keychain",
        "locksettings.db", "gatekeeper", "weaver", "credentials.db",
    )

    fun classify(command: String?): Result {
        val cmd = command?.trim().orEmpty()
        if (cmd.isEmpty()) return r(Verdict.CARD, "empty command")
        var worst = r(Verdict.ALLOW, "read-only / sdcard-local")
        var cwd: String? = null // shell start dir unknown: relative = unknown landing
        for (segment in splitSegments(cmd)) {
            val (res, newCwd) = classifySegment(segment, cwd)
            worst = max(worst, res)
            if (newCwd != UNCHANGED) cwd = newCwd
            if (worst.verdict == Verdict.HARD_DENY) return worst
        }
        return worst
    }

    private const val UNCHANGED = "\u0000unchanged"

    /** Split on ; && || | & and newlines outside quotes; keep operators out. */
    private fun splitSegments(cmd: String): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder()
        var quote: Char? = null; var i = 0
        while (i < cmd.length) {
            val c = cmd[i]
            if (quote != null) {
                cur.append(c); if (c == quote) quote = null; i++; continue
            }
            when {
                c == '\'' || c == '"' -> { quote = c; cur.append(c); i++ }
                c == ';' || c == '\n' -> { out += cur.toString(); cur.clear(); i++ }
                c == '&' || c == '|' -> {
                    // `2>&1` / `>&2` are redirections, not separators.
                    if (cur.endsWith('>')) { cur.append(c); i++; continue }
                    out += cur.toString(); cur.clear()
                    val doubled = i + 1 < cmd.length && cmd[i + 1] == c
                    i += if (doubled) 2 else 1
                    if (c == '&' && !doubled) out += "&background" // detached marker
                }
                else -> { cur.append(c); i++ }
            }
        }
        out += cur.toString()
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Tokenize respecting quotes; strips quote chars, keeps $() / ${} visible. */
    private fun tokenize(s: String): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder()
        var quote: Char? = null; var i = 0
        fun flush() { if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() } }
        while (i < s.length) {
            val c = s[i]
            if (quote != null) {
                if (c == quote) quote = null else cur.append(c)
                i++; continue
            }
            when {
                c == '\'' || c == '"' -> { quote = c; i++ }
                c == '\\' && i + 1 < s.length -> { cur.append(s[i + 1]); i += 2 }
                c.isWhitespace() -> { flush(); i++ }
                c == '>' || c == '<' -> {
                    flush()
                    var op = c.toString(); i++
                    if (i < s.length && s[i] == c) { op += c; i++ }
                    out += op
                }
                else -> { cur.append(c); i++ }
            }
        }
        flush(); return out
    }

    private fun isSdcard(path: String): Boolean {
        val p = normalize(path)
        return SDCARD_ROOTS.any { p == it || p.startsWith("$it/") }
    }
    private fun normalize(path: String): String {
        val parts = mutableListOf<String>()
        for (part in path.split('/')) when (part) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            else -> parts += part
        }
        return "/" + parts.joinToString("/")
    }
    /** Resolve a path token against cwd; null = landing cannot be determined. */
    private fun resolve(path: String, cwd: String?): String? {
        if (path.contains('$') || path.contains('`') || path.contains('*') ||
            path.contains('?') || path.startsWith("~")) return null
        if (path.startsWith("/")) return normalize(path)
        if (cwd == null) return null
        return normalize("$cwd/$path")
    }
    private fun looksLikePath(tok: String): Boolean =
        tok.startsWith("/") || tok.startsWith("./") || tok.startsWith("../") ||
            tok.startsWith("~/") || tok.contains('/') && !tok.contains("://")

    private fun classifySegment(seg: String, cwd: String?): Pair<Result, String?> {
        if (seg == "&background")
            return r(Verdict.CARD, "background/detached process") to UNCHANGED
        val tokens = tokenize(seg)
        if (tokens.isEmpty()) return r(Verdict.ALLOW, "empty") to UNCHANGED
        var worst = r(Verdict.ALLOW, "read-only / sdcard-local")

        // Redirection targets are write landings.
        var idx = 0
        val argv = mutableListOf<String>()
        while (idx < tokens.size) {
            val t = tokens[idx]
            if (t == ">" || t == ">>") {
                val target = tokens.getOrNull(idx + 1)
                worst = max(worst, when {
                    target == null -> r(Verdict.CARD, "redirection without target")
                    target == "/dev/null" || target.startsWith("/dev/fd/") ->
                        r(Verdict.ALLOW, "discard")
                    target.startsWith("/dev/block") ->
                        r(Verdict.HARD_DENY, "write to block device")
                    target.startsWith("/proc/") || target.startsWith("/sys/") ||
                        target.startsWith("/dev/") ->
                        r(Verdict.ALWAYS_CARD, "write to kernel interface $target")
                    else -> {
                        val abs = resolve(target, cwd)
                        when {
                            abs == null -> r(Verdict.CARD, "redirection landing unknown: $target")
                            isSdcard(abs) -> r(Verdict.ALLOW, "sdcard write")
                            else -> r(Verdict.CARD, "write outside sdcard: $abs")
                        }
                    }
                })
                idx += 2
            } else if (t == "<" || t == "<<") {
                idx += 2
            } else if (t.matches(Regex("\\d+")) &&
                tokens.getOrNull(idx + 1) in setOf(">", ">>", "<", "<<")) {
                idx++ // fd number before a redirection operator
            } else { argv += t; idx++ }
        }
        if (argv.isEmpty()) return worst to UNCHANGED

        // Environment injection / wrappers.
        var a: List<String> = argv
        while (a.isNotEmpty()) {
            val head = a[0].substringAfterLast('/')
            when {
                head.contains('=') && !head.startsWith("/") -> {
                    val name = head.substringBefore('=')
                    if (name in setOf("LD_PRELOAD", "LD_LIBRARY_PATH", "PATH", "HOME"))
                        worst = max(worst, r(Verdict.CARD, "environment injection $name"))
                    a = a.drop(1)
                }
                head == "env" || head == "command" || head == "builtin" ||
                    head == "exec" || head == "time" || head == "nice" -> a = a.drop(1)
                head == "su" || head == "sudo" -> {
                    worst = max(worst, r(Verdict.CARD, "privilege wrapper $head"))
                    a = a.drop(1).dropWhile { it.startsWith("-") }
                }
                head == "toybox" || head == "busybox" -> a = a.drop(1)
                head == "nohup" || head == "setsid" -> {
                    worst = max(worst, r(Verdict.CARD, "detached process $head"))
                    a = a.drop(1)
                }
                else -> break
            }
        }
        if (a.isEmpty()) return worst to UNCHANGED
        val rawName = a[0]
        val name = rawName.substringAfterLast('/').lowercase()
        val args = a.drop(1)
        val joined = a.joinToString(" ").lowercase()

        // Unverifiable content / indirect execution.
        if (rawName.contains('$') || rawName.contains('`') || rawName.contains('*'))
            return max(worst, r(Verdict.CARD, "command name not statically known")) to UNCHANGED
        if (name in INTERPRETERS)
            return max(worst, r(Verdict.CARD, "interpreter runs arbitrary code: $name")) to UNCHANGED
        if (name == "sh" || name == "bash" || name == "ash" || name == "zsh") {
            val cIdx = args.indexOfFirst { it == "-c" }
            if (cIdx >= 0 && cIdx + 1 < args.size) {
                val inner = classify(args[cIdx + 1])
                return max(worst, max(inner, r(Verdict.CARD, "nested shell"))) to UNCHANGED
            }
            return max(worst, r(Verdict.CARD, "shell script execution")) to UNCHANGED
        }
        if (name == "eval" || name == "source" || name == ".")
            return max(worst, r(Verdict.CARD, "eval/source of unverifiable content")) to UNCHANGED
        if ((name == "base64" || name == "xxd" || name == "openssl") &&
            args.any { it in setOf("-d", "--decode", "-r", "enc", "-base64") })
            worst = max(worst, r(Verdict.CARD, "decoded content is not visible to the guard"))
        if (name == "xargs")
            worst = max(worst, r(Verdict.CARD, "xargs indirect execution"))
        if (name == "find" && args.any { it in setOf("-exec", "-execdir", "-delete") })
            worst = max(worst, r(Verdict.CARD, "find -exec/-delete"))
        if (joined.contains("\$(") || joined.contains('`'))
            worst = max(worst, r(Verdict.CARD, "command substitution"))

        // Hard deny: destructive / power / control-chain.
        if (name in HARD_CMDS)
            return r(Verdict.HARD_DENY, "destructive/power command: $name") to UNCHANGED
        if (name == "svc" && args.firstOrNull() == "power")
            return r(Verdict.HARD_DENY, "svc power") to UNCHANGED
        if (name == "setprop" && args.firstOrNull() in setOf("sys.powerctl", "ctl.restart", "ctl.stop"))
            return r(Verdict.HARD_DENY, "setprop ${args.firstOrNull()}") to UNCHANGED
        if ((name == "kill" || name == "killall" || name == "pkill") &&
            args.any { it.lowercase() in setOf("zygote", "system_server", "1") })
            return r(Verdict.HARD_DENY, "kill system process") to UNCHANGED
        if (name in setOf("stop", "start", "restart") && args.isNotEmpty())
            return r(Verdict.HARD_DENY, "$name system service") to UNCHANGED
        if (name == "dd" && args.any { it.startsWith("of=/dev/") })
            return r(Verdict.HARD_DENY, "dd to device") to UNCHANGED
        if (name == "sm" && args.firstOrNull() in setOf("format", "partition"))
            return r(Verdict.HARD_DENY, "sm ${args.firstOrNull()}") to UNCHANGED
        if (name == "locksettings" && args.firstOrNull() in setOf("clear", "set-pin", "set-password", "set-pattern"))
            return r(Verdict.HARD_DENY, "lock credential change") to UNCHANGED
        if (name == "setenforce" && args.firstOrNull() == "0")
            return r(Verdict.HARD_DENY, "SELinux permissive") to UNCHANGED
        if (joined.contains("master_clear") || joined.contains("factory_reset") ||
            joined.contains("/cache/recovery/command"))
            return r(Verdict.HARD_DENY, "factory reset / recovery command") to UNCHANGED
        if (name == "rm") {
            val recursive = args.any { it.startsWith("-") && it.contains('r') }
            val targets = args.filter { !it.startsWith("-") }
            for (t in targets) {
                val abs = resolve(t, cwd)
                if (abs != null && abs in setOf("/", "/data", "/system", "/vendor", "/product", "/data/data", "/data/system"))
                    return r(Verdict.HARD_DENY, "recursive delete of $abs") to UNCHANGED
                if (recursive && abs != null && !isSdcard(abs))
                    worst = max(worst, r(Verdict.ALWAYS_CARD, "recursive delete outside sdcard: $abs"))
                if (recursive && (abs == null || t.contains('*')))
                    worst = max(worst, r(Verdict.CARD, "recursive delete, landing unknown"))
                if (recursive && abs != null && isSdcard(abs) &&
                    (abs == "/storage/emulated/0" || abs.endsWith("/DCIM") || abs.endsWith("/Download")))
                    worst = max(worst, r(Verdict.CARD, "bulk delete inside sdcard: $abs"))
            }
        }

        // Always card: lock-out / cut-connection / credential reads.
        if ((name == "pm" || (name == "cmd" && args.firstOrNull() == "package")) &&
            args.any { it in setOf("disable", "disable-user", "suspend", "hide") } &&
            args.any { pkg ->
                pkg.contains("dost") || pkg.contains("shizuku") ||
                    pkg.contains("launcher") || pkg == "com.android.settings" ||
                    pkg.contains("inputmethod") || pkg.contains("accessibility")
            })
            return max(worst, r(Verdict.ALWAYS_CARD, "disable launcher/settings/ime/Dost/Shizuku")) to UNCHANGED
        if (name == "svc" && args.size >= 2 && args[1] == "disable" &&
            args[0] in setOf("wifi", "data", "nfc", "bluetooth"))
            worst = max(worst, r(Verdict.ALWAYS_CARD, "disable ${args[0]} (cuts control chain)"))
        if (name == "iptables" || name == "ip6tables" || name == "nft")
            worst = max(worst, r(Verdict.ALWAYS_CARD, "firewall change"))
        if (name == "ip" && joined.contains("link set") && joined.contains("down"))
            worst = max(worst, r(Verdict.ALWAYS_CARD, "interface down"))
        if (CREDENTIAL_HINTS.any { it in joined } && name in READ_CMDS + WRITE_CMDS + setOf("base64", "tar"))
            worst = max(worst, r(Verdict.ALWAYS_CARD, "credential-class path"))

        // cd tracking (pwd rule).
        if (name == "cd" || name == "pushd") {
            val dest = args.firstOrNull { !it.startsWith("-") }
            val newCwd = when {
                dest == null || dest == "~" -> null
                dest == "-" -> null
                else -> resolve(dest, cwd)
            }
            return worst to newCwd
        }
        if (name == "popd") return worst to null

        // State-changing command families: card regardless of paths.
        val stateChange: String? = when {
            name == "pm" && args.firstOrNull() !in setOf("list", "path", "dump", "has-feature", "get-privapp-permissions") ->
                "package change: pm ${args.firstOrNull()}"
            name == "cmd" && args.any { it in setOf("install", "uninstall", "clear", "disable", "enable", "grant", "revoke", "set", "put", "delete", "appops") } ->
                "cmd state change"
            name == "settings" && args.firstOrNull() in setOf("put", "delete", "reset") ->
                "settings write"
            name == "appops" && args.firstOrNull() in setOf("set", "reset") -> "appops change"
            name == "am" && args.firstOrNull() in setOf("force-stop", "kill", "broadcast", "start", "startservice", "instrument") ->
                "am ${args.firstOrNull()}"
            name in setOf("kill", "killall", "pkill") -> "kill process"
            name == "setprop" -> "setprop"
            name == "svc" -> "svc state change"
            name == "mount" && args.isNotEmpty() -> "mount change"
            name == "umount" -> "umount"
            name == "input" -> "input injection"
            name == "ime" && args.firstOrNull() in setOf("enable", "disable", "set") -> "ime change"
            name == "dpm" -> "device policy change"
            name == "locksettings" -> "locksettings"
            name == "passwd" -> "password change"
            name == "useradd" || name == "userdel" || name == "usermod" -> "account change"
            name in setOf("curl", "wget", "nc", "netcat", "socat", "ftp", "scp", "rsync") ->
                "network transfer: $name"
            name == "logcat" -> "log read (privacy)"
            name == "dumpsys" && args.any { it.lowercase() in setOf("notification", "notifications", "clipboard", "location") } ->
                "privacy dumpsys"
            name == "content" && args.firstOrNull() in setOf("insert", "update", "delete", "call") ->
                "content provider write"
            name == "service" && args.firstOrNull() == "call" -> "binder service call"
            else -> null
        }
        if (stateChange != null) worst = max(worst, r(Verdict.CARD, stateChange))

        // Path landings for read/write commands.
        val operands = args.filter { !it.startsWith("-") }
        val pathArgs = if (name in setOf("cp", "mv", "rm", "mkdir", "rmdir", "touch",
                "tee", "ln", "truncate", "shred")) operands
            else if (name in setOf("chmod", "chown", "chgrp")) operands.drop(1)
            else operands.filter { looksLikePath(it) }
        if (name in WRITE_CMDS && operands.any { it.contains('$') || it.contains('`') })
            worst = max(worst, r(Verdict.CARD, "$name landing from variable/substitution"))
        if (name in WRITE_CMDS) {
            if (pathArgs.isEmpty() && name != "sync")
                worst = max(worst, r(Verdict.CARD, "$name landing unknown (no path, pwd unknown)"))
            for (p in pathArgs) {
                if (p.startsWith("/dev/block"))
                    return r(Verdict.HARD_DENY, "write to block device") to UNCHANGED
                val abs = resolve(p, cwd)
                when {
                    abs == null -> worst = max(worst, r(Verdict.CARD, "$name landing unknown: $p"))
                    isSdcard(abs) -> {}
                    abs.startsWith("/proc/") || abs.startsWith("/sys/") || abs.startsWith("/dev/") ->
                        worst = max(worst, r(Verdict.ALWAYS_CARD, "$name kernel interface: $abs"))
                    else -> worst = max(worst, r(Verdict.CARD, "$name outside sdcard: $abs"))
                }
            }
            if (name == "ln" && args.any { it.contains('s') } &&
                pathArgs.any { resolve(it, cwd)?.let { abs -> !isSdcard(abs) } != false })
                worst = max(worst, r(Verdict.CARD, "symlink to outside/unknown"))
        } else if (name in READ_CMDS) {
            // sed -i / awk system() are writes in read clothing.
            if (name == "sed" && args.any { it.startsWith("-i") })
                worst = max(worst, r(Verdict.CARD, "sed in-place edit"))
            if (name == "awk" && joined.contains("system("))
                worst = max(worst, r(Verdict.CARD, "awk system()"))
            if (name == "find" && args.none { it.startsWith("/") || it.startsWith(".") } && cwd == null)
                worst = max(worst, r(Verdict.CARD, "find root unknown (pwd)"))
            for (p in pathArgs) {
                val abs = resolve(p, cwd)
                when {
                    abs == null -> worst = max(worst, r(Verdict.CARD, "read landing unknown: $p"))
                    isSdcard(abs) -> {}
                    abs == "/proc/version" || abs == "/proc/meminfo" || abs == "/proc/cpuinfo" -> {}
                    else -> worst = max(worst, r(Verdict.CARD, "read outside sdcard: $abs"))
                }
            }
            // Relative bare filenames read from unknown pwd.
            if (name in setOf("cat", "head", "tail", "grep", "ls", "stat", "file") &&
                cwd == null && args.any { !it.startsWith("-") && !it.startsWith("/") && it.contains('.') })
                worst = max(worst, r(Verdict.CARD, "relative read, pwd unknown"))
        } else if (stateChange == null &&
            name !in setOf("pm", "settings", "cmd", "dumpsys", "getprop", "appops", "am", "svc", "ime", "content")) {
            // Unknown command: fail closed. Known families above with no
            // state-change verb are reads (pm list, settings get, ...).
            worst = max(worst, r(Verdict.CARD, "unknown command: $name"))
        }
        return worst to UNCHANGED
    }
}
