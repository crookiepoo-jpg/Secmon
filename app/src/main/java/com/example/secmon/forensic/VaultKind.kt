package com.example.secmon.forensic

/**
 * Guesses the catalog kind for a file being imported into the vault, from its name.
 * Pure string logic (no Android), so it is covered by unit tests. Unknown files are
 * "artifact", the same kind case collection uses, so they are never auto-pruned.
 */
object VaultKind {
    /** Every kind the catalog uses, in the order the Vault screen shows them. */
    val ALL = listOf("artifact", "bundle", "report", "evidence", "snapshot", "crash")

    fun infer(name: String): String {
        val n = name.lowercase()
        val ext = n.substringAfterLast('.', "")
        return when {
            "crash" in n -> "crash"
            "bundle" in n -> "bundle"
            "report" in n || ext == "html" || ext == "htm" -> "report"
            "evidence" in n || ext == "pcap" || ext == "pcapng" -> "evidence"
            n.startsWith("devicebook-") || n.startsWith("score-") ||
                n.startsWith("connections-") || n.startsWith("selftest-") ||
                "snapshot" in n -> "snapshot"
            else -> "artifact"
        }
    }

    /** True when [kind] is one the catalog knows; used to reject typos on import. */
    fun isKnown(kind: String): Boolean = kind in ALL
}
