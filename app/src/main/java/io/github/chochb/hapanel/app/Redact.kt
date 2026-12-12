package io.github.chochb.hapanel

/**
 * Anonymisierung für den Diagnose-Bericht (ab 3.1b6): entfernt IP- und MAC-Adressen, E-Mail, Hostnamen in URLs und
 * Schlüssel/Tokens aus freiem Text (App-Log, Absturzberichte), bevor er die App verlässt. Die Integration prüft
 * dasselbe noch einmal (diagnostics.py), so dass der Download an ein öffentliches GitHub-Issue gehängt werden kann.
 */
object Redact {
    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+\b""") to "<email>",
        Regex("""\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""") to "<token>",
        Regex("""\b(https?|wss?)://[^\s/"'<>]+""") to "$1://<host>",
        Regex("""\b([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""") to "<mac>",
        Regex("""\b(?:[0-9A-Fa-f]{1,4}:){4,7}[0-9A-Fa-f]{1,4}\b""") to "<ip>",
        Regex("""(?<![\w:])(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*)?::(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*)?(?![\w:])""") to "<ip>",
        Regex("""(?<![\w.])(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?![\w.])""") to "<ip>",
        Regex("""\b[A-Za-z0-9_+/=-]{32,}\b""") to "<secret>",
    )

    fun text(s: String): String = rules.fold(s) { acc, (re, rep) -> re.replace(acc, rep) }
}
