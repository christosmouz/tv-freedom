package org.tvfreedom.core.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Signs drawn as a line, for the pages that explain something. The phone remote uses the same ones. */
object Lines {
    val Remote by line("M11 2h2a4 4 0 0 1 4 4v12a4 4 0 0 1-4 4h-2a4 4 0 0 1-4-4V6a4 4 0 0 1 4-4zM10 8a2 2 0 1 0 4 0a2 2 0 1 0-4 0M12 14v.01M12 18v.01")
    val Loud by line("M3 10v4h4l8 5V5L7 10H3zM19 9a4 4 0 0 1 0 6")
    val Check by line("M5 13l4.5 4.5L19 7")
    val Bars by line("M4 20V10M10 20V4M16 20v-7M22 20H2")
    val Eye by line("M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12zM9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0")
    val Mic by line("M12 2a3 3 0 0 1 3 3v6a3 3 0 0 1-6 0V5a3 3 0 0 1 3-3zM5 11a7 7 0 0 0 14 0M12 18v4")
    val Usb by line("M9 9h6a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3H9a3 3 0 0 1-3-3v-7a3 3 0 0 1 3-3zM8 9V3h8v6M11 6v.01M13 6v.01")
    val Phone by line("M9 2h6a3 3 0 0 1 3 3v14a3 3 0 0 1-3 3H9a3 3 0 0 1-3-3V5a3 3 0 0 1 3-3zM11 18h2")
    val Tv by line("M5 4h14a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3H5a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3zM9 22h6")
    val Plug by line("M9 2v5M15 2v5M6 7h12v5a6 6 0 0 1-12 0zM12 18v4")
    val Play by line("M7 4l13 8-13 8z")
    val Back by line("M4 9h11a5 5 0 0 1 0 10H8M8 5L4 9l4 4")
    val Shop by line("M4 10v10h16V10M2 10l3-6h14l3 6a3 3 0 0 1-6.6 0 3.4 3.4 0 0 1-6.8 0A3 3 0 0 1 2 10zM10 20v-5h4v5")
    val Cast by line("M3 8V6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-5M3 12a8 8 0 0 1 8 8M3 16a4 4 0 0 1 4 4M3 20v.01")
    val Moon by line("M20 14A8.5 8.5 0 0 1 10 4a8.5 8.5 0 1 0 10 10z")
    val NoWifi by line("M2 9a15 15 0 0 1 20 0M9 16.5a5 5 0 0 1 6 0M12 20v.01M4 3l16 18")
    val Wifi by line("M2 9a15 15 0 0 1 20 0M5.5 13a10 10 0 0 1 13 0M9 16.5a5 5 0 0 1 6 0M12 20v.01")
    val Link by line("M10 14a4 4 0 0 0 6 .5l3-3a4 4 0 0 0-6-6l-1 1M14 10a4 4 0 0 0-6-.5l-3 3a4 4 0 0 0 6 6l1-1")
    val Question by line("M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M9.5 9.5a2.5 2.5 0 1 1 3.6 2.3c-.8.4-1.1.9-1.1 1.7M12 16.8v.01")
    val House by line("M3 11l9-8 9 8M5 9.5V20h14V9.5M10 20v-6h4v6")

    private fun line(path: String) = lazy {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            .build()
    }
}
