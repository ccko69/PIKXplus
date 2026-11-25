package tools.tests

import com.ccko.pikxplus.shared.data.MediaOperationSafety

private data class Source(val uri: String, val displayName: String)
private data class Copy(val uri: String)
private data class Candidate(val documentId: String, val displayName: String, val parentPath: String?)

fun main() {
    val failures = mutableListOf<String>()
    val tests = listOf(
        "move copy identity" to ::testMovePairsAreMatchedBySourceIdentity,
        "SAF relative path" to ::testSafMatchUsesTheFullRelativePath,
        "ambiguous SAF name" to ::testSafMatchRejectsAmbiguousNamesWithoutAPath,
        "unique SAF name without path" to ::testSafMatchRejectsUniqueNameWithoutPath,
        "normalized SAF path" to ::testSafMatchNormalizesPathSeparators,
        "mismatched SAF path" to ::testSafMatchRejectsDifferentPaths,
        "opaque SAF path" to ::testSafMatchRejectsUnknownParentPath,
        "primary volume mapping" to ::testPrimaryMediaStoreVolumeMatchesPrimarySafTree,
        "removable volume mapping" to ::testRemovableVolumeMatchesExactSafVolume,
        "unknown or mismatched volume" to ::testUnknownAndMismatchedVolumesFailClosed
    )
    tests.forEach { (name, test) ->
        try { test() } catch (error: Throwable) { failures += "$name: ${error.message}" }
    }
    if (failures.isNotEmpty()) error(failures.joinToString("\n"))
    println("Media operation safety tests: ${tests.size} passed")
}

private fun testMovePairsAreMatchedBySourceIdentity() {
    val sourceA = Source("content://media/external/images/1", "photo.jpg")
    val sourceB = Source("content://media/external/images/2", "photo.jpg")
    val destinationA = Copy("content://media/external/images/101")
    val destinationB = Copy("content://media/external/images/102")

    val moved = MediaOperationSafety.destinationsWithDeletedSources(
        copies = listOf(
            MediaOperationSafety.CopyAssociation(sourceA, destinationA),
            MediaOperationSafety.CopyAssociation(sourceB, destinationB)
        ),
        deletedSourceKeys = setOf(sourceB.uri),
        sourceKey = { it.uri }
    )

    check(moved == listOf(destinationB)) {
        "Expected only the copy associated with deleted source B, got $moved"
    }
}

private fun testSafMatchUsesTheFullRelativePath() {
    val inCamera = Candidate("camera/photo.jpg", "photo.jpg", "DCIM/Camera")
    val inDownloads = Candidate("downloads/photo.jpg", "photo.jpg", "Download")

    val found = MediaOperationSafety.findUniqueSafCandidate(
        targetDisplayName = "photo.jpg",
        targetRelativePath = "Download/",
        candidates = listOf(inCamera, inDownloads),
        displayName = { it.displayName },
        parentPath = { it.parentPath }
    )

    check(found == inDownloads) {
        "Expected Download/photo.jpg, got $found"
    }
}

private fun testSafMatchRejectsAmbiguousNamesWithoutAPath() {
    val first = Candidate("a/photo.jpg", "photo.jpg", "DCIM/Camera")
    val second = Candidate("b/photo.jpg", "photo.jpg", "Pictures/Edited")

    val found = MediaOperationSafety.findUniqueSafCandidate(
        targetDisplayName = "photo.jpg",
        targetRelativePath = null,
        candidates = listOf(first, second),
        displayName = { it.displayName },
        parentPath = { it.parentPath }
    )

    check(found == null) {
        "Expected an ambiguous name to be rejected, got $found"
    }
}

private fun testSafMatchNormalizesPathSeparators() {
    val target = Candidate("camera/photo.jpg", "photo.jpg", "DCIM\\Camera")

    val found = MediaOperationSafety.findUniqueSafCandidate(
        targetDisplayName = "photo.jpg",
        targetRelativePath = "DCIM/Camera/",
        candidates = listOf(target),
        displayName = { it.displayName },
        parentPath = { it.parentPath }
    )

    check(found == target) {
        "Expected normalized path to match, got $found"
    }
}

private fun testSafMatchRejectsDifferentPaths() {
    val candidate = Candidate("camera/photo.jpg", "photo.jpg", "DCIM/Camera")
    val found = MediaOperationSafety.findUniqueSafCandidate(
        targetDisplayName = "photo.jpg",
        targetRelativePath = "Pictures/Edited/",
        candidates = listOf(candidate),
        displayName = { it.displayName },
        parentPath = { it.parentPath }
    )
    check(found == null) { "Expected a different parent path to fail closed, got $found" }
}

private fun testSafMatchRejectsUnknownParentPath() {
    val candidate = Candidate("provider-id/photo.jpg", "photo.jpg", null)
    val found = MediaOperationSafety.findUniqueSafCandidate(
        targetDisplayName = "photo.jpg",
        targetRelativePath = "DCIM/Camera/",
        candidates = listOf(candidate),
        displayName = { it.displayName },
        parentPath = { it.parentPath }
    )
    check(found == null) { "Expected an opaque provider path to fail closed, got $found" }
}

private fun testPrimaryMediaStoreVolumeMatchesPrimarySafTree() {
    check(MediaOperationSafety.isSameSafVolume("external_primary", "primary:DCIM")) {
        "Expected external_primary to map to the primary SAF tree"
    }
}

private fun testRemovableVolumeMatchesExactSafVolume() {
    check(MediaOperationSafety.isSameSafVolume("ABCD-1234", "ABCD-1234:DCIM/Camera")) {
        "Expected an exact removable-volume identifier to match"
    }
    check(!MediaOperationSafety.isSameSafVolume("ABCD-1234", "EFGH-5678:DCIM/Camera")) {
        "A different removable volume must not match"
    }
}

private fun testUnknownAndMismatchedVolumesFailClosed() {
    check(!MediaOperationSafety.isSameSafVolume(null, "primary:DCIM")) {
        "Unknown MediaStore volume must fail closed"
    }
    check(!MediaOperationSafety.isSameSafVolume("external_primary", "opaque-root-id")) {
        "Opaque SAF root IDs must fail closed"
    }
}

private fun testSafMatchRejectsUniqueNameWithoutPath() {
    val onlyCandidate = Candidate("a/photo.jpg", "photo.jpg", "DCIM/Camera")
    val found = MediaOperationSafety.findUniqueSafCandidate(
        targetDisplayName = "photo.jpg",
        targetRelativePath = null,
        candidates = listOf(onlyCandidate),
        displayName = { it.displayName },
        parentPath = { it.parentPath }
    )
    check(found == null) {
        "A unique name is not enough to prove that the SAF document is the selected source"
    }
}
