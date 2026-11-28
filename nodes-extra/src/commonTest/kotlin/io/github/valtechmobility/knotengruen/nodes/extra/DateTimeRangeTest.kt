// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.extra

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test
import kotlin.test.assertFailsWith

/**
 * R-EXTRA-8..11: every Examples row of the spec feature "datetime_switch ranges"
 * (docs/superpowers/specs/nodes-extra.md) plus grammar, clamping and DST edge cases.
 */
class DateTimeRangeTest {
    private fun matches(start: String, end: String, now: String): Boolean =
        DateTimeRange.matches(localFields(now), DateTimeRange.parse(start), DateTimeRange.parse(end))

    private fun check(rows: String) {
        rows.trimIndent().lines().filter { it.isNotBlank() }.forEach { row ->
            val (start, end, now, result) = row.split("|").map { it.trim() }
            val expected = result == "matches"
            withClue(row) { matches(start, end, now) shouldBe expected }
        }
    }

    private fun withClue(clue: String, block: () -> Unit) = io.kotest.assertions.withClue(clue) { block() }

    @Test
    fun `A time or date is inside or outside a range`() = check(
        """
        T13:00:45  | T18:00:45  | 2024-03-12T14:00:00 | matches
        T13:00     | T18:00     | 2024-03-12T17:00:00 | matches
        T13:00     | T18:00     | 2024-03-12T18:00:01 | matches
        T13:00     | T18:00     | 2024-03-12T18:01:00 | does not match
        T13:00:    | T18:00:    | 2024-03-12T14:00:00 | matches
        T13:00:    | T18:00:    | 2024-03-12T20:00:00 | does not match
        2024-01-01 | 2024-01-10 | 2024-01-05T12:00:00 | matches
        2024-01-01 | 2024-01-10 | 2024-01-10T23:59:59 | matches
        2024-01-01 | 2024-01-10 | 2024-01-12T00:00:00 | does not match
        T13:00:    | 2024-01-01 | 2024-03-12T20:00:00 | does not match
        --01       | --31       | 2024-03-12T08:00:00 | matches
        2023-12-31 | 2024-01-02 | 2024-01-01T10:00:00 | matches
        2023-12-   | 2024-01-   | 2023-12-30T10:00:00 | matches
        2023-12-   | 2024-01-   | 2024-01-31T23:00:00 | matches
        2023-12-   | 2024-01-   | 2024-02-01T00:00:00 | does not match
        T:00:00    | T:15:59    | 2024-03-12T14:12:00 | matches
        T:00:00    | T:15:59    | 2024-03-12T23:18:00 | does not match
        T:00:00    | T:15:59    | 2024-03-12T00:30:00 | does not match
        T12::00    | T16::30    | 2024-03-12T14:12:12 | matches
        T12::00    | T16::30    | 2024-03-12T16:59:31 | does not match
        """
    )

    @Test
    fun `Ranges without a year wrap around`() = check(
        """
        T18:00 | T12:00 | 2024-03-12T20:00:00 | matches
        T22:00 | T06:00 | 2024-03-13T01:00:00 | matches
        T22:00 | T06:00 | 2024-03-13T07:00:00 | does not match
        -12-20 | -01-06 | 2025-01-03T09:00:00 | matches
        -12-20 | -01-06 | 2024-12-24T09:00:00 | matches
        -12-20 | -01-06 | 2025-02-01T09:00:00 | does not match
        --25   | --05   | 2024-03-02T09:00:00 | matches
        T:45   | T:15   | 2024-03-12T10:50:00 | matches
        T:45   | T:15   | 2024-03-12T10:30:00 | does not match
        """
    )

    @Test
    fun `A day that does not exist in the month is clamped`() {
        matches("--28", "--31", "2024-02-29T12:00:00") shouldBe true
    }

    @Test
    fun `a leap day in a non-leap February is clamped to the 28th`() {
        matches("--29", "--29", "2023-02-28T12:00:00") shouldBe true
        matches("--29", "--29", "2023-02-27T12:00:00") shouldBe false
        matches("-02-29", "-02-29", "2023-02-28T00:00:00") shouldBe true
    }

    @Test
    fun `Invalid values are reported and never match`() {
        listOf("8:00", "T25:00", "2024-13-01", "T::", "tomorrow").forEach { value ->
            val e = assertFailsWith<IllegalArgumentException>(value) { DateTimeRange.parse(value) }
            e.message!! shouldContain value
        }
    }

    @Test
    fun `the grammar rejects malformed values`() {
        listOf(
            "T", "-", "--", "T:", "::", "2024", "2024-01", "-1-01", "2024-00-01", "--32", "--00", "T24:00",
            "T12:60", "T12:00:60", "T1:00", "T12:0", "2024-01-05T", "2024-01-05TT12:00", " T12:00", "T12:00 ",
            "12", "T12", "T12:00:00:00", "\uFF12024-01-01", "-12-24T", "2023-12-13:00", "2024-01-0508:30", "--1513:00"
        ).forEach { value ->
            assertFailsWith<IllegalArgumentException>(value) { DateTimeRange.parse(value) }
        }
    }

    @Test
    fun `the spec examples are valid values`() {
        listOf(
            "2024-01-05", "-12-24", "--15", "2023-12-", "T13:00", "13:00:45", "T13:00:", "T:00:00", "T12::00",
            "2024-01-05T08:30", "T:45", "--01", "2024--05", "2024-01-05T:30", "0000-01-01", "2023-12-T13:00",
            "2023-12-13T13:00", "--15T:30"
        ).forEach { value ->
            withClue(value) { (DateTimeRange.parse(value) != null) shouldBe true }
        }
        DateTimeRange.parse("2024-01-05T08:30") shouldBe PartialDateTime(2024, 1, 5, 8, 30, null)
        DateTimeRange.parse("T12::00") shouldBe PartialDateTime(null, null, null, 12, null, 0)
        DateTimeRange.parse("-12-") shouldBe PartialDateTime(null, 12, null, null, null, null)
        DateTimeRange.parse("2023-12-T13:00") shouldBe PartialDateTime(2023, 12, null, 13, 0, null)
    }

    @Test
    fun `an empty value is an open bound`() {
        DateTimeRange.parse("").shouldBeNull()
    }

    @Test
    fun `Empty bounds are open`() {
        matches("", "2024-01-10", "2020-06-01T00:00:00") shouldBe true
        matches("", "2024-01-10", "2024-01-11T00:00:00") shouldBe false
        matches("T08:00", "", "2024-01-11T08:00:00") shouldBe true
        matches("T08:00", "", "2024-01-11T07:59:59") shouldBe false
        matches("", "", "2024-01-11T07:59:59") shouldBe true
    }

    @Test
    fun `start after end never matches when a value has a year`() {
        matches("2024-01-10", "2024-01-01", "2024-01-05T00:00:00") shouldBe false
        matches("2024-01-10", "2024-01-01", "2024-01-11T00:00:00") shouldBe false
        matches("2024-01-10", "--05", "2024-01-03T00:00:00") shouldBe false
        DateTimeRange.startAfterEnd(DateTimeRange.parse("2024-01-10"), DateTimeRange.parse("2024-01-01")) shouldBe
            true
        DateTimeRange.startAfterEnd(DateTimeRange.parse("2024-01-01"), DateTimeRange.parse("2024-01-01")) shouldBe
            false
        DateTimeRange.startAfterEnd(DateTimeRange.parse("--10"), DateTimeRange.parse("2024-01-01")) shouldBe false
    }

    @Test
    fun `the start is inclusive and the end includes its last second up to the nanosecond`() {
        matches("T13:00", "T18:00", "2024-03-12T13:00:00") shouldBe true
        matches("T13:00", "T18:00", "2024-03-12T12:59:59.999999999") shouldBe false
        matches("T13:00", "T18:00", "2024-03-12T18:00:59.999999999") shouldBe true
        matches("T13:00:00", "T13:00:00", "2024-03-12T13:00:00.5") shouldBe true
    }

    @Test
    fun `the end at the end of the year does not overflow`() {
        matches("2024-12-31", "", "9999-12-31T23:59:59") shouldBe true
        matches("", "9999-12-31", "9999-12-31T23:59:59.9") shouldBe true
        matches("-12-31", "-12-", "2024-12-31T23:59:59") shouldBe true
    }

    @Test
    fun `local times across a DST change are compared without zone arithmetic`() {
        // 2024-03-31 02:00-03:00 does not exist in Europe/Berlin: the range simply never sees those local times
        matches("T01:30", "T03:30", "2024-03-31T03:10:00") shouldBe true
        // 2024-10-27 02:00-03:00 occurs twice: both occurrences are inside a range covering that local hour
        matches("T02:00", "T02:59", "2024-10-27T02:30:00") shouldBe true
    }
}
