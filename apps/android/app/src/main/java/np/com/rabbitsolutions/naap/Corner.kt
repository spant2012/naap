package np.com.rabbitsolutions.naap

import java.nio.ByteBuffer
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Finds a clear corner (of a board, door, sheet or tile) near the middle of a small camera patch.
 * Uses the Shi-Tomasi test: a corner is where brightness changes strongly in two directions.
 * It only answers when the corner is much stronger than everything else nearby, so it fails safe.
 */
object Corner {
    data class Hit(val x: Float, val y: Float, val score: Float)

    private var gray = FloatArray(0)
    private var gx = FloatArray(0)
    private var gy = FloatArray(0)

    /** [buf] holds an n×n RGBA patch, bottom row first (as OpenGL reads it). Returns a point in patch pixels, top row first. */
    fun find(buf: ByteBuffer, n: Int, radius: Float, near: Hit?): Hit? {
        if (gray.size != n * n) { gray = FloatArray(n * n); gx = FloatArray(n * n); gy = FloatArray(n * n) }
        for (y in 0 until n) for (x in 0 until n) {
            val i = ((n - 1 - y) * n + x) * 4
            val r = buf.get(i).toInt() and 255; val g = buf.get(i + 1).toInt() and 255; val b = buf.get(i + 2).toInt() and 255
            gray[y * n + x] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        }
        for (y in 1 until n - 1) for (x in 1 until n - 1) {
            val i = y * n + x
            gx[i] = (gray[i - n + 1] + 2 * gray[i + 1] + gray[i + n + 1]) - (gray[i - n - 1] + 2 * gray[i - 1] + gray[i + n - 1])
            gy[i] = (gray[i + n - 1] + 2 * gray[i + n] + gray[i + n + 1]) - (gray[i - n - 1] + 2 * gray[i - n] + gray[i - n + 1])
        }
        val c = (n - 1) / 2f
        val w = 3   // 7×7 window
        var best = 0f; var bx = 0; var by = 0
        var second = 0f
        var sum = 0f; var cnt = 0
        val scores = FloatArray(n * n)
        for (y in w + 1 until n - w - 1) for (x in w + 1 until n - w - 1) {
            var a = 0f; var bb = 0f; var cc = 0f
            for (v in -w..w) { var k = (y + v) * n + x - w; for (u in -w..w) { val ix = gx[k]; val iy = gy[k]; a += ix * ix; bb += ix * iy; cc += iy * iy; k++ } }
            val tr = (a + cc) / 2; val det = a * cc - bb * bb
            val minEig = tr - sqrt((tr * tr - det).coerceAtLeast(0f))
            scores[y * n + x] = minEig
            sum += minEig; cnt++
        }
        val mean = if (cnt > 0) sum / cnt else 0f
        for (y in w + 1 until n - w - 1) for (x in w + 1 until n - w - 1) {
            if (hypot(x - c, y - c) > radius) continue
            val s = scores[y * n + x]
            if (s > best) { best = s; bx = x; by = y }
        }
        // the strongest corner must stand out: well above the patch's average, and clearly ahead of any other corner
        for (y in w + 1 until n - w - 1) for (x in w + 1 until n - w - 1) {
            if (hypot(x - c, y - c) > radius || hypot((x - bx).toFloat(), (y - by).toFloat()) < 8f) continue
            val s = scores[y * n + x]
            if (s > second) second = s
        }
        val strongEnough = best > 0.6f && best > 8f * mean
        val clear = second < 0.75f * best
        // stay on the corner we already had if it's still there, so the ring doesn't flicker
        if (near != null) {
            val nx = near.x.toInt().coerceIn(w + 1, n - w - 2); val ny = near.y.toInt().coerceIn(w + 1, n - w - 2)
            var keep = 0f; var kx = nx; var ky = ny
            for (y in ny - 3..ny + 3) for (x in nx - 3..nx + 3) {
                if (x < w + 1 || y < w + 1 || x >= n - w - 1 || y >= n - w - 1) continue
                val s = scores[y * n + x]; if (s > keep) { keep = s; kx = x; ky = y }
            }
            if (keep > 0.6f * near.score && keep > 0.5f && hypot(kx - c, ky - c) <= radius) return refine(scores, n, kx, ky, keep)
        }
        if (!strongEnough || !clear) return null
        return refine(scores, n, bx, by, best)
    }

    /** Sub-pixel position from the scores around the peak. */
    private fun refine(s: FloatArray, n: Int, x: Int, y: Int, v: Float): Hit {
        fun at(a: Int, b: Int) = s[b * n + a]
        val dx = (at(x + 1, y) - at(x - 1, y)) / (2 * (2 * v - at(x + 1, y) - at(x - 1, y)).coerceAtLeast(1e-6f))
        val dy = (at(x, y + 1) - at(x, y - 1)) / (2 * (2 * v - at(x, y + 1) - at(x, y - 1)).coerceAtLeast(1e-6f))
        return Hit(x + dx.coerceIn(-0.5f, 0.5f), y + dy.coerceIn(-0.5f, 0.5f), v)
    }
}
