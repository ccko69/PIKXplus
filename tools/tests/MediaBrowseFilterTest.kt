import com.ccko.pikxplus.shared.data.MediaBrowseFilter
import com.ccko.pikxplus.shared.data.MediaBrowseLoadPolicy

private fun assertEquals(expected: Any?, actual: Any?, message: String) {
    check(expected == actual) { "$message\nExpected: $expected\nActual:   $actual" }
}

fun main() {
    run {
        val unfiltered = MediaBrowseFilter(MediaBrowseFilter.Type.ALL, "")
        assertEquals(null, unfiltered.imageSelection(), "Unfiltered image query should not add a predicate")
        assertEquals(null, unfiltered.videoSelection(), "Unfiltered video query should not add a predicate")
    }

    run {
        val filter = MediaBrowseFilter(MediaBrowseFilter.Type.VIDEOS, "")
        assertEquals(false, filter.shouldQueryImages(), "Videos filter must not query image rows")
        assertEquals(true, filter.shouldQueryVideos(), "Videos filter must query video rows")
        assertEquals("0", filter.imageSelection()?.clause, "Videos filter must exclude images")
    }

    run {
        val filter = MediaBrowseFilter(MediaBrowseFilter.Type.PHOTOS, "")
        val selection = filter.imageSelection() ?: error("Photos filter must produce a GIF exclusion")
        check(selection.clause.contains("mime_type")) { "Photos filter must constrain MIME type" }
        assertEquals(listOf("image/gif"), selection.args, "Photos filter MIME args")
        assertEquals("0", filter.videoSelection()?.clause, "Photos filter must exclude videos")
    }

    run {
        val filter = MediaBrowseFilter(MediaBrowseFilter.Type.ANIMATED, "")
        val selection = filter.imageSelection() ?: error("Animated filter must select GIF and WebP candidates")
        assertEquals("(LOWER(mime_type) IN (?, ?))", selection.clause, "Animated filter SQL")
        assertEquals(listOf("image/gif", "image/webp"), selection.args, "Animated filter MIME args")
        assertEquals("0", filter.videoSelection()?.clause, "Animated filter must exclude videos")
        assertEquals(true, filter.shouldIncludeAnimatedItem("image/gif", isAnimatedWebp = false), "GIF must be included without WebP inspection")
        assertEquals(true, filter.shouldIncludeAnimatedItem("image/webp", isAnimatedWebp = true), "Animated WebP must be included")
        assertEquals(false, filter.shouldIncludeAnimatedItem("image/webp", isAnimatedWebp = false), "Static WebP must be excluded")
        assertEquals(false, filter.shouldIncludeAnimatedItem("image/jpeg", isAnimatedWebp = false), "Other still images must be excluded")
    }

    run {
        val filter = MediaBrowseFilter(MediaBrowseFilter.Type.ALL, "100%_! done")
        val image = filter.imageSelection() ?: error("Image name filter missing")
        val video = filter.videoSelection() ?: error("Video name filter missing")
        assertEquals("(LOWER(display_name) LIKE ? ESCAPE '!')", image.clause, "Image name filter SQL")
        assertEquals(listOf("%100!%!_!! done%"), image.args, "LIKE metacharacters must be escaped")
        assertEquals(image, video, "Name filter must apply to both image and video tables")
    }

    run {
        val filter = MediaBrowseFilter(MediaBrowseFilter.Type.ALL, "  IMG_  ")
        assertEquals(listOf("%img!_%"), filter.imageSelection()?.args, "Name query must trim and lowercase")
    }

    run {
        assertEquals(true, MediaBrowseLoadPolicy.shouldLoadEntireAlbum("external_primary|DCIM/Camera/"), "Physical album should eager-load")
        assertEquals(false, MediaBrowseLoadPolicy.shouldLoadEntireAlbum("all_media"), "All Media must remain paged")
        assertEquals(false, MediaBrowseLoadPolicy.shouldLoadEntireAlbum(null), "Missing album must not eager-load")
        assertEquals(false, MediaBrowseLoadPolicy.shouldLoadEntireAlbum("  "), "Blank album must not eager-load")
        assertEquals(true, MediaBrowseLoadPolicy.shouldLoadEntireAlbum(null, "DCIM/Camera/"), "Path-only physical album should eager-load")
        assertEquals(false, MediaBrowseLoadPolicy.shouldLoadEntireAlbum("all_media", ""), "All Media must remain paged")
    }

    println("Media browse filter tests: 8 passed")
}
