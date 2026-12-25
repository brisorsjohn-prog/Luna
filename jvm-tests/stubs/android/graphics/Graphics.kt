// Compile-check stub of the Android graphics API used by the engine (test-only; never shipped).
package android.graphics

class Bitmap {
    enum class Config { ARGB_8888, RGB_565 }
    companion object {
        fun createBitmap(w: Int, h: Int, config: Config): Bitmap = Bitmap()
        fun createBitmap(pixels: IntArray, w: Int, h: Int, config: Config): Bitmap = Bitmap()
    }
}
class Matrix
class RectF(var left: Float = 0f, var top: Float = 0f, var right: Float = 0f, var bottom: Float = 0f)
class DashPathEffect(intervals: FloatArray, phase: Float)
class BlurMaskFilter(radius: Float, style: BlurMaskFilter.Blur) {
    enum class Blur { NORMAL, SOLID, OUTER, INNER }
}

class Typeface {
    companion object {
        fun create(family: Typeface?, style: Int, italic: Boolean): Typeface = Typeface()
        fun create(family: String?, style: Int): Typeface = Typeface()
    }
}

open class Shader {
    enum class TileMode { CLAMP, REPEAT, MIRROR }
}
class LinearGradient(x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, positions: FloatArray?, tile: Shader.TileMode) : Shader()
class RadialGradient(cx: Float, cy: Float, r: Float, colors: IntArray, positions: FloatArray?, tile: Shader.TileMode) : Shader()
class BitmapShader(bitmap: Bitmap, tx: Shader.TileMode, ty: Shader.TileMode) : Shader()

class Paint {
    enum class Style { FILL, STROKE, FILL_AND_STROKE }
    enum class Cap { BUTT, ROUND, SQUARE }
    enum class Join { MITER, ROUND, BEVEL }
    enum class Align { LEFT, CENTER, RIGHT }
    var isAntiAlias = false
    var isDither = false
    var isSubpixelText = false
    var style: Style = Style.FILL
    var color: Int = 0
    var alpha: Int = 255
    var strokeWidth: Float = 0f
    var strokeCap: Cap = Cap.BUTT
    var strokeJoin: Join = Join.MITER
    var shader: Shader? = null
    var pathEffect: DashPathEffect? = null
    var maskFilter: BlurMaskFilter? = null
    var typeface: Typeface? = null
    var textSize: Float = 0f
    var letterSpacing: Float = 0f
    var textAlign: Align = Align.LEFT
    fun reset() { shader = null; pathEffect = null; maskFilter = null; alpha = 255 }
    fun setShadowLayer(r: Float, dx: Float, dy: Float, color: Int) {}
    fun measureText(text: String): Float = text.length * textSize * 0.5f
    fun ascent(): Float = -textSize * 0.8f
    fun descent(): Float = textSize * 0.2f
}

class Path {
    enum class Direction { CW, CCW }
    enum class FillType { WINDING, EVEN_ODD, INVERSE_WINDING, INVERSE_EVEN_ODD }
    var fillType: FillType = FillType.WINDING
    fun moveTo(x: Float, y: Float) {}
    fun lineTo(x: Float, y: Float) {}
    fun close() {}
    fun addRoundRect(l: Float, t: Float, r: Float, b: Float, rx: Float, ry: Float, dir: Direction) {}
    fun addOval(l: Float, t: Float, r: Float, b: Float, dir: Direction) {}
    fun addCircle(x: Float, y: Float, r: Float, dir: Direction) {}
}

class Canvas() {
    constructor(bitmap: Bitmap) : this()
    fun save(): Int = 0
    fun restore() {}
    fun translate(dx: Float, dy: Float) {}
    fun scale(sx: Float, sy: Float) {}
    fun rotate(deg: Float) {}
    fun clipRect(l: Float, t: Float, r: Float, b: Float) {}
    fun drawRect(l: Float, t: Float, r: Float, b: Float, p: Paint) {}
    fun drawCircle(x: Float, y: Float, r: Float, p: Paint) {}
    fun drawOval(oval: RectF, p: Paint) {}
    fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, p: Paint) {}
    fun drawPath(path: Path, p: Paint) {}
    fun drawText(text: String, x: Float, y: Float, p: Paint) {}
    fun drawBitmap(bitmap: Bitmap, m: Matrix?, p: Paint?) {}
    fun drawBitmap(bitmap: Bitmap, x: Float, y: Float, p: Paint?) {}
}
