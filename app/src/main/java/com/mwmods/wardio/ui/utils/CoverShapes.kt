package com.mwmods.wardio.ui.utils

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * أشكال غلاف الأغنية. القيم 0..2 هي القيم القديمة المحفوظة في الإعدادات (افتراضي / مربع / دائري)
 * ولا يجوز تغييرها، والأشكال الجديدة تبدأ من 3.
 *
 * الأشكال الجديدة مرسومة بـ Path يدويًا بدون أي مكتبة إضافية، فلا تزيد حجم التطبيق ولا تثقل الأجهزة الضعيفة.
 * الدوران والتأثير الأسطواني (Vinyl) يبقيان للشكل الدائري فقط (2) كما كانا.
 */
object CoverShapes {
    const val DEFAULT = 0
    const val SQUARE = 1
    const val CIRCLE = 2
    const val SQUIRCLE = 3
    const val HEXAGON = 4
    const val HEART = 5
    const val STAR = 6
    const val FLOWER = 7
    const val COOKIE = 8
    const val DIAMOND = 9
    const val ARCH = 10

    /** أكبر قيمة شكل معروفة (تُستعمل لتقييد القيم المحفوظة). */
    const val MAX_ID = ARCH

    /** ترتيب ظهور الأشكال في شاشة التخصيص. */
    val all: List<Int> = listOf(
        DEFAULT, SQUARE, CIRCLE,
        SQUIRCLE, HEXAGON, HEART, STAR,
        FLOWER, COOKIE, DIAMOND, ARCH
    )

    /**
     * يعيد الـ Shape المناسب لقيمة [id].
     * [defaultCorner] نصف قطر الزوايا للشكل الافتراضي، و[squareCorner] للشكل المربع (يختلف من مكان لآخر).
     * أي قيمة غير معروفة ترجع للشكل الافتراضي.
     */
    fun of(id: Int, defaultCorner: Dp, squareCorner: Dp = 0.dp): Shape = pathShapeOf(id) ?: when (id) {
        SQUARE -> RoundedCornerShape(squareCorner)
        CIRCLE -> CircleShape
        else -> RoundedCornerShape(defaultCorner)
    }

    /**
     * الأشكال المخصّصة فقط (3..10)، و null للافتراضي والمربع والدائري.
     * يستعملها الويدجت لرسم القناع على Bitmap لأنه لا يستطيع استعمال Compose.
     */
    fun pathShapeOf(id: Int): CoverPathShape? = when (id) {
        SQUIRCLE -> SquircleCoverShape
        HEXAGON -> HexagonCoverShape
        HEART -> HeartCoverShape
        STAR -> StarCoverShape
        FLOWER -> FlowerCoverShape
        COOKIE -> CookieCoverShape
        DIAMOND -> DiamondCoverShape
        ARCH -> ArchCoverShape
        else -> null
    }
}

/**
 * أساس الأشكال المخصّصة. [buildPath] متاحة للخارج حتى يرسم توهج الغلاف الهالة حول الشكل الحقيقي نفسه.
 */
abstract class CoverPathShape : Shape {
    abstract fun buildPath(size: Size): Path

    final override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline = Outline.Generic(buildPath(size))
}

// ───────────────────────── الأشكال ─────────────────────────

/** مربع بحواف ناعمة جدًا (Superellipse). */
object SquircleCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val steps = 128
        val e = 2f / 4.5f
        val path = Path()
        for (i in 0..steps) {
            val t = (i.toFloat() / steps) * 2f * PI.toFloat()
            val c = cos(t)
            val s = sin(t)
            val x = cx + cx * sign(c) * abs(c).pow(e)
            val y = cy + cy * sign(s) * abs(s).pow(e)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }
}

/** سداسي بزوايا مدوّرة، رأسه للأعلى. */
object HexagonCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path {
        val pts = fitToBox(regularPolygon(6, -PI.toFloat() / 2f), size)
        return roundedPolygonPath(pts, min(size.width, size.height) * 0.12f)
    }
}

/** معيّن (مربع مائل) بزوايا مدوّرة. */
object DiamondCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path {
        val pts = fitToBox(regularPolygon(4, -PI.toFloat() / 2f), size)
        return roundedPolygonPath(pts, min(size.width, size.height) * 0.10f)
    }
}

/** نجمة خماسية بأطراف مدوّرة. */
object StarCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path {
        val start = -PI.toFloat() / 2f
        val raw = ArrayList<Offset>(10)
        for (i in 0 until 10) {
            val a = start + i * PI.toFloat() / 5f
            val r = if (i % 2 == 0) 1f else 0.52f
            raw.add(Offset(cos(a) * r, sin(a) * r))
        }
        val pts = fitToBox(raw, size)
        return roundedPolygonPath(pts, min(size.width, size.height) * 0.07f)
    }
}

/** قلب. */
object HeartCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path {
        val steps = 180
        val raw = ArrayList<Offset>(steps)
        for (i in 0 until steps) {
            val t = (i.toFloat() / steps) * 2f * PI.toFloat()
            val x = 16f * sin(t).pow(3)
            val y = -(13f * cos(t) - 5f * cos(2f * t) - 2f * cos(3f * t) - cos(4f * t))
            raw.add(Offset(x, y))
        }
        val pts = fitToBox(raw, size)
        val path = Path()
        pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        path.close()
        return path
    }
}

/** زهرة بثماني بتلات. */
object FlowerCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path = lobedCirclePath(size, lobes = 8, depth = 0.26f)
}

/** حواف مموّجة ناعمة (بسكويت). */
object CookieCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path = lobedCirclePath(size, lobes = 12, depth = 0.07f)
}

/** قوس: نصف دائرة من الأعلى وقاعدة مستقيمة بزوايا خفيفة. */
object ArchCoverShape : CoverPathShape() {
    override fun buildPath(size: Size): Path {
        val w = size.width
        val h = size.height
        val r = w / 2f
        val c = min(w, h) * 0.10f
        val path = Path()
        path.moveTo(0f, r)
        path.arcTo(Rect(0f, 0f, w, 2f * r), 180f, 180f, false)
        path.lineTo(w, h - c)
        path.quadraticBezierTo(w, h, w - c, h)
        path.lineTo(c, h)
        path.quadraticBezierTo(0f, h, 0f, h - c)
        path.close()
        return path
    }
}

// ───────────────────────── أدوات مساعدة ─────────────────────────

/** نقاط مضلّع منتظم نصف قطره 1 ومركزه (0,0). */
private fun regularPolygon(sides: Int, rotation: Float): List<Offset> =
    List(sides) { i ->
        val a = rotation + i * 2f * PI.toFloat() / sides
        Offset(cos(a), sin(a))
    }

/** يكبّر/يصغّر النقاط بنسبة موحّدة لتملأ الصندوق ويوسّطها فيه. */
private fun fitToBox(points: List<Offset>, size: Size): List<Offset> {
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for (p in points) {
        if (p.x < minX) minX = p.x
        if (p.x > maxX) maxX = p.x
        if (p.y < minY) minY = p.y
        if (p.y > maxY) maxY = p.y
    }
    val bw = maxX - minX
    val bh = maxY - minY
    val scale = min(size.width / bw, size.height / bh)
    val ox = (size.width - bw * scale) / 2f - minX * scale
    val oy = (size.height - bh * scale) / 2f - minY * scale
    return points.map { Offset(it.x * scale + ox, it.y * scale + oy) }
}

/** مضلّع بزوايا مدوّرة: كل زاوية تُستبدل بمنحنى تربيعي يمر قرب الرأس. */
private fun roundedPolygonPath(points: List<Offset>, radius: Float): Path {
    val n = points.size
    val path = Path()
    for (i in 0 until n) {
        val prev = points[(i - 1 + n) % n]
        val cur = points[i]
        val next = points[(i + 1) % n]
        val toPrev = prev - cur
        val toNext = next - cur
        val lenPrev = toPrev.getDistance()
        val lenNext = toNext.getDistance()
        val d = min(radius, min(lenPrev, lenNext) / 2f)
        val start = cur + toPrev * (d / lenPrev)
        val end = cur + toNext * (d / lenNext)
        if (i == 0) path.moveTo(start.x, start.y) else path.lineTo(start.x, start.y)
        path.quadraticBezierTo(cur.x, cur.y, end.x, end.y)
    }
    path.close()
    return path
}

/** دائرة ذات فصوص: [lobes] عدد البروزات و[depth] عمق التقعّر بين البروزات (0..1). بروز يشير للأعلى. */
private fun lobedCirclePath(size: Size, lobes: Int, depth: Float): Path {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val radius = min(size.width, size.height) / 2f
    val steps = 240
    val path = Path()
    for (i in 0..steps) {
        val t = (i.toFloat() / steps) * 2f * PI.toFloat()
        val phase = lobes * (t + PI.toFloat() / 2f)
        val r = radius * (1f - depth * (1f - cos(phase)) / 2f)
        val x = cx + r * cos(t)
        val y = cy + r * sin(t)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}
