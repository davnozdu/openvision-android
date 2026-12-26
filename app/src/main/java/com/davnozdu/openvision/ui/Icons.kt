package com.davnozdu.openvision.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** One family of thin line icons, 24×24. */
object Icons {
    val Voice = icon("M4,10 V14 M8,7 V17 M12,4 V20 M16,7 V17 M20,10 V14")
    val History = icon("M12,3.5 A8.5,8.5 0 1 1 4.6,7.8 M4,3.8 V8 H8.2 M12,7.5 V12 L15,14")
    val Settings = icon("M4,7 H13 M18,7 H20 M4,17 H6 M11,17 H20 M13,7 A2.5,2.5 0 1 0 18,7 A2.5,2.5 0 1 0 13,7 M6,17 A2.5,2.5 0 1 0 11,17 A2.5,2.5 0 1 0 6,17")
    val Glasses = icon("M2.5,8 H9 Q10.3,8 10.2,9.5 L10,12 Q9.6,16 6.4,16 Q3.4,16 3,12 Z M21.5,8 H15 Q13.7,8 13.8,9.5 L14,12 Q14.4,16 17.6,16 Q20.6,16 21,12 Z M10.2,9.8 Q12,8.6 13.8,9.8")
    val Home = icon("M4,11 L12,4.5 L20,11 M6,9.5 V19.5 H18 V9.5 M10,19.5 V14 H14 V19.5")
    val Mic = icon("M12,3.5 A3,3 0 0 1 15,6.5 V11 A3,3 0 0 1 9,11 V6.5 A3,3 0 0 1 12,3.5 Z M5.5,11 A6.5,6.5 0 0 0 18.5,11 M12,17.5 V20.5")
    val Chip = icon("M7,7 H17 V17 H7 Z M10,10 H14 V14 H10 Z M9.5,7 V4 M14.5,7 V4 M9.5,20 V17 M14.5,20 V17 M7,9.5 H4 M7,14.5 H4 M20,9.5 H17 M20,14.5 H17")
    val Speaker = icon("M4,9.5 H7.5 L12,5.5 V18.5 L7.5,14.5 H4 Z M15.5,9 A4.5,4.5 0 0 1 15.5,15 M18,6.5 A8,8 0 0 1 18,17.5")
    val Person = icon("M8,8 A4,4 0 1 0 16,8 A4,4 0 1 0 8,8 M4.5,20 A7.5,6.5 0 0 1 19.5,20")
    val Camera = icon("M4,8 H7.5 L9,5.5 H15 L16.5,8 H20 V18.5 H4 Z M8.8,13 A3.2,3.2 0 1 0 15.2,13 A3.2,3.2 0 1 0 8.8,13")
    val Video = icon("M3.5,7 H15 V17 H3.5 Z M15,11 L20.5,7.5 V16.5 L15,13")
    val OnAir = icon("M12,10.5 A1.5,1.5 0 1 0 12,13.5 A1.5,1.5 0 1 0 12,10.5 M8.5,8 A5.5,5.5 0 0 0 8.5,16 M15.5,8 A5.5,5.5 0 0 1 15.5,16 M5.5,5 A9.8,9.8 0 0 0 5.5,19 M18.5,5 A9.8,9.8 0 0 1 18.5,19")
    val Translate = icon("M3.5,6 H12.5 M8,4 V6 M10.8,6 Q9.5,11 4,13.5 M5.5,8.5 Q7.5,12 11.5,13.5 M11.5,20 L16,9.5 L20.5,20 M13,16.8 H19")
    val Picture = icon("M4,5 H20 V19 H4 Z M4,16 L9,11 L13,15 L15.5,12.5 L20,17 M14.5,9 A1,1 0 1 0 16.5,9 A1,1 0 1 0 14.5,9")
    val Viewfinder = icon("M4,8.5 V4 H8.5 M15.5,4 H20 V8.5 M20,15.5 V20 H15.5 M8.5,20 H4 V15.5 M9.5,12 A2.5,2.5 0 1 0 14.5,12 A2.5,2.5 0 1 0 9.5,12")
    val Power = icon("M12,3.5 V11.5 M7.5,6 A8,8 0 1 0 16.5,6")
    val Back = icon("M14.5,5 L7.5,12 L14.5,19")
    val Next = icon("M9.5,6 L15.5,12 L9.5,18")
    val Check = icon("M5,12.5 L10,17.5 L19,7")
    val Delete = icon("M5,7 H19 M9.5,7 V4.5 H14.5 V7 M7,7 L8,19.5 H16 L17,7")
    val Note = icon("M6,3.5 H15 L19,7.5 V20.5 H6 Z M9,11 H16 M9,14.5 H16 M9,7.5 H12")
    val Memory = icon("M7,4 H17 V20 L12,16 L7,20 Z")
    val Search = icon("M4.5,10.5 A6,6 0 1 0 16.5,10.5 A6,6 0 1 0 4.5,10.5 M15,15 L20,20")
    val Share = icon("M12,14.5 V4 M8,7.5 L12,3.5 L16,7.5 M6.5,11 H5 V20 H19 V11 H17.5")
    val Heart = icon("M12,19.5 L4.8,12.3 A4.4,4.4 0 0 1 11,6 L12,7 L13,6 A4.4,4.4 0 0 1 19.2,12.3 Z")
    val Info = icon("M3.5,12 A8.5,8.5 0 1 0 20.5,12 A8.5,8.5 0 1 0 3.5,12 M12,11 V16 M12,7.8 V8")

    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.White), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
}
