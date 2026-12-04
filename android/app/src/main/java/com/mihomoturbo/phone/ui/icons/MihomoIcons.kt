package com.mihomoturbo.phone.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * 轻量 1.5dp 线性矢量图标集（Lucide 风格，24dp 画布，圆头圆角描边）。
 * 全仓库严格零表情符号，且严禁引入 material-icons-extended 造成包体膨胀。
 */
object MihomoIcons {

    private fun strokeIcon(
        name: String,
        vararg pathData: String,
        strokeWidth: Float = 1.5f,
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        for (data in pathData) {
            builder.addPath(
                pathData = PathParser().parsePathString(data).toNodes(),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    private fun circlePath(cx: Float, cy: Float, r: Float): String {
        val left = cx - r
        val right = cx + r
        return "M $left $cy A $r $r 0 0 1 $right $cy A $r $r 0 0 1 $left $cy Z"
    }

    private fun roundedRectPath(x: Float, y: Float, w: Float, h: Float, r: Float): String {
        val right = x + w
        val bottom = y + h
        if (r <= 0f) {
            return "M $x $y H $right V $bottom H $x Z"
        }
        val x1 = x + r
        val x2 = right - r
        val y1 = y + r
        val y2 = bottom - r
        return "M $x1 $y H $x2 A $r $r 0 0 1 $right $y1 V $y2 A $r $r 0 0 1 $x2 $bottom H $x1 A $r $r 0 0 1 $x $y2 V $y1 A $r $r 0 0 1 $x1 $y Z"
    }

    val Power: ImageVector by lazy {
        strokeIcon(
            "Power",
            "M 12 2 V 12",
            "M 18.4 6.6 A 9 9 0 1 1 5.63 6.64",
        )
    }

    val Globe: ImageVector by lazy {
        strokeIcon(
            "Globe",
            circlePath(12f, 12f, 10f),
            "M 2 12 H 22",
            "M 12 2 A 4 10 0 0 1 12 22 A 4 10 0 0 1 12 2",
        )
    }

    val Shield: ImageVector by lazy {
        strokeIcon(
            "Shield",
            "M 20 13 C 20 18 16.5 20.5 12.34 21.95 A 1 1 0 0 1 11.67 21.94 C 7.5 20.5 4 18 4 13 V 6 A 1 1 0 0 1 5 5 C 7 5 9.5 3.8 11.24 2.28 A 1.17 1.17 0 0 1 12.76 2.28 C 14.51 3.81 17 5 19 5 A 1 1 0 0 1 20 6 Z",
        )
    }

    val Layers: ImageVector by lazy {
        strokeIcon(
            "Layers",
            "M 12 2 L 2 7 L 12 12 L 22 7 Z",
            "M 2 12 L 12 17 L 22 12",
            "M 2 17 L 12 22 L 22 17",
        )
    }

    val Settings: ImageVector by lazy {
        strokeIcon(
            "Settings",
            "M 12.22 2 h -0.44 a 2 2 0 0 0 -2 2 v 0.18 a 2 2 0 0 1 -1 1.73 l -0.43 0.25 a 2 2 0 0 1 -2 0 l -0.15 -0.08 a 2 2 0 0 0 -2.73 0.73 l -0.22 0.38 a 2 2 0 0 0 0.73 2.73 l 0.15 0.1 a 2 2 0 0 1 1 1.72 v 0.51 a 2 2 0 0 1 -1 1.74 l -0.15 0.09 a 2 2 0 0 0 -0.73 2.73 l 0.22 0.38 a 2 2 0 0 0 2.73 0.73 l 0.15 -0.08 a 2 2 0 0 1 2 0 l 0.43 0.25 a 2 2 0 0 1 1 1.73 V 20 a 2 2 0 0 0 2 2 h 0.44 a 2 2 0 0 0 2 -2 v -0.18 a 2 2 0 0 1 1 -1.73 l 0.43 -0.25 a 2 2 0 0 1 2 0 l 0.15 0.08 a 2 2 0 0 0 2.73 -0.73 l 0.22 -0.39 a 2 2 0 0 0 -0.73 -2.73 l -0.15 -0.08 a 2 2 0 0 1 -1 -1.74 v -0.5 a 2 2 0 0 1 1 -1.74 l 0.15 -0.09 a 2 2 0 0 0 0.73 -2.73 l -0.22 -0.38 a 2 2 0 0 0 -2.73 -0.73 l -0.15 0.08 a 2 2 0 0 1 -2 0 l -0.43 -0.25 a 2 2 0 0 1 -1 -1.73 V 4 a 2 2 0 0 0 -2 -2 z",
            circlePath(12f, 12f, 3f),
        )
    }

    val Sun: ImageVector by lazy {
        strokeIcon(
            "Sun",
            circlePath(12f, 12f, 4f),
            "M 12 2 V 4",
            "M 12 20 V 22",
            "M 4.93 4.93 L 6.34 6.34",
            "M 17.66 17.66 L 19.07 19.07",
            "M 2 12 H 4",
            "M 20 12 H 22",
            "M 6.34 17.66 L 4.93 19.07",
            "M 19.07 4.93 L 17.66 6.34",
        )
    }

    val Moon: ImageVector by lazy {
        strokeIcon(
            "Moon",
            "M 12 3 A 6 6 0 0 0 21 12 A 9 9 0 1 1 12 3 Z",
        )
    }

    val Search: ImageVector by lazy {
        strokeIcon(
            "Search",
            circlePath(11f, 11f, 8f),
            "M 21 21 L 16.65 16.65",
        )
    }

    val Close: ImageVector by lazy {
        strokeIcon(
            "Close",
            "M 18 6 L 6 18",
            "M 6 6 L 18 18",
        )
    }

    /** Close 的简短别名，对齐 Lucide X 命名。 */
    val X: ImageVector
        get() = Close

    val ArrowUpDown: ImageVector by lazy {
        strokeIcon(
            "ArrowUpDown",
            "M 3 16 L 7 20 L 11 16",
            "M 7 20 V 4",
            "M 21 8 L 17 4 L 13 8",
            "M 17 4 V 20",
        )
    }

    val Gauge: ImageVector by lazy {
        strokeIcon(
            "Gauge",
            "M 12 14 L 16 10",
            "M 3.34 19 A 10 10 0 1 1 20.66 19",
        )
    }

    val Check: ImageVector by lazy {
        strokeIcon(
            "Check",
            "M 20 6 L 9 17 L 4 12",
        )
    }

    val ArrowUp: ImageVector by lazy {
        strokeIcon(
            "ArrowUp",
            "M 5 12 L 12 5 L 19 12",
            "M 12 19 V 5",
        )
    }

    val ArrowDown: ImageVector by lazy {
        strokeIcon(
            "ArrowDown",
            "M 12 5 V 19",
            "M 19 12 L 12 19 L 5 12",
        )
    }

    val Cpu: ImageVector by lazy {
        strokeIcon(
            "Cpu",
            roundedRectPath(4f, 4f, 16f, 16f, 2f),
            roundedRectPath(9f, 9f, 6f, 6f, 1f),
            "M 9 2 V 4",
            "M 15 2 V 4",
            "M 9 20 V 22",
            "M 15 20 V 22",
            "M 2 9 H 4",
            "M 2 15 H 4",
            "M 20 9 H 22",
            "M 20 15 H 22",
        )
    }

    val QrCode: ImageVector by lazy {
        strokeIcon(
            "QrCode",
            roundedRectPath(3f, 3f, 5f, 5f, 1f),
            roundedRectPath(16f, 3f, 5f, 5f, 1f),
            roundedRectPath(3f, 16f, 5f, 5f, 1f),
            "M 21 16 H 18 A 2 2 0 0 0 16 18 V 21",
            "M 21 21 V 21.01",
            "M 12 7 V 10 A 2 2 0 0 1 10 12 H 7",
            "M 3 12 H 3.01",
            "M 12 3 H 12.01",
            "M 12 16 V 16.01",
            "M 16 12 H 17",
            "M 21 12 V 12.01",
            "M 12 21 V 20",
        )
    }

    val Plus: ImageVector by lazy {
        strokeIcon(
            "Plus",
            "M 5 12 H 19",
            "M 12 5 V 19",
        )
    }

    val RefreshCw: ImageVector by lazy {
        strokeIcon(
            "RefreshCw",
            "M 3 12 A 9 9 0 0 1 12 3 A 9.75 9.75 0 0 1 18.74 5.74 L 21 8",
            "M 21 3 V 8 H 16",
            "M 21 12 A 9 9 0 0 1 12 21 A 9.75 9.75 0 0 1 5.26 18.26 L 3 16",
            "M 8 16 H 3 V 21",
        )
    }

    val Trash2: ImageVector by lazy {
        strokeIcon(
            "Trash2",
            "M 3 6 H 21",
            "M 19 6 V 20 C 19 21 18 22 17 22 H 7 C 6 22 5 21 5 20 V 6",
            "M 8 6 V 4 C 8 3 9 2 10 2 H 14 C 15 2 16 3 16 4 V 6",
            "M 10 11 V 17",
            "M 14 11 V 17",
        )
    }

    val Copy: ImageVector by lazy {
        strokeIcon(
            "Copy",
            roundedRectPath(8f, 8f, 14f, 14f, 2f),
            "M 4 16 C 2.9 16 2 15.1 2 14 V 4 C 2 2.9 2.9 2 4 2 H 14 C 15.1 2 16 2.9 16 4",
        )
    }

    val ExternalLink: ImageVector by lazy {
        strokeIcon(
            "ExternalLink",
            "M 15 3 H 21 V 9",
            "M 10 14 L 21 3",
            "M 18 13 V 19 A 2 2 0 0 1 16 21 H 5 A 2 2 0 0 1 3 19 V 8 A 2 2 0 0 1 5 6 H 11",
        )
    }

    val Activity: ImageVector by lazy {
        strokeIcon(
            "Activity",
            "M 22 12 H 18 L 15 21 L 9 3 L 6 12 H 2",
        )
    }

    val Terminal: ImageVector by lazy {
        strokeIcon(
            "Terminal",
            "M 4 17 L 10 11 L 4 5",
            "M 12 19 H 20",
        )
    }

    val Filter: ImageVector by lazy {
        strokeIcon(
            "Filter",
            "M 22 3 H 2 L 10 12.46 V 19 L 14 21 V 12.46 Z",
        )
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon(
            "ChevronRight",
            "M 9 18 L 15 12 L 9 6",
        )
    }

    val ChevronDown: ImageVector by lazy {
        strokeIcon(
            "ChevronDown",
            "M 6 9 L 12 15 L 18 9",
        )
    }

    val ChevronLeft: ImageVector by lazy {
        strokeIcon(
            "ChevronLeft",
            "M 15 18 L 9 12 L 15 6",
        )
    }

    val Lock: ImageVector by lazy {
        strokeIcon(
            "Lock",
            roundedRectPath(3f, 11f, 18f, 11f, 2f),
            "M 7 11 V 7 A 5 5 0 0 1 17 7 V 11",
        )
    }

    val KeyRound: ImageVector by lazy {
        strokeIcon(
            "KeyRound",
            "M 2.586 17.414 A 2 2 0 0 0 2 18.828 V 21 A 1 1 0 0 0 3 22 H 6 A 1 1 0 0 0 7 21 V 20 A 1 1 0 0 1 8 19 H 9 A 1 1 0 0 0 10 18 V 17 A 1 1 0 0 1 11 16 H 11.172 A 2 2 0 0 0 12.586 15.414 L 13.4 14.6 A 6.5 6.5 0 1 0 9.4 10.6 Z",
            "M 16.5 7.5 H 16.51",
        )
    }

    val Network: ImageVector by lazy {
        strokeIcon(
            "Network",
            roundedRectPath(16f, 16f, 6f, 6f, 1f),
            roundedRectPath(2f, 16f, 6f, 6f, 1f),
            roundedRectPath(9f, 2f, 6f, 6f, 1f),
            "M 5 16 V 13 A 1 1 0 0 1 6 12 H 18 A 1 1 0 0 1 19 13 V 16",
            "M 12 12 V 8",
        )
    }

    val Waypoints: ImageVector by lazy {
        strokeIcon(
            "Waypoints",
            circlePath(12f, 4.5f, 2.5f),
            "M 10.23 6.27 L 6.27 10.23",
            circlePath(4.5f, 12f, 2.5f),
            "M 7 12 H 17",
            circlePath(19.5f, 12f, 2.5f),
            "M 13.77 17.73 L 17.73 13.77",
            circlePath(12f, 19.5f, 2.5f),
        )
    }

    val Radar: ImageVector by lazy {
        strokeIcon(
            "Radar",
            "M 19.07 4.93 A 10 10 0 1 1 12 2",
            "M 16.24 7.76 A 6 6 0 1 1 12 6",
            circlePath(12f, 12f, 2f),
            "M 13.41 10.59 L 19.07 4.93",
        )
    }

    val Zap: ImageVector by lazy {
        strokeIcon(
            "Zap",
            "M 4 14 A 1 1 0 0 1 3.22 12.37 L 13.12 2.17 A 0.5 0.5 0 0 1 13.98 2.63 L 12.06 8.65 A 1 1 0 0 0 13 10 H 20 A 1 1 0 0 1 20.78 11.63 L 10.88 21.83 A 0.5 0.5 0 0 1 10.02 21.37 L 11.94 15.35 A 1 1 0 0 0 11 14 Z",
        )
    }

    val Link2: ImageVector by lazy {
        strokeIcon(
            "Link2",
            "M 9 17 H 7 A 5 5 0 0 1 7 7 H 9",
            "M 15 7 H 17 A 5 5 0 0 1 17 17 H 15",
            "M 8 12 H 16",
        )
    }

    val FileUp: ImageVector by lazy {
        strokeIcon(
            "FileUp",
            "M 15 2 H 6 A 2 2 0 0 0 4 4 V 20 A 2 2 0 0 0 6 22 H 18 A 2 2 0 0 0 20 20 V 7 Z",
            "M 14 2 V 6 A 2 2 0 0 0 16 8 H 20",
            "M 12 12 V 18",
            "M 15 15 L 12 12 L 9 15",
        )
    }

    val ClipboardPaste: ImageVector by lazy {
        strokeIcon(
            "ClipboardPaste",
            roundedRectPath(8f, 2f, 8f, 4f, 1f),
            "M 16 4 H 18 A 2 2 0 0 1 20 6 V 8",
            "M 8 4 H 6 A 2 2 0 0 0 4 6 V 20 A 2 2 0 0 0 6 22 H 14",
            "M 11 14 H 21",
            "M 17 10 L 21 14 L 17 18",
        )
    }

    val Smartphone: ImageVector by lazy {
        strokeIcon(
            "Smartphone",
            roundedRectPath(5f, 2f, 14f, 20f, 2f),
            "M 12 18 H 12.01",
        )
    }

    val Wifi: ImageVector by lazy {
        strokeIcon(
            "Wifi",
            "M 2 8.82 A 15 15 0 0 1 22 8.82",
            "M 5 12.859 A 10 10 0 0 1 19 12.859",
            "M 8.5 16.429 A 5 5 0 0 1 15.5 16.429",
            "M 12 20 H 12.01",
        )
    }

    val Pause: ImageVector by lazy {
        strokeIcon(
            "Pause",
            roundedRectPath(14f, 4f, 4f, 16f, 1f),
            roundedRectPath(6f, 4f, 4f, 16f, 1f),
        )
    }

    val Play: ImageVector by lazy {
        strokeIcon(
            "Play",
            "M 6 4 L 20 12 L 6 20 Z",
        )
    }

    val RotateCcw: ImageVector by lazy {
        strokeIcon(
            "RotateCcw",
            "M 3 12 A 9 9 0 1 0 12 3 A 9.75 9.75 0 0 0 5.26 5.74 L 3 8",
            "M 3 3 V 8 H 8",
        )
    }

    val Eye: ImageVector by lazy {
        strokeIcon(
            "Eye",
            "M 2 12 C 3.5 7.5 7.4 4.5 12 4.5 C 16.6 4.5 20.5 7.5 22 12 C 20.5 16.5 16.6 19.5 12 19.5 C 7.4 19.5 3.5 16.5 2 12 Z",
            circlePath(12f, 12f, 3f),
        )
    }

    val EyeOff: ImageVector by lazy {
        strokeIcon(
            "EyeOff",
            "M 10.58 5.18 C 11.05 5.06 11.52 5 12 5 C 16.6 5 20.5 7.9 22 12 C 21.4 13.6 20.5 15 19.3 16.1",
            "M 16.6 18.0 C 15.2 18.7 13.6 19 12 19 C 7.4 19 3.5 16.1 2 12 C 2.9 9.6 4.6 7.6 6.7 6.4",
            "M 9.88 9.88 A 3 3 0 1 0 14.12 14.12",
            "M 2 2 L 22 22",
        )
    }

    val Info: ImageVector by lazy {
        strokeIcon(
            "Info",
            circlePath(12f, 12f, 10f),
            "M 12 16 V 12",
            "M 12 8 H 12.01",
        )
    }

    val AlertCircle: ImageVector by lazy {
        strokeIcon(
            "AlertCircle",
            circlePath(12f, 12f, 10f),
            "M 12 8 V 12",
            "M 12 16 H 12.01",
        )
    }

    val Flashlight: ImageVector by lazy {
        strokeIcon(
            "Flashlight",
            "M 18 6 C 18 8 16 8 16 10 V 20 A 2 2 0 0 1 14 22 H 10 A 2 2 0 0 1 8 20 V 10 C 8 8 6 8 6 6 V 2 H 18 Z",
            "M 6 6 H 18",
            "M 12 12 H 12.01",
        )
    }

    val Image: ImageVector by lazy {
        strokeIcon(
            "Image",
            roundedRectPath(3f, 3f, 18f, 18f, 2f),
            circlePath(9f, 9f, 2f),
            "M 21 15 L 17.914 11.914 A 2 2 0 0 0 15.086 11.914 L 6 21",
        )
    }

    val Route: ImageVector by lazy {
        strokeIcon(
            "Route",
            circlePath(6f, 19f, 3f),
            "M 9 19 H 17.5 A 3.5 3.5 0 0 0 17.5 12 H 6.5 A 3.5 3.5 0 0 1 6.5 5 H 15",
            circlePath(18f, 5f, 3f),
        )
    }

    val SlidersHorizontal: ImageVector by lazy {
        strokeIcon(
            "SlidersHorizontal",
            "M 21 4 H 14",
            "M 10 4 H 3",
            "M 21 12 H 12",
            "M 8 12 H 3",
            "M 21 20 H 16",
            "M 12 20 H 3",
            "M 14 2 V 6",
            "M 8 10 V 14",
            "M 16 18 V 22",
        )
    }

    val Palette: ImageVector by lazy {
        strokeIcon(
            "Palette",
            "M 12 2 A 10 10 0 0 0 2 12 A 10 10 0 0 0 12 22 C 13.7 22 14.5 21.1 14.5 20 C 14.5 19.5 14.3 19.1 14 18.7 C 13.7 18.3 13.5 17.9 13.5 17.5 C 13.5 16.7 14.2 16 15 16 H 17 C 19.8 16 22 13.8 22 11 C 22 6 17.5 2 12 2 Z",
            circlePath(6.5f, 12.5f, 0.9f),
            circlePath(8.5f, 7.5f, 0.9f),
            circlePath(13.5f, 6.5f, 0.9f),
            circlePath(17.5f, 10.5f, 0.9f),
        )
    }

    val Sparkles: ImageVector by lazy {
        strokeIcon(
            "Sparkles",
            "M 9.937 15.5 A 2 2 0 0 0 8.5 14.063 L 2.356 12.463 A 0.5 0.5 0 0 1 2.356 11.537 L 8.5 9.937 A 2 2 0 0 0 9.937 8.5 L 11.537 2.356 A 0.5 0.5 0 0 1 12.463 2.356 L 14.063 8.5 A 2 2 0 0 0 15.5 9.937 L 21.644 11.537 A 0.5 0.5 0 0 1 21.644 12.463 L 15.5 14.063 A 2 2 0 0 0 14.063 15.5 L 12.463 21.644 A 0.5 0.5 0 0 1 11.537 21.644 Z",
            "M 20 3 V 7",
            "M 18 5 H 22",
            "M 4 17 V 20",
            "M 2.5 18.5 H 5.5",
        )
    }

    val ShieldCheck: ImageVector by lazy {
        strokeIcon(
            "ShieldCheck",
            "M 20 13 C 20 18 16.5 20.5 12.34 21.95 A 1 1 0 0 1 11.67 21.94 C 7.5 20.5 4 18 4 13 V 6 A 1 1 0 0 1 5 5 C 7 5 9.5 3.8 11.24 2.28 A 1.17 1.17 0 0 1 12.76 2.28 C 14.51 3.81 17 5 19 5 A 1 1 0 0 1 20 6 Z",
            "M 9 12 L 11 14 L 15 10",
        )
    }

    val ShieldAlert: ImageVector by lazy {
        strokeIcon(
            "ShieldAlert",
            "M 20 13 C 20 18 16.5 20.5 12.34 21.95 A 1 1 0 0 1 11.67 21.94 C 7.5 20.5 4 18 4 13 V 6 A 1 1 0 0 1 5 5 C 7 5 9.5 3.8 11.24 2.28 A 1.17 1.17 0 0 1 12.76 2.28 C 14.51 3.81 17 5 19 5 A 1 1 0 0 1 20 6 Z",
            "M 12 8 V 12",
            "M 12 16 H 12.01",
        )
    }

    val Tv: ImageVector by lazy {
        strokeIcon(
            "Tv",
            roundedRectPath(2f, 7f, 20f, 15f, 2f),
            "M 17 2 L 12 7 L 7 2",
        )
    }

    val Download: ImageVector by lazy {
        strokeIcon(
            "Download",
            "M 21 15 V 19 A 2 2 0 0 1 19 21 H 5 A 2 2 0 0 1 3 19 V 15",
            "M 7 10 L 12 15 L 17 10",
            "M 12 15 V 3",
        )
    }

    val Server: ImageVector by lazy {
        strokeIcon(
            "Server",
            roundedRectPath(2f, 2f, 20f, 8f, 2f),
            roundedRectPath(2f, 14f, 20f, 8f, 2f),
            "M 6 6 H 6.01",
            "M 6 18 H 6.01",
        )
    }
}
