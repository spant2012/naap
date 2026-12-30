package np.com.rabbitsolutions.naap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

class MathTest {
    @Test fun formatsLengths() {
        assertEquals("123.5 cm", Units.len(1.2346f, "cm"))
        assertEquals("1.234 m", Units.len(1.2341f, "m"))
        assertEquals("1235 mm", Units.len(1.2346f, "mm"))
        assertEquals("1′ 0″", Units.len(0.3048f, "ft"))
        assertEquals("4′ 0⅝″", Units.len(1.2345f, "ft"))
        assertEquals("12.00 in", Units.len(0.3048f, "in"))
    }

    @Test fun formatsAreas() {
        assertEquals("6.00 m²", Units.area(6f, "cm"))
        assertEquals("625 cm²", Units.area(0.0625f, "cm"))
        assertEquals("10.76 ft²", Units.area(1f, "ft"))
    }

    @Test fun nepaliLandUnits() {
        assertEquals("1 ropani", Units.landArea(508.72f, "ropani"))
        assertEquals("2 aana", Units.landArea(63.6f, "ropani"))
        assertEquals("1 kattha", Units.landArea(338.63f, "bigha"))
        assertNull(Units.landArea(100f, "off"))
    }

    @Test fun shapes() {
        val sq = listOf(floatArrayOf(0f, 0f, 0f), floatArrayOf(2f, 0f, 0f), floatArrayOf(2f, 0f, 3f), floatArrayOf(0f, 0f, 3f))
        assertEquals(6f, V.polyArea(sq), 1e-5f)
        assertEquals(10f, V.pathLen(sq, true), 1e-5f)
        assertEquals(90f, V.angleAt(sq[0], sq[1], sq[2]), 1e-3f)
        // a tilted square on a wall gives the same area
        val wall = sq.map { floatArrayOf(it[0], it[2], 0.5f) }
        assertEquals(6f, V.polyArea(wall), 1e-5f)
    }

    @Test fun heightFromAim() {
        val a = Math.toRadians(20.0)
        val d = floatArrayOf(0f, sin(a).toFloat(), -kotlin.math.cos(a).toFloat())
        val h = V.rayHeight(floatArrayOf(0f, 0f, -2f), floatArrayOf(0f, 1.5f, 0f), d)
        assertNotNull(h)
        assertEquals(1.5f + 2f * tan(a).toFloat(), h!!, 1e-4f)
        // looking away from the base gives no height
        assertNull(V.rayHeight(floatArrayOf(0f, 0f, -2f), floatArrayOf(0f, 1.5f, 0f), floatArrayOf(0f, 0f, 1f)))
    }

    @Test fun photoScaleFromSheet() {
        // an A4 sheet photographed at an angle: its corners land on a skewed quad
        val img = listOf(doubleArrayOf(310.0, 402.0), doubleArrayOf(612.0, 380.0), doubleArrayOf(655.0, 790.0), doubleArrayOf(290.0, 820.0))
        val real = listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(0.210, 0.0), doubleArrayOf(0.210, 0.297), doubleArrayOf(0.0, 0.297))
        val h = H.solve(img, real)!!
        img.forEachIndexed { i, p -> val q = H.apply(h, p[0], p[1]); assertEquals(real[i][0], q[0], 1e-9); assertEquals(real[i][1], q[1], 1e-9) }
        // and back the other way: a 1 m line on the same surface measures 1 m
        val inv = H.solve(real, img)!!
        val a = H.apply(inv, 0.1, 0.1); val b = H.apply(inv, 1.1, 0.1)
        val a2 = H.apply(h, a[0], a[1]); val b2 = H.apply(h, b[0], b[1])
        assertEquals(1.0, hypot(b2[0] - a2[0], b2[1] - a2[1]), 1e-6)
    }

    @Test fun planner() {
        val parts = listOf(Part("floor", 12f), Part("per", 14f), Part("h", 2.7f), Part("wall", 37.8f))
        val o = Planner.calc(parts, Planner.In(doors = 1, windows = 2, coats = 2, coverage = 10f, tileCm = 60f))
        assertEquals(37.8f - 1.9f - 3f, o.paintable, 1e-4f)
        assertEquals((37.8f - 4.9f) * 2 / 10, o.litres, 1e-4f)
        assertEquals(37, o.tiles)   // 12 / 0.36 = 33.3, +10% = 36.7, rounded up
        assertEquals(13.1f, o.skirting, 1e-4f)
    }

    // ---- corner finder on made-up camera patches ----

    private fun patch(n: Int, f: (Int, Int) -> Float): ByteBuffer {
        val b = ByteBuffer.allocate(n * n * 4)
        for (yTop in 0 until n) for (x in 0 until n) {
            val v = (f(x, yTop).coerceIn(0f, 1f) * 255).toInt().toByte()
            val i = ((n - 1 - yTop) * n + x) * 4   // stored bottom row first, like OpenGL
            b.put(i, v); b.put(i + 1, v); b.put(i + 2, v); b.put(i + 3, -1)
        }
        return b
    }

    private val rnd = Random(4)
    private fun blur(n: Int, f: (Int, Int) -> Float): (Int, Int) -> Float {
        val raw = Array(n) { y -> FloatArray(n) { x -> f(x, y) + (rnd.nextGaussian() * 0.02).toFloat() } }
        return { x, y ->
            var s = 0f; var c = 0
            for (v in -1..1) for (u in -1..1) { val yy = (y + v).coerceIn(0, n - 1); val xx = (x + u).coerceIn(0, n - 1); s += raw[yy][xx]; c++ }
            s / c
        }
    }

    @Test fun findsAClearCorner() {
        val n = 130
        val b = patch(n, blur(n) { x, y -> 0.4f + if (x >= 58 && y >= 70) 0.35f else 0f })
        val h = Corner.find(b, n, 40f, null)
        assertNotNull(h)
        assertTrue("corner at ${h!!.x}, ${h.y}", hypot(h.x - 58f, h.y - 70f) < 3.5f)
    }

    @Test fun ignoresEdgesFlatAndBusy() {
        val n = 130
        assertNull(Corner.find(patch(n, blur(n) { x, _ -> 0.4f + if (x >= 64) 0.35f else 0f }), n, 40f, null))
        assertNull(Corner.find(patch(n, blur(n) { _, _ -> 0.45f }), n, 40f, null))
        assertNull(Corner.find(patch(n, blur(n) { x, y -> 0.4f + 0.3f * (((x / 12) + (y / 12)) % 2) }), n, 40f, null))
        assertNull(Corner.find(patch(n) { _, _ -> rnd.nextFloat() }, n, 40f, null))
    }
}
