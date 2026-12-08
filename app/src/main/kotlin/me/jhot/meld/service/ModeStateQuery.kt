package me.jhot.meld.service

/** Pure query logic behind [ModeStateProvider], kept apart from Android classes so it is JVM-testable. */
class ModeStateQuery(
    private val repo: ModeRepository,
    private val isSharingEnabled: () -> Boolean,
    private val blocked: () -> Collection<String>,
) {
    /**
     * Values for the URI path segment [path]: `modes` (all non-default modes), `active` (modes
     * in effect), or `blocked` (packages Meld has actually suspended). Returns null for an unknown
     * path; throws [SecurityException] when sharing is off.
     */
    suspend fun names(path: String): List<String>? {
        if (!isSharingEnabled()) throw SecurityException("Mode sharing is disabled")
        return when (path) {
            PATH_MODES -> repo.allModeNames()
            PATH_ACTIVE -> repo.effectiveModeNames()
            PATH_BLOCKED -> blocked().sorted()
            else -> null
        }
    }

    companion object {
        const val PATH_MODES = "modes"
        const val PATH_ACTIVE = "active"
        const val PATH_BLOCKED = "blocked"
        const val COLUMN_NAME = "name"
        const val COLUMN_PACKAGE = "package"

        fun columnFor(path: String): String = if (path == PATH_BLOCKED) COLUMN_PACKAGE else COLUMN_NAME
    }
}
