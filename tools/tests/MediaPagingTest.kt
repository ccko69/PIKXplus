import com.ccko.pikxplus.shared.data.KeysetClause
import com.ccko.pikxplus.shared.data.MediaCursor
import com.ccko.pikxplus.shared.data.MediaKeyset
import com.ccko.pikxplus.shared.data.MediaTable
import com.ccko.pikxplus.shared.data.PagedSort
import com.ccko.pikxplus.shared.data.PagedSortField

private fun assertEquals(expected: Any?, actual: Any?, message: String) {
    check(expected == actual) { "$message\nExpected: $expected\nActual:   $actual" }
}

private data class Row(val value: Long, val table: Int, val id: Long)

private fun comparator(sort: PagedSort) =
    MediaKeyset.comparator<Row>(sort, { it.value }, { it.table }, { it.id })

fun main() {
    var passed = 0
    fun test(body: () -> Unit) { body(); passed++ }

    val dateDesc = PagedSort(PagedSortField.DATE_MODIFIED, descending = true)
    val dateAsc = PagedSort(PagedSortField.DATE_MODIFIED, descending = false)
    val sizeDesc = PagedSort(PagedSortField.SIZE, descending = true)

    test {
        assertEquals("date_modified DESC, _id DESC", MediaKeyset.orderBy(dateDesc, "date_modified", "_id"), "Descending ORDER BY")
        assertEquals("_size ASC, _id ASC", MediaKeyset.orderBy(PagedSort(PagedSortField.SIZE, false), "_size", "_id"), "Ascending ORDER BY")
    }

    // Cursor sits on an IMAGE row (table 0).
    val imageCursor = MediaCursor(sortValue = 100, table = MediaTable.IMAGE, id = 500)
    test {
        // Videos sort after images on ties, so equal-valued video rows are still unseen.
        val video = MediaKeyset.afterCursor(dateDesc, imageCursor, MediaTable.VIDEO, "d", "i")
        assertEquals(KeysetClause("d <= ?", listOf("100")), video, "Video table after image cursor (desc) must include ties")
    }
    test {
        val image = MediaKeyset.afterCursor(dateDesc, imageCursor, MediaTable.IMAGE, "d", "i")
        assertEquals(
            KeysetClause("(d < ? OR (d = ? AND i < ?))", listOf("100", "100", "500")),
            image, "Same-table cursor (desc) uses id tie-break"
        )
    }
    // Cursor sits on a VIDEO row (table 1).
    val videoCursor = MediaCursor(sortValue = 100, table = MediaTable.VIDEO, id = 500)
    test {
        val image = MediaKeyset.afterCursor(dateDesc, videoCursor, MediaTable.IMAGE, "d", "i")
        assertEquals(KeysetClause("d < ?", listOf("100")), image, "Image table after video cursor must exclude ties")
    }
    test {
        val video = MediaKeyset.afterCursor(dateAsc, videoCursor, MediaTable.VIDEO, "d", "i")
        assertEquals(
            KeysetClause("(d > ? OR (d = ? AND i > ?))", listOf("100", "100", "500")),
            video, "Ascending same-table cursor mirrors the comparison"
        )
        val imageAsc = MediaKeyset.afterCursor(dateAsc, imageCursor, MediaTable.VIDEO, "d", "i")
        assertEquals(KeysetClause("d >= ?", listOf("100")), imageAsc, "Ascending video-after-image includes ties")
    }

    test {
        // Same value, colliding ids across tables: table breaks the tie deterministically.
        val rows = listOf(Row(100, MediaTable.VIDEO, 7), Row(100, MediaTable.IMAGE, 7), Row(100, MediaTable.IMAGE, 9), Row(120, MediaTable.VIDEO, 1))
        assertEquals(
            listOf(Row(120, 1, 1), Row(100, 0, 9), Row(100, 0, 7), Row(100, 1, 7)),
            rows.sortedWith(comparator(dateDesc)), "Descending merge order"
        )
        assertEquals(
            listOf(Row(100, 0, 7), Row(100, 0, 9), Row(100, 1, 7), Row(120, 1, 1)),
            rows.sortedWith(comparator(dateAsc)), "Ascending merge order"
        )
    }

    test {
        val page = listOf(Row(120, 1, 1), Row(100, 0, 9), Row(100, 0, 7))
        assertEquals(
            MediaCursor(100, MediaTable.IMAGE, 7),
            MediaKeyset.lastCursor(page, dateDesc, { it.value }, { it.table }, { it.id }),
            "Last cursor is the final element in merged order, independent of input order"
        )
        assertEquals(
            null,
            MediaKeyset.lastCursor(emptyList<Row>(), dateDesc, { it.value }, { it.table }, { it.id }),
            "Empty page has no cursor"
        )
    }

    test {
        val rows = listOf(Row(5, 0, 1), Row(5, 0, 2), Row(9, 1, 3))
        assertEquals(
            listOf(Row(9, 1, 3), Row(5, 0, 2), Row(5, 0, 1)),
            rows.sortedWith(comparator(sizeDesc)), "Size sorts use the same tie-break rules"
        )
    }

    println("Media paging tests: $passed passed")
}
