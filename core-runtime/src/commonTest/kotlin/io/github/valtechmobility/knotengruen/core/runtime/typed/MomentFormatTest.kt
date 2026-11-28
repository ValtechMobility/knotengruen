// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.typed

import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** Goldens generated with moment-timezone 0.5.48 / moment 2.31.0 (`moment(epoch).format(f)`, TZ Berlin/New York). */
class MomentFormatTest {
    private class Golden(val epoch: Double, val offset: Int, val format: String, val expected: String)

    private val goldens = listOf(
        Golden(0.0, 60, "YYYY-MM-DD HH:mm:ss.SSS", "1970-01-01 01:00:00.000"),
        Golden(
            0.0,
            60,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "1970 70 01970 +001970 1970 1970 1970 1970 1970th AD AD AD Anno Domini AD"
        ),
        Golden(0.0, 60, "M MM Mo MMM MMMM Q Qo", "1 01 1st Jan January 1 1st"),
        Golden(0.0, 60, "D DD Do DDD DDDD DDDo", "1 01 1st 1 001 1st"),
        Golden(0.0, 60, "d do dd ddd dddd e E eHHmm", "4 4th Th Thu Thursday 4 4 40100"),
        Golden(0.0, 60, "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG", "1 01 1st 1 01 1st 70 1970 01970 70 1970 01970"),
        Golden(0.0, 60, "H HH h hh k kk hmm hmmss Hmm Hmmss a A", "1 01 1 01 1 01 100 10000 100 10000 am AM"),
        Golden(
            0.0,
            60,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(0.0, 60, "x X z zz Z ZZ", "0 0   +01:00 +0100"),
        Golden(
            0.0,
            60,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "1:00 AM 1:00:00 AM 01/01/1970 January 1, 1970 January 1, 1970 1:00 AM Thursday, January 1, 1970 1:00 AM 1/1/1970 Jan 1, 1970 Jan 1, 1970 1:00 AM Thu, Jan 1, 1970 1:00 AM"
        ),
        Golden(0.0, 60, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Thursday LT Y  e w|"),
        Golden(0.0, 60, "YYYY[", "1970["),
        Golden(0.0, 60, "[[a]] LLLL[x]", "[a] Thursday, January 1, 1970 1:00 AMx"),
        Golden(0.0, 60, "Do [of] MMMM, h:mm:ss a", "1st of January, 1:00:00 am"),
        Golden(1700000000123.0, 60, "YYYY-MM-DD HH:mm:ss.SSS", "2023-11-14 23:13:20.123"),
        Golden(
            1700000000123.0,
            60,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2023 23 02023 +002023 2023 2023 2023 2023 2023rd AD AD AD Anno Domini AD"
        ),
        Golden(1700000000123.0, 60, "M MM Mo MMM MMMM Q Qo", "11 11 11th Nov November 4 4th"),
        Golden(1700000000123.0, 60, "D DD Do DDD DDDD DDDo", "14 14 14th 318 318 318th"),
        Golden(1700000000123.0, 60, "d do dd ddd dddd e E eHHmm", "2 2nd Tu Tue Tuesday 2 2 22313"),
        Golden(
            1700000000123.0,
            60,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "46 46 46th 46 46 46th 23 2023 02023 23 2023 02023"
        ),
        Golden(
            1700000000123.0,
            60,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "23 23 11 11 23 23 1113 111320 2313 231320 pm PM"
        ),
        Golden(
            1700000000123.0,
            60,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "13 13 20 20 1 12 123 1230 12300 123000 1230000 12300000 123000000"
        ),
        Golden(1700000000123.0, 60, "x X z zz Z ZZ", "1700000000123 1700000000   +01:00 +0100"),
        Golden(
            1700000000123.0,
            60,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "11:13 PM 11:13:20 PM 11/14/2023 November 14, 2023 November 14, 2023 11:13 PM Tuesday, November 14, 2023 11:13 PM 11/14/2023 Nov 14, 2023 Nov 14, 2023 11:13 PM Tue, Nov 14, 2023 11:13 PM"
        ),
        Golden(1700000000123.0, 60, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Tuesday LT Y  e w|"),
        Golden(1700000000123.0, 60, "YYYY[", "2023["),
        Golden(1700000000123.0, 60, "[[a]] LLLL[x]", "[a] Tuesday, November 14, 2023 11:13 PMx"),
        Golden(1700000000123.0, 60, "Do [of] MMMM, h:mm:ss a", "14th of November, 11:13:20 pm"),
        Golden(1719792000999.0, 120, "YYYY-MM-DD HH:mm:ss.SSS", "2024-07-01 02:00:00.999"),
        Golden(
            1719792000999.0,
            120,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2024 24 02024 +002024 2024 2024 2024 2024 2024th AD AD AD Anno Domini AD"
        ),
        Golden(1719792000999.0, 120, "M MM Mo MMM MMMM Q Qo", "7 07 7th Jul July 3 3rd"),
        Golden(1719792000999.0, 120, "D DD Do DDD DDDD DDDo", "1 01 1st 183 183 183rd"),
        Golden(1719792000999.0, 120, "d do dd ddd dddd e E eHHmm", "1 1st Mo Mon Monday 1 1 10200"),
        Golden(
            1719792000999.0,
            120,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "27 27 27th 27 27 27th 24 2024 02024 24 2024 02024"
        ),
        Golden(
            1719792000999.0,
            120,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "2 02 2 02 2 02 200 20000 200 20000 am AM"
        ),
        Golden(
            1719792000999.0,
            120,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 9 99 999 9990 99900 999000 9990000 99900000 999000000"
        ),
        Golden(1719792000999.0, 120, "x X z zz Z ZZ", "1719792000999 1719792000   +02:00 +0200"),
        Golden(
            1719792000999.0,
            120,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "2:00 AM 2:00:00 AM 07/01/2024 July 1, 2024 July 1, 2024 2:00 AM Monday, July 1, 2024 2:00 AM 7/1/2024 Jul 1, 2024 Jul 1, 2024 2:00 AM Mon, Jul 1, 2024 2:00 AM"
        ),
        Golden(1719792000999.0, 120, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Monday LT Y  e w|"),
        Golden(1719792000999.0, 120, "YYYY[", "2024["),
        Golden(1719792000999.0, 120, "[[a]] LLLL[x]", "[a] Monday, July 1, 2024 2:00 AMx"),
        Golden(1719792000999.0, 120, "Do [of] MMMM, h:mm:ss a", "1st of July, 2:00:00 am"),
        Golden(1704067199000.0, 60, "YYYY-MM-DD HH:mm:ss.SSS", "2024-01-01 00:59:59.000"),
        Golden(
            1704067199000.0,
            60,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2024 24 02024 +002024 2024 2024 2024 2024 2024th AD AD AD Anno Domini AD"
        ),
        Golden(1704067199000.0, 60, "M MM Mo MMM MMMM Q Qo", "1 01 1st Jan January 1 1st"),
        Golden(1704067199000.0, 60, "D DD Do DDD DDDD DDDo", "1 01 1st 1 001 1st"),
        Golden(1704067199000.0, 60, "d do dd ddd dddd e E eHHmm", "1 1st Mo Mon Monday 1 1 10059"),
        Golden(
            1704067199000.0,
            60,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 1 01 1st 24 2024 02024 24 2024 02024"
        ),
        Golden(
            1704067199000.0,
            60,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "0 00 12 12 24 24 1259 125959 059 05959 am AM"
        ),
        Golden(
            1704067199000.0,
            60,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "59 59 59 59 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(1704067199000.0, 60, "x X z zz Z ZZ", "1704067199000 1704067199   +01:00 +0100"),
        Golden(
            1704067199000.0,
            60,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "12:59 AM 12:59:59 AM 01/01/2024 January 1, 2024 January 1, 2024 12:59 AM Monday, January 1, 2024 12:59 AM 1/1/2024 Jan 1, 2024 Jan 1, 2024 12:59 AM Mon, Jan 1, 2024 12:59 AM"
        ),
        Golden(1704067199000.0, 60, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Monday LT Y  e w|"),
        Golden(1704067199000.0, 60, "YYYY[", "2024["),
        Golden(1704067199000.0, 60, "[[a]] LLLL[x]", "[a] Monday, January 1, 2024 12:59 AMx"),
        Golden(1704067199000.0, 60, "Do [of] MMMM, h:mm:ss a", "1st of January, 12:59:59 am"),
        Golden(1609459200000.0, 60, "YYYY-MM-DD HH:mm:ss.SSS", "2021-01-01 01:00:00.000"),
        Golden(
            1609459200000.0,
            60,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2021 21 02021 +002021 2021 2021 2021 2021 2021st AD AD AD Anno Domini AD"
        ),
        Golden(1609459200000.0, 60, "M MM Mo MMM MMMM Q Qo", "1 01 1st Jan January 1 1st"),
        Golden(1609459200000.0, 60, "D DD Do DDD DDDD DDDo", "1 01 1st 1 001 1st"),
        Golden(1609459200000.0, 60, "d do dd ddd dddd e E eHHmm", "5 5th Fr Fri Friday 5 5 50100"),
        Golden(
            1609459200000.0,
            60,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 53 53 53rd 21 2021 02021 20 2020 02020"
        ),
        Golden(
            1609459200000.0,
            60,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "1 01 1 01 1 01 100 10000 100 10000 am AM"
        ),
        Golden(
            1609459200000.0,
            60,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(1609459200000.0, 60, "x X z zz Z ZZ", "1609459200000 1609459200   +01:00 +0100"),
        Golden(
            1609459200000.0,
            60,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "1:00 AM 1:00:00 AM 01/01/2021 January 1, 2021 January 1, 2021 1:00 AM Friday, January 1, 2021 1:00 AM 1/1/2021 Jan 1, 2021 Jan 1, 2021 1:00 AM Fri, Jan 1, 2021 1:00 AM"
        ),
        Golden(1609459200000.0, 60, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Friday LT Y  e w|"),
        Golden(1609459200000.0, 60, "YYYY[", "2021["),
        Golden(1609459200000.0, 60, "[[a]] LLLL[x]", "[a] Friday, January 1, 2021 1:00 AMx"),
        Golden(1609459200000.0, 60, "Do [of] MMMM, h:mm:ss a", "1st of January, 1:00:00 am"),
        Golden(1230768000000.0, 60, "YYYY-MM-DD HH:mm:ss.SSS", "2009-01-01 01:00:00.000"),
        Golden(
            1230768000000.0,
            60,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2009 09 02009 +002009 2009 2009 2009 2009 2009th AD AD AD Anno Domini AD"
        ),
        Golden(1230768000000.0, 60, "M MM Mo MMM MMMM Q Qo", "1 01 1st Jan January 1 1st"),
        Golden(1230768000000.0, 60, "D DD Do DDD DDDD DDDo", "1 01 1st 1 001 1st"),
        Golden(1230768000000.0, 60, "d do dd ddd dddd e E eHHmm", "4 4th Th Thu Thursday 4 4 40100"),
        Golden(
            1230768000000.0,
            60,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 1 01 1st 09 2009 02009 09 2009 02009"
        ),
        Golden(
            1230768000000.0,
            60,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "1 01 1 01 1 01 100 10000 100 10000 am AM"
        ),
        Golden(
            1230768000000.0,
            60,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(1230768000000.0, 60, "x X z zz Z ZZ", "1230768000000 1230768000   +01:00 +0100"),
        Golden(
            1230768000000.0,
            60,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "1:00 AM 1:00:00 AM 01/01/2009 January 1, 2009 January 1, 2009 1:00 AM Thursday, January 1, 2009 1:00 AM 1/1/2009 Jan 1, 2009 Jan 1, 2009 1:00 AM Thu, Jan 1, 2009 1:00 AM"
        ),
        Golden(1230768000000.0, 60, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Thursday LT Y  e w|"),
        Golden(1230768000000.0, 60, "YYYY[", "2009["),
        Golden(1230768000000.0, 60, "[[a]] LLLL[x]", "[a] Thursday, January 1, 2009 1:00 AMx"),
        Golden(1230768000000.0, 60, "Do [of] MMMM, h:mm:ss a", "1st of January, 1:00:00 am"),
        Golden(1735603200500.0, 60, "YYYY-MM-DD HH:mm:ss.SSS", "2024-12-31 01:00:00.500"),
        Golden(
            1735603200500.0,
            60,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2024 24 02024 +002024 2024 2024 2024 2024 2024th AD AD AD Anno Domini AD"
        ),
        Golden(1735603200500.0, 60, "M MM Mo MMM MMMM Q Qo", "12 12 12th Dec December 4 4th"),
        Golden(1735603200500.0, 60, "D DD Do DDD DDDD DDDo", "31 31 31st 366 366 366th"),
        Golden(1735603200500.0, 60, "d do dd ddd dddd e E eHHmm", "2 2nd Tu Tue Tuesday 2 2 20100"),
        Golden(
            1735603200500.0,
            60,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 1 01 1st 25 2025 02025 25 2025 02025"
        ),
        Golden(
            1735603200500.0,
            60,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "1 01 1 01 1 01 100 10000 100 10000 am AM"
        ),
        Golden(
            1735603200500.0,
            60,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 5 50 500 5000 50000 500000 5000000 50000000 500000000"
        ),
        Golden(1735603200500.0, 60, "x X z zz Z ZZ", "1735603200500 1735603200   +01:00 +0100"),
        Golden(
            1735603200500.0,
            60,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "1:00 AM 1:00:00 AM 12/31/2024 December 31, 2024 December 31, 2024 1:00 AM Tuesday, December 31, 2024 1:00 AM 12/31/2024 Dec 31, 2024 Dec 31, 2024 1:00 AM Tue, Dec 31, 2024 1:00 AM"
        ),
        Golden(1735603200500.0, 60, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Tuesday LT Y  e w|"),
        Golden(1735603200500.0, 60, "YYYY[", "2024["),
        Golden(1735603200500.0, 60, "[[a]] LLLL[x]", "[a] Tuesday, December 31, 2024 1:00 AMx"),
        Golden(1735603200500.0, 60, "Do [of] MMMM, h:mm:ss a", "31st of December, 1:00:00 am"),
        Golden(0.0, -300, "YYYY-MM-DD HH:mm:ss.SSS", "1969-12-31 19:00:00.000"),
        Golden(
            0.0,
            -300,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "1969 69 01969 +001969 1969 1969 1969 1969 1969th AD AD AD Anno Domini AD"
        ),
        Golden(0.0, -300, "M MM Mo MMM MMMM Q Qo", "12 12 12th Dec December 4 4th"),
        Golden(0.0, -300, "D DD Do DDD DDDD DDDo", "31 31 31st 365 365 365th"),
        Golden(0.0, -300, "d do dd ddd dddd e E eHHmm", "3 3rd We Wed Wednesday 3 3 31900"),
        Golden(
            0.0,
            -300,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 1 01 1st 70 1970 01970 70 1970 01970"
        ),
        Golden(0.0, -300, "H HH h hh k kk hmm hmmss Hmm Hmmss a A", "19 19 7 07 19 19 700 70000 1900 190000 pm PM"),
        Golden(
            0.0,
            -300,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(0.0, -300, "x X z zz Z ZZ", "0 0   -05:00 -0500"),
        Golden(
            0.0,
            -300,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "7:00 PM 7:00:00 PM 12/31/1969 December 31, 1969 December 31, 1969 7:00 PM Wednesday, December 31, 1969 7:00 PM 12/31/1969 Dec 31, 1969 Dec 31, 1969 7:00 PM Wed, Dec 31, 1969 7:00 PM"
        ),
        Golden(0.0, -300, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Wednesday LT Y  e w|"),
        Golden(0.0, -300, "YYYY[", "1969["),
        Golden(0.0, -300, "[[a]] LLLL[x]", "[a] Wednesday, December 31, 1969 7:00 PMx"),
        Golden(0.0, -300, "Do [of] MMMM, h:mm:ss a", "31st of December, 7:00:00 pm"),
        Golden(1700000000123.0, -300, "YYYY-MM-DD HH:mm:ss.SSS", "2023-11-14 17:13:20.123"),
        Golden(
            1700000000123.0,
            -300,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2023 23 02023 +002023 2023 2023 2023 2023 2023rd AD AD AD Anno Domini AD"
        ),
        Golden(1700000000123.0, -300, "M MM Mo MMM MMMM Q Qo", "11 11 11th Nov November 4 4th"),
        Golden(1700000000123.0, -300, "D DD Do DDD DDDD DDDo", "14 14 14th 318 318 318th"),
        Golden(1700000000123.0, -300, "d do dd ddd dddd e E eHHmm", "2 2nd Tu Tue Tuesday 2 2 21713"),
        Golden(
            1700000000123.0,
            -300,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "46 46 46th 46 46 46th 23 2023 02023 23 2023 02023"
        ),
        Golden(
            1700000000123.0,
            -300,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "17 17 5 05 17 17 513 51320 1713 171320 pm PM"
        ),
        Golden(
            1700000000123.0,
            -300,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "13 13 20 20 1 12 123 1230 12300 123000 1230000 12300000 123000000"
        ),
        Golden(1700000000123.0, -300, "x X z zz Z ZZ", "1700000000123 1700000000   -05:00 -0500"),
        Golden(
            1700000000123.0,
            -300,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "5:13 PM 5:13:20 PM 11/14/2023 November 14, 2023 November 14, 2023 5:13 PM Tuesday, November 14, 2023 5:13 PM 11/14/2023 Nov 14, 2023 Nov 14, 2023 5:13 PM Tue, Nov 14, 2023 5:13 PM"
        ),
        Golden(1700000000123.0, -300, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Tuesday LT Y  e w|"),
        Golden(1700000000123.0, -300, "YYYY[", "2023["),
        Golden(1700000000123.0, -300, "[[a]] LLLL[x]", "[a] Tuesday, November 14, 2023 5:13 PMx"),
        Golden(1700000000123.0, -300, "Do [of] MMMM, h:mm:ss a", "14th of November, 5:13:20 pm"),
        Golden(1719792000999.0, -240, "YYYY-MM-DD HH:mm:ss.SSS", "2024-06-30 20:00:00.999"),
        Golden(
            1719792000999.0,
            -240,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2024 24 02024 +002024 2024 2024 2024 2024 2024th AD AD AD Anno Domini AD"
        ),
        Golden(1719792000999.0, -240, "M MM Mo MMM MMMM Q Qo", "6 06 6th Jun June 2 2nd"),
        Golden(1719792000999.0, -240, "D DD Do DDD DDDD DDDo", "30 30 30th 182 182 182nd"),
        Golden(1719792000999.0, -240, "d do dd ddd dddd e E eHHmm", "0 0th Su Sun Sunday 0 7 02000"),
        Golden(
            1719792000999.0,
            -240,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "27 27 27th 26 26 26th 24 2024 02024 24 2024 02024"
        ),
        Golden(
            1719792000999.0,
            -240,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "20 20 8 08 20 20 800 80000 2000 200000 pm PM"
        ),
        Golden(
            1719792000999.0,
            -240,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 9 99 999 9990 99900 999000 9990000 99900000 999000000"
        ),
        Golden(1719792000999.0, -240, "x X z zz Z ZZ", "1719792000999 1719792000   -04:00 -0400"),
        Golden(
            1719792000999.0,
            -240,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "8:00 PM 8:00:00 PM 06/30/2024 June 30, 2024 June 30, 2024 8:00 PM Sunday, June 30, 2024 8:00 PM 6/30/2024 Jun 30, 2024 Jun 30, 2024 8:00 PM Sun, Jun 30, 2024 8:00 PM"
        ),
        Golden(1719792000999.0, -240, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Sunday LT Y  e w|"),
        Golden(1719792000999.0, -240, "YYYY[", "2024["),
        Golden(1719792000999.0, -240, "[[a]] LLLL[x]", "[a] Sunday, June 30, 2024 8:00 PMx"),
        Golden(1719792000999.0, -240, "Do [of] MMMM, h:mm:ss a", "30th of June, 8:00:00 pm"),
        Golden(1704067199000.0, -300, "YYYY-MM-DD HH:mm:ss.SSS", "2023-12-31 18:59:59.000"),
        Golden(
            1704067199000.0,
            -300,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2023 23 02023 +002023 2023 2023 2023 2023 2023rd AD AD AD Anno Domini AD"
        ),
        Golden(1704067199000.0, -300, "M MM Mo MMM MMMM Q Qo", "12 12 12th Dec December 4 4th"),
        Golden(1704067199000.0, -300, "D DD Do DDD DDDD DDDo", "31 31 31st 365 365 365th"),
        Golden(1704067199000.0, -300, "d do dd ddd dddd e E eHHmm", "0 0th Su Sun Sunday 0 7 01859"),
        Golden(
            1704067199000.0,
            -300,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 52 52 52nd 24 2024 02024 23 2023 02023"
        ),
        Golden(
            1704067199000.0,
            -300,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "18 18 6 06 18 18 659 65959 1859 185959 pm PM"
        ),
        Golden(
            1704067199000.0,
            -300,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "59 59 59 59 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(1704067199000.0, -300, "x X z zz Z ZZ", "1704067199000 1704067199   -05:00 -0500"),
        Golden(
            1704067199000.0,
            -300,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "6:59 PM 6:59:59 PM 12/31/2023 December 31, 2023 December 31, 2023 6:59 PM Sunday, December 31, 2023 6:59 PM 12/31/2023 Dec 31, 2023 Dec 31, 2023 6:59 PM Sun, Dec 31, 2023 6:59 PM"
        ),
        Golden(1704067199000.0, -300, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Sunday LT Y  e w|"),
        Golden(1704067199000.0, -300, "YYYY[", "2023["),
        Golden(1704067199000.0, -300, "[[a]] LLLL[x]", "[a] Sunday, December 31, 2023 6:59 PMx"),
        Golden(1704067199000.0, -300, "Do [of] MMMM, h:mm:ss a", "31st of December, 6:59:59 pm"),
        Golden(1609459200000.0, -300, "YYYY-MM-DD HH:mm:ss.SSS", "2020-12-31 19:00:00.000"),
        Golden(
            1609459200000.0,
            -300,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2020 20 02020 +002020 2020 2020 2020 2020 2020th AD AD AD Anno Domini AD"
        ),
        Golden(1609459200000.0, -300, "M MM Mo MMM MMMM Q Qo", "12 12 12th Dec December 4 4th"),
        Golden(1609459200000.0, -300, "D DD Do DDD DDDD DDDo", "31 31 31st 366 366 366th"),
        Golden(1609459200000.0, -300, "d do dd ddd dddd e E eHHmm", "4 4th Th Thu Thursday 4 4 41900"),
        Golden(
            1609459200000.0,
            -300,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 53 53 53rd 21 2021 02021 20 2020 02020"
        ),
        Golden(
            1609459200000.0,
            -300,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "19 19 7 07 19 19 700 70000 1900 190000 pm PM"
        ),
        Golden(
            1609459200000.0,
            -300,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(1609459200000.0, -300, "x X z zz Z ZZ", "1609459200000 1609459200   -05:00 -0500"),
        Golden(
            1609459200000.0,
            -300,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "7:00 PM 7:00:00 PM 12/31/2020 December 31, 2020 December 31, 2020 7:00 PM Thursday, December 31, 2020 7:00 PM 12/31/2020 Dec 31, 2020 Dec 31, 2020 7:00 PM Thu, Dec 31, 2020 7:00 PM"
        ),
        Golden(1609459200000.0, -300, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Thursday LT Y  e w|"),
        Golden(1609459200000.0, -300, "YYYY[", "2020["),
        Golden(1609459200000.0, -300, "[[a]] LLLL[x]", "[a] Thursday, December 31, 2020 7:00 PMx"),
        Golden(1609459200000.0, -300, "Do [of] MMMM, h:mm:ss a", "31st of December, 7:00:00 pm"),
        Golden(1230768000000.0, -300, "YYYY-MM-DD HH:mm:ss.SSS", "2008-12-31 19:00:00.000"),
        Golden(
            1230768000000.0,
            -300,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2008 08 02008 +002008 2008 2008 2008 2008 2008th AD AD AD Anno Domini AD"
        ),
        Golden(1230768000000.0, -300, "M MM Mo MMM MMMM Q Qo", "12 12 12th Dec December 4 4th"),
        Golden(1230768000000.0, -300, "D DD Do DDD DDDD DDDo", "31 31 31st 366 366 366th"),
        Golden(1230768000000.0, -300, "d do dd ddd dddd e E eHHmm", "3 3rd We Wed Wednesday 3 3 31900"),
        Golden(
            1230768000000.0,
            -300,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 1 01 1st 09 2009 02009 09 2009 02009"
        ),
        Golden(
            1230768000000.0,
            -300,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "19 19 7 07 19 19 700 70000 1900 190000 pm PM"
        ),
        Golden(
            1230768000000.0,
            -300,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 0 00 000 0000 00000 000000 0000000 00000000 000000000"
        ),
        Golden(1230768000000.0, -300, "x X z zz Z ZZ", "1230768000000 1230768000   -05:00 -0500"),
        Golden(
            1230768000000.0,
            -300,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "7:00 PM 7:00:00 PM 12/31/2008 December 31, 2008 December 31, 2008 7:00 PM Wednesday, December 31, 2008 7:00 PM 12/31/2008 Dec 31, 2008 Dec 31, 2008 7:00 PM Wed, Dec 31, 2008 7:00 PM"
        ),
        Golden(1230768000000.0, -300, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Wednesday LT Y  e w|"),
        Golden(1230768000000.0, -300, "YYYY[", "2008["),
        Golden(1230768000000.0, -300, "[[a]] LLLL[x]", "[a] Wednesday, December 31, 2008 7:00 PMx"),
        Golden(1230768000000.0, -300, "Do [of] MMMM, h:mm:ss a", "31st of December, 7:00:00 pm"),
        Golden(1735603200500.0, -300, "YYYY-MM-DD HH:mm:ss.SSS", "2024-12-30 19:00:00.500"),
        Golden(
            1735603200500.0,
            -300,
            "Y YY YYYYY YYYYYY y yy yyy yyyy yo N NN NNN NNNN NNNNN",
            "2024 24 02024 +002024 2024 2024 2024 2024 2024th AD AD AD Anno Domini AD"
        ),
        Golden(1735603200500.0, -300, "M MM Mo MMM MMMM Q Qo", "12 12 12th Dec December 4 4th"),
        Golden(1735603200500.0, -300, "D DD Do DDD DDDD DDDo", "30 30 30th 365 365 365th"),
        Golden(1735603200500.0, -300, "d do dd ddd dddd e E eHHmm", "1 1st Mo Mon Monday 1 1 11900"),
        Golden(
            1735603200500.0,
            -300,
            "w ww wo W WW Wo gg gggg ggggg GG GGGG GGGGG",
            "1 01 1st 1 01 1st 25 2025 02025 25 2025 02025"
        ),
        Golden(
            1735603200500.0,
            -300,
            "H HH h hh k kk hmm hmmss Hmm Hmmss a A",
            "19 19 7 07 19 19 700 70000 1900 190000 pm PM"
        ),
        Golden(
            1735603200500.0,
            -300,
            "m mm s ss S SS SSS SSSS SSSSS SSSSSS SSSSSSS SSSSSSSS SSSSSSSSS",
            "0 00 0 00 5 50 500 5000 50000 500000 5000000 50000000 500000000"
        ),
        Golden(1735603200500.0, -300, "x X z zz Z ZZ", "1735603200500 1735603200   -05:00 -0500"),
        Golden(
            1735603200500.0,
            -300,
            "LT LTS L LL LLL LLLL l ll lll llll",
            "7:00 PM 7:00:00 PM 12/30/2024 December 30, 2024 December 30, 2024 7:00 PM Monday, December 30, 2024 7:00 PM 12/30/2024 Dec 30, 2024 Dec 30, 2024 7:00 PM Mon, Dec 30, 2024 7:00 PM"
        ),
        Golden(1735603200500.0, -300, "[today is] dddd [LT] \\Y \\\\ \\e w|", "today is Monday LT Y  e w|"),
        Golden(1735603200500.0, -300, "YYYY[", "2024["),
        Golden(1735603200500.0, -300, "[[a]] LLLL[x]", "[a] Monday, December 30, 2024 7:00 PMx"),
        Golden(1735603200500.0, -300, "Do [of] MMMM, h:mm:ss a", "30th of December, 7:00:00 pm")
    )

    @Test
    fun `formats like moment`() {
        for (g in goldens) {
            MomentFormat.format(g.epoch, g.offset, g.format) shouldBe g.expected
        }
    }

    @Test
    fun `line terminators are dropped and a trailing backslash disappears`() {
        MomentFormat.format(0.0, 0, "YYYY\nMM\\") shouldBe "197001"
        MomentFormat.format(0.0, -330, "Z ZZ") shouldBe "-05:30 -0530"
    }
}
