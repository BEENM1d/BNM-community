package com.beenm.bnm.core.overlay

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 第二悬浮窗的纯几何层。
 *
 * 这里不引用 Android View/WindowManager，方便 JVM 单测；
 * 具体窗口控制只把屏幕尺寸和密度传进来，然后照计算结果 updateViewLayout。
 */

enum class BnmSecondarySide { LEFT, RIGHT }

data class BnmOverlaySecondaryRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

data class BnmOverlaySecondaryLayout(
    val left: BnmOverlaySecondaryRect,
    val right: BnmOverlaySecondaryRect
)

data class BnmOverlaySecondaryMetrics(
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val statusBarPx: Int = 0,
    val density: Float = 1f
) {
    fun dp(value: Int): Int = max(1, (value * density).roundToInt())
}

/** 缩放边框：四个方向可任意组合，八方向只是四个布尔值的组合。 */
data class BnmSecondaryResizeEdges(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false
) {
    val any: Boolean get() = left || top || right || bottom
}

object BnmOverlaySecondaryGeometry {
    const val LEFT_DEFAULT_WIDTH_DP = 88
    const val RIGHT_DEFAULT_WIDTH_DP = 320
    const val LEFT_MIN_WIDTH_DP = 56
    const val RIGHT_MIN_WIDTH_DP = 180
    const val LEFT_MAX_WIDTH_FRACTION = 0.22f
    const val RIGHT_MAX_WIDTH_FRACTION = 0.48f
    const val LEFT_DEFAULT_WIDTH_FRACTION = 0.16f
    const val RIGHT_DEFAULT_WIDTH_FRACTION = 0.36f
    const val LEFT_MARGIN_FRACTION = 0.08f
    const val RIGHT_MARGIN_FRACTION = 0.06f
    const val TOP_FRACTION = 0.12f
    const val LEFT_HEIGHT_FRACTION = 0.42f
    const val RIGHT_HEIGHT_FRACTION = 0.50f
    const val LANDSCAPE_TOP_FRACTION = 0.08f
    const val LANDSCAPE_LEFT_HEIGHT_FRACTION = 0.64f
    const val LANDSCAPE_RIGHT_HEIGHT_FRACTION = 0.74f
    const val LANDSCAPE_LEFT_MIN_HEIGHT_DP = 270
    const val LANDSCAPE_RIGHT_MIN_HEIGHT_DP = 300
    const val MIN_GAP_FRACTION = 0.18f
    const val MIN_HEIGHT_DP = 120
    const val OUTER_MARGIN_DP = 4

    // 手机竖屏常见 360dp 宽：48% 只有 172.8dp，低于右侧 180dp 最小宽度。
    // 宽度上限的用途是给游戏区留空间；最小宽度决定内容是否可读，因此两者冲突时最小宽度优先，
    // 中间保留区仍由 clampLayout 在可用宽度内继续夹取。
    private fun leftMaxWidth(metrics: BnmOverlaySecondaryMetrics): Int =
        max(metrics.dp(LEFT_MIN_WIDTH_DP), (metrics.screenWidthPx * LEFT_MAX_WIDTH_FRACTION).roundToInt())

    private fun rightMaxWidth(metrics: BnmOverlaySecondaryMetrics): Int =
        max(metrics.dp(RIGHT_MIN_WIDTH_DP), (metrics.screenWidthPx * RIGHT_MAX_WIDTH_FRACTION).roundToInt())

    private fun leftMinWidth(metrics: BnmOverlaySecondaryMetrics): Int =
        metrics.dp(LEFT_MIN_WIDTH_DP)

    private fun rightMinWidth(metrics: BnmOverlaySecondaryMetrics): Int =
        metrics.dp(RIGHT_MIN_WIDTH_DP)

    private fun minHeight(metrics: BnmOverlaySecondaryMetrics): Int =
        min(metrics.dp(MIN_HEIGHT_DP), max(metrics.dp(48), metrics.screenHeightPx - safeTop(metrics)))

    private fun safeTop(metrics: BnmOverlaySecondaryMetrics): Int =
        max(0, metrics.statusBarPx) + metrics.dp(OUTER_MARGIN_DP)

    private fun outerMargin(metrics: BnmOverlaySecondaryMetrics): Int = metrics.dp(OUTER_MARGIN_DP)

    private fun gap(metrics: BnmOverlaySecondaryMetrics): Int =
        (metrics.screenWidthPx * MIN_GAP_FRACTION).roundToInt()

    private fun isLandscape(metrics: BnmOverlaySecondaryMetrics): Boolean =
        metrics.screenWidthPx > metrics.screenHeightPx

    fun defaultLayout(metrics: BnmOverlaySecondaryMetrics): BnmOverlaySecondaryLayout {
        val width = max(1, metrics.screenWidthPx)
        val height = max(1, metrics.screenHeightPx)
        val landscape = isLandscape(metrics)
        val leftWidth = min(metrics.dp(LEFT_DEFAULT_WIDTH_DP), (width * LEFT_DEFAULT_WIDTH_FRACTION).roundToInt())
            .coerceIn(leftMinWidth(metrics), leftMaxWidth(metrics))
        val rightWidth = min(metrics.dp(RIGHT_DEFAULT_WIDTH_DP), (width * RIGHT_DEFAULT_WIDTH_FRACTION).roundToInt())
            .coerceIn(rightMinWidth(metrics), rightMaxWidth(metrics))
        val top = safeTop(metrics) + (height * (if (landscape) LANDSCAPE_TOP_FRACTION else TOP_FRACTION)).roundToInt()
        val maxWindowHeight = max(minHeight(metrics), height - top - outerMargin(metrics))
        val leftDesired = if (landscape) {
            max((height * LANDSCAPE_LEFT_HEIGHT_FRACTION).roundToInt(), metrics.dp(LANDSCAPE_LEFT_MIN_HEIGHT_DP))
        } else {
            (height * LEFT_HEIGHT_FRACTION).roundToInt()
        }
        val rightDesired = if (landscape) {
            max((height * LANDSCAPE_RIGHT_HEIGHT_FRACTION).roundToInt(), metrics.dp(LANDSCAPE_RIGHT_MIN_HEIGHT_DP))
        } else {
            (height * RIGHT_HEIGHT_FRACTION).roundToInt()
        }
        val leftHeight = leftDesired.coerceIn(minHeight(metrics), maxWindowHeight)
        val rightHeight = rightDesired.coerceIn(minHeight(metrics), maxWindowHeight)
        val leftX = (width * LEFT_MARGIN_FRACTION).roundToInt()
        val rightX = width - (width * RIGHT_MARGIN_FRACTION).roundToInt() - rightWidth
        return clampLayout(
            BnmOverlaySecondaryLayout(
                left = BnmOverlaySecondaryRect(leftX, top, leftWidth, leftHeight),
                right = BnmOverlaySecondaryRect(rightX, top, rightWidth, rightHeight)
            ),
            metrics
        )
    }

    fun clampLayout(layout: BnmOverlaySecondaryLayout, metrics: BnmOverlaySecondaryMetrics): BnmOverlaySecondaryLayout {
        val width = max(1, metrics.screenWidthPx)
        val height = max(1, metrics.screenHeightPx)
        val margin = outerMargin(metrics)
        val topSafe = safeTop(metrics)
        val gap = gap(metrics)
        val minH = minHeight(metrics)
        val maxHeight = max(minH, height - topSafe - margin)
        var leftW = layout.left.width.coerceIn(leftMinWidth(metrics), leftMaxWidth(metrics))
        var rightW = layout.right.width.coerceIn(rightMinWidth(metrics), rightMaxWidth(metrics))
        var leftH = layout.left.height.coerceIn(minH, maxHeight)
        var rightH = layout.right.height.coerceIn(minH, maxHeight)

        // 极端窄屏/分屏：优先保证中间游戏区，必要时继续压缩宽度到 1px。
        val available = max(2, width - margin * 2 - gap)
        if (leftW + rightW > available) {
            val keepLeft = min(leftW, max(1, available - 1))
            leftW = keepLeft
            rightW = min(rightW, max(1, available - leftW))
        }

        var leftX = layout.left.x.coerceIn(margin, max(margin, width - margin - leftW))
        var rightX = layout.right.x.coerceIn(margin, max(margin, width - margin - rightW))
        var leftY = layout.left.y.coerceIn(topSafe, max(topSafe, height - margin - leftH))
        var rightY = layout.right.y.coerceIn(topSafe, max(topSafe, height - margin - rightH))

        val minRightX = leftX + leftW + gap
        if (rightX < minRightX) {
            val shifted = minRightX
            if (shifted + rightW <= width - margin) {
                rightX = shifted
            } else {
                rightX = max(margin, width - margin - rightW)
                leftX = max(margin, rightX - gap - leftW)
            }
        }
        if (leftX + leftW + gap > rightX) {
            leftX = max(margin, rightX - gap - leftW)
        }
        if (rightX + rightW > width - margin) {
            rightX = max(margin, width - margin - rightW)
        }

        return BnmOverlaySecondaryLayout(
            left = BnmOverlaySecondaryRect(leftX, leftY, leftW, leftH),
            right = BnmOverlaySecondaryRect(rightX, rightY, rightW, rightH)
        )
    }

    fun moveWindow(
        side: BnmSecondarySide,
        layout: BnmOverlaySecondaryLayout,
        dx: Int,
        dy: Int,
        metrics: BnmOverlaySecondaryMetrics
    ): BnmOverlaySecondaryLayout {
        val current = clampLayout(layout, metrics)
        val width = max(1, metrics.screenWidthPx)
        val height = max(1, metrics.screenHeightPx)
        val margin = outerMargin(metrics)
        val gap = gap(metrics)
        val target = if (side == BnmSecondarySide.LEFT) current.left else current.right
        val minX = when (side) {
            BnmSecondarySide.LEFT -> margin
            BnmSecondarySide.RIGHT -> max(margin, current.left.right + gap)
        }
        val maxX = when (side) {
            BnmSecondarySide.LEFT -> max(minX, min(width - margin - target.width, current.right.x - gap - target.width))
            BnmSecondarySide.RIGHT -> max(minX, width - margin - target.width)
        }
        val minY = safeTop(metrics)
        val maxY = max(minY, height - margin - target.height)
        val moved = target.copy(
            x = (target.x + dx).coerceIn(minX, maxX),
            y = (target.y + dy).coerceIn(minY, maxY)
        )
        return clampLayout(
            if (side == BnmSecondarySide.LEFT) current.copy(left = moved) else current.copy(right = moved),
            metrics
        )
    }

    fun resizeWindow(
        side: BnmSecondarySide,
        layout: BnmOverlaySecondaryLayout,
        edges: BnmSecondaryResizeEdges,
        dx: Int,
        dy: Int,
        metrics: BnmOverlaySecondaryMetrics
    ): BnmOverlaySecondaryLayout {
        if (!edges.any) return clampLayout(layout, metrics)
        val current = clampLayout(layout, metrics)
        val width = max(1, metrics.screenWidthPx)
        val height = max(1, metrics.screenHeightPx)
        val margin = outerMargin(metrics)
        val gap = gap(metrics)
        val target = if (side == BnmSecondarySide.LEFT) current.left else current.right
        val minW = if (side == BnmSecondarySide.LEFT) leftMinWidth(metrics) else rightMinWidth(metrics)
        val maxW = if (side == BnmSecondarySide.LEFT) leftMaxWidth(metrics) else rightMaxWidth(metrics)
        val minH = minHeight(metrics)
        val minX = when (side) {
            BnmSecondarySide.LEFT -> margin
            BnmSecondarySide.RIGHT -> max(margin, current.left.right + gap)
        }
        val maxRight = when (side) {
            BnmSecondarySide.LEFT -> max(minX + minW, current.right.x - gap)
            BnmSecondarySide.RIGHT -> width - margin
        }

        var x1 = target.x
        var y1 = target.y
        var x2 = target.right
        var y2 = target.bottom

        if (edges.left) {
            x1 = (x1 + dx).coerceIn(max(minX, x2 - maxW), x2 - minW)
        }
        if (edges.right) {
            x2 = (x2 + dx).coerceIn(x1 + minW, min(maxRight, x1 + maxW))
        }
        if (edges.top) {
            y1 = (y1 + dy).coerceIn(safeTop(metrics), y2 - minH)
        }
        if (edges.bottom) {
            y2 = (y2 + dy).coerceIn(y1 + minH, height - margin)
        }
        if (x1 < minX) x1 = minX
        if (x2 > maxRight) x2 = maxRight
        if (x2 - x1 < minW) {
            if (edges.left) x1 = max(minX, x2 - minW) else x2 = min(maxRight, x1 + minW)
        }

        val resized = BnmOverlaySecondaryRect(
            x = x1,
            y = y1,
            width = max(1, x2 - x1),
            height = max(1, y2 - y1)
        )
        return clampLayout(
            if (side == BnmSecondarySide.LEFT) current.copy(left = resized) else current.copy(right = resized),
            metrics
        )
    }

    /** 保存为屏幕比例，横竖屏切换后按新屏幕重算。 */
    fun encodeLayout(layout: BnmOverlaySecondaryLayout, metrics: BnmOverlaySecondaryMetrics): JSONObject {
        val w = max(1, metrics.screenWidthPx).toFloat()
        val h = max(1, metrics.screenHeightPx).toFloat()
        return JSONObject()
            .put("left", encodeRect(layout.left, w, h))
            .put("right", encodeRect(layout.right, w, h))
    }

    private fun encodeRect(rect: BnmOverlaySecondaryRect, w: Float, h: Float): JSONObject = JSONObject()
        .put("x", rect.x / w.toDouble())
        .put("y", rect.y / h.toDouble())
        .put("w", rect.width / w.toDouble())
        .put("h", rect.height / h.toDouble())

    fun encodeLayoutText(layout: BnmOverlaySecondaryLayout, metrics: BnmOverlaySecondaryMetrics): String =
        encodeLayout(layout, metrics).toString()

    fun decodeLayout(text: String?, metrics: BnmOverlaySecondaryMetrics): BnmOverlaySecondaryLayout? {
        if (text.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(text)
            val left = decodeRect(root.optJSONObject("left"), metrics) ?: return null
            val right = decodeRect(root.optJSONObject("right"), metrics) ?: return null
            clampLayout(BnmOverlaySecondaryLayout(left, right), metrics)
        }.getOrNull()
    }

    private fun decodeRect(raw: JSONObject?, metrics: BnmOverlaySecondaryMetrics): BnmOverlaySecondaryRect? {
        if (raw == null) return null
        val x = raw.optDouble("x", Double.NaN)
        val y = raw.optDouble("y", Double.NaN)
        val w = raw.optDouble("w", Double.NaN)
        val h = raw.optDouble("h", Double.NaN)
        if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) return null
        if (w <= 0 || h <= 0) return null
        val screenW = max(1, metrics.screenWidthPx)
        val screenH = max(1, metrics.screenHeightPx)
        return BnmOverlaySecondaryRect(
            x = (x * screenW).roundToInt(),
            y = (y * screenH).roundToInt(),
            width = (w * screenW).roundToInt().coerceAtLeast(1),
            height = (h * screenH).roundToInt().coerceAtLeast(1)
        )
    }

    fun orientationKey(metrics: BnmOverlaySecondaryMetrics): String =
        if (metrics.screenWidthPx > metrics.screenHeightPx) "landscape" else "portrait"
}
