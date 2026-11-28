// detekt: port of the Burger & Dybvig free-format algorithm; numbers, length, complexity and loop jumps mirror
// the paper (splitting would obscure the correspondence)
@file:Suppress("MagicNumber", "LongMethod", "CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")

package io.github.valtechmobility.knotengruen.core.model

import kotlin.math.ceil
import kotlin.math.log10

/**
 * Shortest round-trip decimal digits of a finite positive double, closest to the exact value among the shortest
 * (ties: even digit), as ECMA-262 Number::toString requires. Platform independent: Android's `Double.toString`
 * (pre-JDK-19 FloatingDecimal on ART) is not shortest.
 *
 * Algorithm: R. G. Burger, R. K. Dybvig, "Printing Floating-Point Numbers Quickly and Accurately" (free-format
 * printing with exact bignum arithmetic), with the IEEE round-half-even boundaries (inclusive for even mantissas).
 *
 * Returns digits s and exponent n such that value = 0.s × 10^n.
 */
internal fun shortestDigits(value: Double): Pair<String, Int> {
    require(value > 0.0 && value.isFinite())
    if (value < TWO_53 && value == kotlin.math.floor(value)) return integerDigits(value.toLong())
    // fast path: JS's own toString is exact; elsewhere a platform result with at most 15 significant digits is the
    // only decimal of ≤ 15 digits that reads back as this (normal) double, hence shortest and closest
    val text = value.toString()
    val platform = digitsOf(text)
    if (platformToStringIsShortest) return platform
    // guard: only trust a platform result that reads back as the same double
    if (value >= MIN_NORMAL && platform.first.length <= 15 && text.toDouble() == value) return platform
    return freeFormatDigits(value)
}

/** True where `Double.toString` is ECMAScript Number::toString itself (Kotlin/JS); thin platform adapter. */
internal expect val platformToStringIsShortest: Boolean

/** Digits s and exponent n (value = 0.s × 10^n) of a platform number text such as `1.5E-7` or `1.0e+21`. */
internal fun digitsOf(platformText: String): Pair<String, Int> {
    val text = platformText.lowercase()
    val ePos = text.indexOf('e')
    val mantissa = if (ePos >= 0) text.substring(0, ePos) else text
    val exp10 = if (ePos >= 0) text.substring(ePos + 1).removePrefix("+").toInt() else 0
    val dot = mantissa.indexOf('.')
    val intPart = if (dot >= 0) mantissa.substring(0, dot) else mantissa
    val fracPart = if (dot >= 0) mantissa.substring(dot + 1) else ""
    val all = intPart + fracPart
    val leadingZeros = all.indexOfFirst { it != '0' }
    return all.substring(leadingZeros).trimEnd('0') to intPart.length - leadingZeros + exp10
}

/** The exact Burger & Dybvig path of [shortestDigits] (also used directly by tests). */
internal fun freeFormatDigits(value: Double): Pair<String, Int> {
    val bits = value.toRawBits()
    val biasedExp = ((bits ushr 52) and 0x7ff).toInt()
    val fraction = bits and 0xfffffffffffffL
    val f = if (biasedExp == 0) fraction else fraction or HIDDEN_BIT
    val e = if (biasedExp == 0) MIN_EXP else biasedExp - 1075
    val even = f and 1L == 0L
    // r/s = value, mPlus/s and mMinus/s = half the gaps to the neighbouring doubles (all scaled by 2)
    val lowerGapHalved = f == HIDDEN_BIT && biasedExp > 1
    val r: BigNat
    val s: BigNat
    val mPlus: BigNat
    val mMinus: BigNat
    if (e >= 0) {
        if (!lowerGapHalved) {
            r = BigNat.of(f).shl(e + 1)
            s = BigNat.of(2)
            mPlus = BigNat.of(1).shl(e)
            mMinus = BigNat.of(1).shl(e)
        } else {
            r = BigNat.of(f).shl(e + 2)
            s = BigNat.of(4)
            mPlus = BigNat.of(1).shl(e + 1)
            mMinus = BigNat.of(1).shl(e)
        }
    } else {
        if (!lowerGapHalved) {
            r = BigNat.of(f).shl(1)
            s = BigNat.of(1).shl(1 - e)
            mPlus = BigNat.of(1)
            mMinus = BigNat.of(1)
        } else {
            r = BigNat.of(f).shl(2)
            s = BigNat.of(1).shl(2 - e)
            mPlus = BigNat.of(2)
            mMinus = BigNat.of(1)
        }
    }
    // k: smallest integer with high boundary (r + mPlus) / s < 10^k (≤ if even); estimate, then fix up
    var k = ceil(log10(value) - 1e-10).toInt()
    if (k >= 0) {
        s.mulPow10(k)
    } else {
        r.mulPow10(-k)
        mPlus.mulPow10(-k)
        mMinus.mulPow10(-k)
    }
    fun highTooBig(): Boolean {
        val c = BigNat.compareSum(r, mPlus, s)
        return if (even) c >= 0 else c > 0
    }
    while (highTooBig()) {
        s.mulSmall(10)
        k++
    }
    while (true) {
        // is the high boundary below 10^(k-1)? then k is too large
        r.mulSmall(10)
        mPlus.mulSmall(10)
        mMinus.mulSmall(10)
        val c = BigNat.compareSum(r, mPlus, s)
        if (if (even) c >= 0 else c > 0) {
            r.divSmallBack(10)
            mPlus.divSmallBack(10)
            mMinus.divSmallBack(10)
            break
        }
        k--
    }
    val out = StringBuilder()
    while (true) {
        r.mulSmall(10)
        mPlus.mulSmall(10)
        mMinus.mulSmall(10)
        var d = 0
        while (r >= s) {
            r.sub(s)
            d++
        }
        val low = if (even) r <= mMinus else r < mMinus
        val cHigh = BigNat.compareSum(r, mPlus, s)
        val high = if (even) cHigh >= 0 else cHigh > 0
        if (!low && !high) {
            out.append('0' + d)
            continue
        }
        val last = when {
            low && !high -> d

            !low -> d + 1

            else -> {
                val twice = r.copy().shl(1)
                val c = twice.compareTo(s)
                if (c < 0 || (c == 0 && d % 2 == 0)) d else d + 1
            }
        }
        out.append('0' + last)
        break
    }
    return out.toString() to k
}

private fun integerDigits(n: Long): Pair<String, Int> {
    val text = n.toString()
    return text.trimEnd('0') to text.length
}

private const val TWO_53 = 9007199254740992.0
private const val MIN_NORMAL = 2.2250738585072014E-308
private const val HIDDEN_BIT = 1L shl 52
private const val MIN_EXP = -1074

/** Minimal mutable arbitrary-precision natural number (little-endian 32-bit limbs) for [shortestDigits]. */
internal class BigNat private constructor(private var limbs: IntArray, private var size: Int) : Comparable<BigNat> {
    fun copy(): BigNat = BigNat(limbs.copyOf(), size)

    fun shl(bits: Int): BigNat {
        if (bits == 0 || size == 0) return this
        val words = bits / 32
        val rest = bits % 32
        val out = IntArray(size + words + 1)
        for (i in 0 until size) {
            val v = limbs[i].toLong() and MASK
            out[i + words] = out[i + words] or (v shl rest).toInt()
            if (rest != 0) out[i + words + 1] = (v ushr (32 - rest)).toInt()
        }
        limbs = out
        size = out.size
        trim()
        return this
    }

    fun mulSmall(m: Int) {
        var carry = 0L
        for (i in 0 until size) {
            val p = (limbs[i].toLong() and MASK) * m + carry
            limbs[i] = p.toInt()
            carry = p ushr 32
        }
        if (carry != 0L) {
            ensure(size + 1)
            limbs[size++] = carry.toInt()
        }
    }

    fun mulPow10(k: Int) {
        var left = k
        while (left >= 9) {
            mulSmall(1_000_000_000)
            left -= 9
        }
        var rest = 1
        repeat(left) { rest *= 10 }
        if (rest != 1) mulSmall(rest)
    }

    /** Exact division by [d], only used to undo a [mulSmall] by the same factor. */
    fun divSmallBack(d: Int) {
        var rem = 0L
        for (i in size - 1 downTo 0) {
            val cur = (rem shl 32) or (limbs[i].toLong() and MASK)
            limbs[i] = (cur / d).toInt()
            rem = cur % d
        }
        trim()
    }

    fun sub(other: BigNat) {
        var borrow = 0L
        for (i in 0 until size) {
            val o = if (i < other.size) other.limbs[i].toLong() and MASK else 0L
            var v = (limbs[i].toLong() and MASK) - o - borrow
            borrow = if (v < 0) 1 else 0
            if (v < 0) v += 1L shl 32
            limbs[i] = v.toInt()
        }
        trim()
    }

    override fun compareTo(other: BigNat): Int {
        if (size != other.size) return size.compareTo(other.size)
        for (i in size - 1 downTo 0) {
            val a = limbs[i].toLong() and MASK
            val b = other.limbs[i].toLong() and MASK
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    private fun ensure(capacity: Int) {
        if (limbs.size < capacity) limbs = limbs.copyOf(maxOf(capacity, limbs.size * 2))
    }

    private fun trim() {
        while (size > 0 && limbs[size - 1] == 0) size--
    }

    companion object {
        private const val MASK = 0xffffffffL

        fun of(v: Long): BigNat = BigNat(intArrayOf(v.toInt(), (v ushr 32).toInt()), 2).apply { trim() }

        /** Sign of (a + b) - c without allocating. */
        fun compareSum(a: BigNat, b: BigNat, c: BigNat): Int {
            val n = maxOf(a.size, b.size, c.size) + 1
            // compare from the top: compute a + b limb by limb (carry from below needs a full pass)
            val sum = IntArray(n)
            var carry = 0L
            for (i in 0 until n) {
                val x = (if (i < a.size) a.limbs[i].toLong() and MASK else 0L) +
                    (if (i < b.size) b.limbs[i].toLong() and MASK else 0L) + carry
                sum[i] = x.toInt()
                carry = x ushr 32
            }
            for (i in n - 1 downTo 0) {
                val x = sum[i].toLong() and MASK
                val y = if (i < c.size) c.limbs[i].toLong() and MASK else 0L
                if (x != y) return x.compareTo(y)
            }
            return 0
        }
    }
}
