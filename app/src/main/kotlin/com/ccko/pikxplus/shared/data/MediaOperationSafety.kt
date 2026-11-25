package com.ccko.pikxplus.shared.data

/** Pure matching rules used by [MediaOperations]; kept Android-independent for unit testing. */
internal object MediaOperationSafety {
    data class CopyAssociation<S, D>(val source: S, val destination: D)

    /**
     * Returns only the destination copies whose exact source identity was deleted.
     * Display names are deliberately not involved: multiple folders can contain files
     * with the same name.
     */
    fun <S, D, K> destinationsWithDeletedSources(
        copies: List<CopyAssociation<S, D>>,
        deletedSourceKeys: Set<K>,
        sourceKey: (S) -> K
    ): List<D> = copies
        .filter { association -> sourceKey(association.source) in deletedSourceKeys }
        .map { it.destination }

    /**
     * Verifies that a MediaStore volume belongs to the selected external-storage SAF tree.
     * Unknown volume identifiers and opaque document IDs fail closed.
     */
    fun isSameSafVolume(mediaStoreVolume: String?, treeRootDocumentId: String?): Boolean {
        if (mediaStoreVolume.isNullOrBlank() || treeRootDocumentId.isNullOrBlank()) return false
        val separator = treeRootDocumentId.indexOf(':')
        if (separator <= 0) return false
        val treeVolume = treeRootDocumentId.substring(0, separator)
        val expectedTreeVolume = when (mediaStoreVolume) {
            "external_primary" -> "primary"
            else -> mediaStoreVolume
        }
        return expectedTreeVolume.equals(treeVolume, ignoreCase = true)
    }

    /**
     * Resolves one SAF document without guessing between duplicate names.
     * The caller must know the target folder and the candidate's parent path must match.
     * A filename alone is never sufficient to identify a destructive target.
     */
    fun <T> findUniqueSafCandidate(
        targetDisplayName: String,
        targetRelativePath: String?,
        candidates: List<T>,
        displayName: (T) -> String,
        parentPath: (T) -> String?
    ): T? {
        val targetPath = normalizePath(targetRelativePath) ?: return null
        val sameName = candidates.filter { displayName(it) == targetDisplayName }
        if (sameName.isEmpty()) return null

        val matches = sameName.filter { normalizePath(parentPath(it)) == targetPath }
        return matches.singleOrNull()
    }

    private fun normalizePath(path: String?): String? {
        if (path.isNullOrBlank()) return null
        val segments = path.replace('\\', '/')
            .split('/')
            .filter { it.isNotBlank() && it != "." }
        if (segments.any { it == ".." }) return null
        return segments.joinToString("/").takeIf { it.isNotEmpty() }
    }
}
