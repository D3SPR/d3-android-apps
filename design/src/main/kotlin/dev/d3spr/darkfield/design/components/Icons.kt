package dev.d3spr.darkfield.design.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The suite's line icons: thin, round-capped, on a 24 grid. Shapes are from
 * Lucide (ISC licence, lucide.dev), drawn here as vectors so there's no icon
 * font or extended-icons dependency. Tint them with the colour they sit in.
 */
object DarkfieldIcons {
    /** Size inside tags and keys: a hair taller than the label's caps. */
    val Size = 14.dp

    val Back by lazy { icon("back", "M15 18l-6-6 6-6") }
    val Close by lazy { icon("close", "M18 6L6 18", "M6 6l12 12") }
    val Check by lazy { icon("check", "M20 6L9 17l-5-5") }
    val Plus by lazy { icon("plus", "M5 12h14", "M12 5v14") }

    val Share by lazy {
        icon("share", circle(18f, 5f, 3f), circle(6f, 12f, 3f), circle(18f, 19f, 3f), "M8.59 13.51l6.83 3.98", "M15.41 6.51l-6.82 3.98")
    }
    val Heart by lazy { icon("heart", HEART) }
    val HeartFilled by lazy { icon("heart-filled", HEART, filled = true) }
    val Edit by lazy {
        icon("edit", "M21 4h-7", "M10 4H3", "M21 12h-9", "M8 12H3", "M21 20h-5", "M12 20H3", "M14 2v4", "M8 10v4", "M16 18v4")
    }
    val Trash by lazy {
        icon("trash", "M3 6h18", "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6", "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2", "M10 11v6", "M14 11v6")
    }
    /** Back out of the trash. */
    val Restore by lazy { icon("restore", "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5") }
    /** Back to how it was: original photo, default crop. */
    val History by lazy { icon("history", "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5", "M12 7v5l4 2") }
    val Refresh by lazy {
        icon(
            "refresh",
            "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8", "M21 3v5h-5",
            "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16", "M8 16H3v5",
        )
    }
    val Undo by lazy { icon("undo", "M9 14L4 9l5-5", "M4 9h10.5a5.5 5.5 0 0 1 0 11H11") }
    val Redo by lazy { icon("redo", "M15 14l5-5-5-5", "M20 9H9.5a5.5 5.5 0 0 0 0 11H13") }

    val Play by lazy { icon("play", "M6 3l14 9-14 9V3z", filled = true) }
    val Pause by lazy { icon("pause", "M6 4h4v16H6z", "M14 4h4v16h-4z", filled = true) }

    val Photos by lazy { icon("photos", SQUARE, circle(9f, 9f, 2f), "M21 15l-3.09-3.09a2 2 0 0 0-2.82 0L6 21") }
    val Albums by lazy {
        icon("albums", "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2z")
    }
    val Grid by lazy { icon("grid", SQUARE, "M3 9h18", "M3 15h18", "M9 3v18", "M15 3v18") }
    val Square by lazy { icon("square", SQUARE, filled = true) }
    val Phone by lazy { icon("phone", "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 18h.01") }
    val Video by lazy {
        icon(
            "video",
            "M16 13l5.22 3.48a.5.5 0 0 0 .78-.42V7.87a.5.5 0 0 0-.75-.43L16 10.5",
            "M4 6h10a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z",
        )
    }

    // Editor tabs and tools.
    val Adjust by lazy {
        icon(
            "adjust", circle(12f, 12f, 4f), "M12 2v2", "M12 20v2", "M4.93 4.93l1.41 1.41", "M17.66 17.66l1.41 1.41",
            "M2 12h2", "M20 12h2", "M6.34 17.66l-1.41 1.41", "M19.07 4.93l-1.41 1.41",
        )
    }
    val Crop by lazy { icon("crop", "M6 2v14a2 2 0 0 0 2 2h14", "M18 22V8a2 2 0 0 0-2-2H2") }
    val Filters by lazy { icon("filters", circle(9f, 9f, 7f), circle(15f, 15f, 7f)) }
    val Markup by lazy { icon("markup", PENCIL, "M15 5l4 4") }
    val Rotate by lazy { icon("rotate", "M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8", "M21 3v5h-5") }
    val Flip by lazy { icon("flip", "M3 7l5 5-5 5V7", "M21 7l-5 5 5 5V7", "M12 20v2", "M12 14v2", "M12 8v2", "M12 2v2") }
    val Pen by lazy { icon("pen", "M12 20h9", PENCIL) }
    val Highlighter by lazy { icon("highlighter", "M9 11l-6 6v3h9l3-3", "M22 12l-4.6 4.6a2 2 0 0 1-2.8 0l-5.2-5.2a2 2 0 0 1 0-2.8L14 4") }
    val Shape by lazy { icon("shape", "M12 3L7.5 10h9z", "M3 14h7v7H3z", circle(17.5f, 17.5f, 3.5f)) }
    val Text by lazy { icon("text", "M4 7V4h16v3", "M9 20h6", "M12 4v16") }
    val Signature by lazy {
        icon(
            "signature",
            "M21 17l-2.16-1.87A.5.5 0 0 0 18 15.5v.5a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1c0-2.55-3.99-3.97-8.5-4a1 1 0 0 0 0 5c4.15 0 4.75-11.3 5.71-13.5a2.5 2.5 0 1 1 3.31 3.28",
            "M3 21h18",
        )
    }
    val Loupe by lazy { icon("loupe", circle(11f, 11f, 8f), "M21 21l-4.3-4.3", "M11 8v6", "M8 11h6") }
    val Redact by lazy {
        icon(
            "redact",
            "M10.73 5.08a10.74 10.74 0 0 1 11.21 6.57 1 1 0 0 1 0 .7 10.75 10.75 0 0 1-1.45 2.49",
            "M14.08 14.16a3 3 0 0 1-4.24-4.24",
            "M17.48 17.5a10.75 10.75 0 0 1-15.42-5.15 1 1 0 0 1 0-.7 10.75 10.75 0 0 1 4.45-5.14",
            "M2 2l20 20",
        )
    }
    val Eraser by lazy { icon("eraser", "M7 21l-4.3-4.3c-1-1-1-2.5 0-3.4l9.6-9.6c1-1 2.5-1 3.4 0l5.6 5.6c1 1 1 2.5 0 3.4L13 21", "M22 21H7", "M5 11l9 9") }

    private const val HEART =
        "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7z"
    private const val SQUARE = "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z"
    private const val PENCIL = "M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5z"

    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    private fun icon(name: String, vararg paths: String, filled: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (p in paths) addPath(
                addPathNodes(p),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
}
