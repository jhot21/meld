package me.jhot.meld.service

/**
 * Validation and output parsing for `pm suspend` / `pm unsuspend`.
 *
 * The service runs as shell UID, so package names are validated before being
 * placed on a command line: only [A-Za-z0-9_.] and no leading '-' (which would
 * be read as an option).
 */
object PackageNames {

    private val VALID = Regex("^[A-Za-z0-9_.]+$")
    private val RESULT = Regex("^Package (\\S+) new suspended state: (true|false)$")

    fun isValid(name: String): Boolean =
        name.isNotEmpty() && !name.startsWith('-') && VALID.matches(name)

    /**
     * Returns [packages] split into chunks of [chunkSize] for one `pm` invocation each.
     * Rejects the whole call when any name is invalid, so a bad name never yields a
     * partial plan.
     */
    fun planChunks(packages: List<String>, chunkSize: Int): List<List<String>> {
        val invalid = packages.filterNot(::isValid)
        require(invalid.isEmpty()) { "Invalid package names: $invalid" }
        return packages.chunked(chunkSize)
    }

    /**
     * Returns the packages whose reported state in [pmOutput] equals [suspended].
     * Unrelated lines (errors, headers) are ignored.
     */
    fun parseConfirmed(pmOutput: String, suspended: Boolean): Set<String> =
        pmOutput.lineSequence()
            .map { it.trim() }
            .mapNotNull { line ->
                val match = RESULT.matchEntire(line) ?: return@mapNotNull null
                val name = match.groupValues[1]
                val state = match.groupValues[2].toBooleanStrict()
                if (state == suspended) name else null
            }
            .toSet()
}
