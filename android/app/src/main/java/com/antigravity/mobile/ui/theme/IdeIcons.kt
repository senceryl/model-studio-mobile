package com.antigravity.mobile.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight Material 3 24dp vector icons used by Antigravity IDE Mobile.
 * Replaces the 35MB `material-icons-extended` dependency so APK size stays lean and builds stay fast.
 */
object IdeIcons {
    private fun vec(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Butt,
                strokeLineJoin = StrokeJoin.Bevel,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
                pathBuilder = block,
            )
        }.build()

    val AutoAwesome: ImageVector by lazy {
        vec("AutoAwesome") {
            moveTo(19f, 9f); lineTo(20.25f, 6.25f); lineTo(23f, 5f); lineTo(20.25f, 3.75f); lineTo(19f, 1f)
            lineTo(17.75f, 3.75f); lineTo(15f, 5f); lineTo(17.75f, 6.25f); close()
            moveTo(11.5f, 9.5f); lineTo(9f, 4f); lineTo(6.5f, 9.5f); lineTo(1f, 12f); lineTo(6.5f, 14.5f)
            lineTo(9f, 20f); lineTo(11.5f, 14.5f); lineTo(17f, 12f); close()
            moveTo(19f, 15f); lineTo(17.75f, 17.75f); lineTo(15f, 19f); lineTo(17.75f, 20.25f); lineTo(19f, 23f)
            lineTo(20.25f, 20.25f); lineTo(23f, 19f); lineTo(20.25f, 17.75f); close()
        }
    }

    val Chat: ImageVector by lazy {
        vec("Chat") {
            moveTo(20f, 2f); lineTo(4f, 2f); curveTo(2.9f, 2f, 2f, 2.9f, 2f, 4f); lineTo(2f, 22f)
            lineTo(6f, 18f); lineTo(20f, 18f); curveTo(21.1f, 18f, 22f, 17.1f, 22f, 16f); lineTo(22f, 4f)
            curveTo(22f, 2.9f, 21.1f, 2f, 20f, 2f); close()
            moveTo(6f, 9f); lineTo(18f, 9f); lineTo(18f, 11f); lineTo(6f, 11f); close()
            moveTo(14f, 14f); lineTo(6f, 14f); lineTo(6f, 12f); lineTo(14f, 12f); close()
            moveTo(18f, 8f); lineTo(6f, 8f); lineTo(6f, 6f); lineTo(18f, 6f); close()
        }
    }

    val Code: ImageVector by lazy {
        vec("Code") {
            moveTo(9.4f, 16.6f); lineTo(4.8f, 12f); lineTo(9.4f, 7.4f); lineTo(8f, 6f); lineTo(2f, 12f)
            lineTo(8f, 18f); close()
            moveTo(14.6f, 16.6f); lineTo(19.2f, 12f); lineTo(14.6f, 7.4f); lineTo(16f, 6f); lineTo(22f, 12f)
            lineTo(16f, 18f); close()
        }
    }

    val DataUsage: ImageVector by lazy {
        vec("DataUsage") {
            moveTo(13f, 2.05f); lineTo(13f, 5.08f); curveTo(16.39f, 5.57f, 19f, 8.47f, 19f, 12f)
            curveTo(19f, 12.9f, 18.82f, 13.75f, 18.5f, 14.54f); lineTo(21.12f, 16.07f)
            curveTo(21.68f, 14.83f, 22f, 13.45f, 22f, 12f); curveTo(22f, 6.82f, 18.05f, 2.55f, 13f, 2.05f); close()
            moveTo(12f, 19f); curveTo(8.13f, 19f, 5f, 15.87f, 5f, 12f); curveTo(5f, 8.47f, 7.61f, 5.57f, 11f, 5.08f)
            lineTo(11f, 2.05f); curveTo(5.94f, 2.55f, 2f, 6.81f, 2f, 12f); curveTo(2f, 17.52f, 6.47f, 22f, 12f, 22f)
            curveTo(15.3f, 22f, 18.23f, 20.39f, 20.05f, 17.91f); lineTo(17.45f, 16.38f)
            curveTo(16.17f, 17.97f, 14.21f, 19f, 12f, 19f); close()
        }
    }

    val Tune: ImageVector by lazy {
        vec("Tune") {
            moveTo(3f, 17f); lineTo(3f, 19f); lineTo(9f, 19f); lineTo(9f, 17f); close()
            moveTo(3f, 5f); lineTo(3f, 7f); lineTo(13f, 7f); lineTo(13f, 5f); close()
            moveTo(13f, 21f); lineTo(13f, 19f); lineTo(21f, 19f); lineTo(21f, 17f); lineTo(13f, 17f)
            lineTo(13f, 15f); lineTo(11f, 15f); lineTo(11f, 21f); close()
            moveTo(7f, 9f); lineTo(7f, 11f); lineTo(3f, 11f); lineTo(3f, 13f); lineTo(7f, 13f)
            lineTo(7f, 15f); lineTo(9f, 15f); lineTo(9f, 9f); close()
            moveTo(21f, 13f); lineTo(21f, 11f); lineTo(11f, 11f); lineTo(11f, 13f); close()
            moveTo(15f, 9f); lineTo(17f, 9f); lineTo(17f, 7f); lineTo(21f, 7f); lineTo(21f, 5f)
            lineTo(17f, 5f); lineTo(17f, 3f); lineTo(15f, 3f); close()
        }
    }

    val Folder: ImageVector by lazy {
        vec("Folder") {
            moveTo(10f, 4f); lineTo(4f, 4f); curveTo(2.9f, 4f, 2.01f, 4.9f, 2.01f, 6f)
            lineTo(2f, 18f); curveTo(2f, 19.1f, 2.9f, 20f, 4f, 20f); lineTo(20f, 20f)
            curveTo(21.1f, 20f, 22f, 19.1f, 22f, 18f); lineTo(22f, 8f); curveTo(22f, 6.9f, 21.1f, 6f, 20f, 6f)
            lineTo(12f, 6f); close()
        }
    }

    val FolderOpen: ImageVector by lazy {
        vec("FolderOpen") {
            moveTo(20f, 6f); lineTo(12f, 6f); lineTo(10f, 4f); lineTo(4f, 4f)
            curveTo(2.9f, 4f, 2.01f, 4.9f, 2.01f, 6f); lineTo(2f, 18f); curveTo(2f, 19.1f, 2.9f, 20f, 4f, 20f)
            lineTo(20f, 20f); curveTo(21.1f, 20f, 22f, 19.1f, 22f, 18f); lineTo(22f, 8f)
            curveTo(22f, 6.9f, 21.1f, 6f, 20f, 6f); close()
            moveTo(20f, 18f); lineTo(4f, 18f); lineTo(4f, 8f); lineTo(20f, 8f); close()
        }
    }

    val CreateNewFolder: ImageVector by lazy {
        vec("CreateNewFolder") {
            moveTo(20f, 6f); lineTo(12f, 6f); lineTo(10f, 4f); lineTo(4f, 4f)
            curveTo(2.89f, 4f, 2.01f, 4.89f, 2.01f, 6f); lineTo(2f, 18f); curveTo(2f, 19.11f, 2.89f, 20f, 4f, 20f)
            lineTo(20f, 20f); curveTo(21.11f, 20f, 22f, 19.11f, 22f, 18f); lineTo(22f, 8f)
            curveTo(22f, 6.89f, 21.11f, 6f, 20f, 6f); close()
            moveTo(19f, 14f); lineTo(16f, 14f); lineTo(16f, 17f); lineTo(14f, 17f); lineTo(14f, 14f)
            lineTo(11f, 14f); lineTo(11f, 12f); lineTo(14f, 12f); lineTo(14f, 9f); lineTo(16f, 9f)
            lineTo(16f, 12f); lineTo(19f, 12f); close()
        }
    }

    val Description: ImageVector by lazy {
        vec("Description") {
            moveTo(14f, 2f); lineTo(6f, 2f); curveTo(4.9f, 2f, 4.01f, 2.9f, 4.01f, 4f)
            lineTo(4f, 20f); curveTo(4f, 21.1f, 4.89f, 22f, 5.99f, 22f); lineTo(18f, 22f)
            curveTo(19.1f, 22f, 20f, 21.1f, 20f, 20f); lineTo(20f, 8f); close()
            moveTo(16f, 18f); lineTo(8f, 18f); lineTo(8f, 16f); lineTo(16f, 16f); close()
            moveTo(16f, 14f); lineTo(8f, 14f); lineTo(8f, 12f); lineTo(16f, 12f); close()
            moveTo(13f, 9f); lineTo(13f, 3.5f); lineTo(18.5f, 9f); close()
        }
    }

    val ContentCopy: ImageVector by lazy {
        vec("ContentCopy") {
            moveTo(16f, 1f); lineTo(4f, 1f); curveTo(2.9f, 1f, 2f, 1.9f, 2f, 3f); lineTo(2f, 17f)
            lineTo(4f, 17f); lineTo(4f, 3f); lineTo(16f, 3f); close()
            moveTo(19f, 5f); lineTo(8f, 5f); curveTo(6.9f, 5f, 6f, 5.9f, 6f, 7f); lineTo(6f, 21f)
            curveTo(6f, 22.1f, 6.9f, 23f, 8f, 23f); lineTo(19f, 23f); curveTo(20.1f, 23f, 21f, 22.1f, 21f, 21f)
            lineTo(21f, 7f); curveTo(21f, 5.9f, 20.1f, 5f, 19f, 5f); close()
            moveTo(19f, 21f); lineTo(8f, 21f); lineTo(8f, 7f); lineTo(19f, 7f); close()
        }
    }

    val Stop: ImageVector by lazy {
        vec("Stop") {
            moveTo(6f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(6f, 18f); close()
        }
    }

    val ArrowUpward: ImageVector by lazy {
        vec("ArrowUpward") {
            moveTo(4f, 12f); lineTo(5.41f, 13.41f); lineTo(11f, 7.83f); lineTo(11f, 20f)
            lineTo(13f, 20f); lineTo(13f, 7.83f); lineTo(18.58f, 13.42f); lineTo(20f, 12f)
            lineTo(12f, 4f); close()
        }
    }

    val Image: ImageVector by lazy {
        vec("Image") {
            moveTo(21f, 19f); lineTo(21f, 5f); curveTo(21f, 3.9f, 20.1f, 3f, 19f, 3f); lineTo(5f, 3f)
            curveTo(3.9f, 3f, 3f, 3.9f, 3f, 5f); lineTo(3f, 19f); curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f)
            lineTo(19f, 21f); curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f); close()
            moveTo(8.5f, 13.5f); lineTo(11f, 16.51f); lineTo(14.5f, 12f); lineTo(19f, 18f); lineTo(5f, 18f); close()
        }
    }

    val AddPhotoAlternate: ImageVector by lazy {
        vec("AddPhotoAlternate") {
            moveTo(19f, 7f); lineTo(19f, 9.99f); lineTo(17f, 9.99f); lineTo(17f, 7f); lineTo(14f, 7f)
            lineTo(14f, 5f); lineTo(17f, 5f); lineTo(17f, 2f); lineTo(19f, 2f); lineTo(19f, 5f)
            lineTo(22f, 5f); lineTo(22f, 7f); close()
            moveTo(16f, 11f); lineTo(16f, 8f); lineTo(13f, 8f); lineTo(13f, 5f); lineTo(5f, 5f)
            curveTo(3.9f, 5f, 3f, 5.9f, 3f, 7f); lineTo(3f, 19f); curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f)
            lineTo(17f, 21f); curveTo(18.1f, 21f, 19f, 20.1f, 19f, 19f); lineTo(19f, 11f); close()
            moveTo(5f, 19f); lineTo(8f, 15f); lineTo(10f, 17.5f); lineTo(13f, 13.5f); lineTo(17f, 19f); close()
        }
    }

    val Terminal: ImageVector by lazy {
        vec("Terminal") {
            moveTo(20f, 4f); lineTo(4f, 4f); curveTo(2.89f, 4f, 2f, 4.9f, 2f, 6f); lineTo(2f, 18f)
            curveTo(2f, 19.1f, 2.89f, 20f, 4f, 20f); lineTo(20f, 20f); curveTo(21.1f, 20f, 22f, 19.1f, 22f, 18f)
            lineTo(22f, 6f); curveTo(22f, 4.9f, 21.1f, 4f, 20f, 4f); close()
            moveTo(20f, 18f); lineTo(4f, 18f); lineTo(4f, 8f); lineTo(20f, 8f); close()
            moveTo(18f, 17f); lineTo(12f, 17f); lineTo(12f, 15f); lineTo(18f, 15f); close()
            moveTo(7.5f, 17f); lineTo(6.09f, 15.59f); lineTo(8.67f, 13f); lineTo(6.09f, 10.41f)
            lineTo(7.5f, 9f); lineTo(11.5f, 13f); close()
        }
    }

    val Schedule: ImageVector by lazy {
        vec("Schedule") {
            moveTo(11.99f, 2f); curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f); curveTo(2f, 17.52f, 6.47f, 22f, 11.99f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f); curveTo(22f, 6.48f, 17.52f, 2f, 11.99f, 2f); close()
            moveTo(12f, 20f); curveTo(7.58f, 20f, 4f, 16.42f, 4f, 12f); curveTo(4f, 7.58f, 7.58f, 4f, 12f, 4f)
            curveTo(16.42f, 4f, 20f, 7.58f, 20f, 12f); curveTo(20f, 16.42f, 16.42f, 20f, 12f, 20f); close()
            moveTo(12.5f, 7f); lineTo(11f, 7f); lineTo(11f, 13f); lineTo(16.25f, 16.15f); lineTo(17f, 14.92f)
            lineTo(12.5f, 12.25f); close()
        }
    }

    val Bolt: ImageVector by lazy {
        vec("Bolt") {
            moveTo(11f, 21f); lineTo(10f, 21f); lineTo(11f, 14f); lineTo(7.5f, 14f)
            curveTo(6.92f, 14f, 6.67f, 13.28f, 7.06f, 12.83f); lineTo(13.5f, 3f); lineTo(14.5f, 3f)
            lineTo(13.5f, 10f); lineTo(17f, 10f); curveTo(17.58f, 10f, 17.83f, 10.72f, 17.44f, 11.17f); close()
        }
    }

    val Security: ImageVector by lazy {
        vec("Security") {
            moveTo(12f, 1f); lineTo(3f, 5f); lineTo(3f, 11f)
            curveTo(3f, 16.55f, 6.84f, 21.74f, 12f, 23f); curveTo(17.16f, 21.74f, 21f, 16.55f, 21f, 11f)
            lineTo(21f, 5f); close()
            moveTo(12f, 11.99f); lineTo(19f, 11.99f); curveTo(18.47f, 16.11f, 15.72f, 19.78f, 12f, 20.93f)
            lineTo(12f, 12f); lineTo(5f, 12f); lineTo(5f, 6.3f); lineTo(12f, 3.19f); close()
        }
    }

    val Screenshot: ImageVector by lazy {
        vec("Screenshot") {
            moveTo(17f, 1.01f); lineTo(7f, 1f); curveTo(5.9f, 1f, 5f, 1.9f, 5f, 3f); lineTo(5f, 21f)
            curveTo(5f, 22.1f, 5.9f, 23f, 7f, 23f); lineTo(17f, 23f); curveTo(18.1f, 23f, 19f, 22.1f, 19f, 21f)
            lineTo(19f, 3f); curveTo(19f, 1.9f, 18.1f, 1.01f, 17f, 1.01f); close()
            moveTo(17f, 18f); lineTo(7f, 18f); lineTo(7f, 6f); lineTo(17f, 6f); close()
            moveTo(9.5f, 8.5f); lineTo(12f, 8.5f); lineTo(12f, 7f); lineTo(8f, 7f); lineTo(8f, 11f)
            lineTo(9.5f, 11f); close()
            moveTo(12f, 17f); lineTo(16f, 17f); lineTo(16f, 13f); lineTo(14.5f, 13f); lineTo(14.5f, 15.5f)
            lineTo(12f, 15.5f); close()
        }
    }

    val AccountTree: ImageVector by lazy {
        vec("AccountTree") {
            moveTo(22f, 11f); lineTo(22f, 3f); lineTo(15f, 3f); lineTo(15f, 6f); lineTo(9f, 6f)
            lineTo(9f, 3f); lineTo(2f, 3f); lineTo(2f, 11f); lineTo(9f, 11f); lineTo(9f, 8f)
            lineTo(11f, 8f); lineTo(11f, 18f); lineTo(15f, 18f); lineTo(15f, 21f); lineTo(22f, 21f)
            lineTo(22f, 13f); lineTo(15f, 13f); lineTo(15f, 16f); lineTo(13f, 16f); lineTo(13f, 8f)
            lineTo(15f, 8f); lineTo(15f, 11f); close()
        }
    }

    val BugReport: ImageVector by lazy {
        vec("BugReport") {
            moveTo(20f, 8f); lineTo(17.19f, 8f); curveTo(16.74f, 7.22f, 16.12f, 6.55f, 15.37f, 6.04f)
            lineTo(17f, 4.41f); lineTo(15.59f, 3f); lineTo(13.42f, 5.17f); curveTo(12.96f, 5.06f, 12.49f, 5f, 12f, 5f)
            curveTo(11.51f, 5f, 11.04f, 5.06f, 10.59f, 5.17f); lineTo(8.41f, 3f); lineTo(7f, 4.41f)
            lineTo(8.62f, 6.04f); curveTo(7.88f, 6.55f, 7.26f, 7.22f, 6.81f, 8f); lineTo(4f, 8f); lineTo(4f, 10f)
            lineTo(6.09f, 10f); curveTo(6.04f, 10.33f, 6f, 10.66f, 6f, 11f); lineTo(6f, 12f); lineTo(4f, 12f)
            lineTo(4f, 14f); lineTo(6f, 14f); lineTo(6f, 15f); curveTo(6f, 15.34f, 6.04f, 15.67f, 6.09f, 16f)
            lineTo(4f, 16f); lineTo(4f, 18f); lineTo(6.81f, 18f); curveTo(7.85f, 19.79f, 9.78f, 21f, 12f, 21f)
            curveTo(14.22f, 21f, 16.15f, 19.79f, 17.19f, 18f); lineTo(20f, 18f); lineTo(20f, 16f)
            lineTo(17.91f, 16f); curveTo(17.96f, 15.67f, 18f, 15.34f, 18f, 15f); lineTo(18f, 14f); lineTo(20f, 14f)
            lineTo(20f, 12f); lineTo(18f, 12f); lineTo(18f, 11f); curveTo(18f, 10.66f, 17.96f, 10.33f, 17.91f, 10f)
            lineTo(20f, 10f); close()
            moveTo(14f, 16f); lineTo(10f, 16f); lineTo(10f, 14f); lineTo(14f, 14f); close()
            moveTo(14f, 12f); lineTo(10f, 12f); lineTo(10f, 10f); lineTo(14f, 10f); close()
        }
    }

    val ErrorOutline: ImageVector by lazy {
        vec("ErrorOutline") {
            moveTo(11f, 15f); lineTo(13f, 15f); lineTo(13f, 17f); lineTo(11f, 17f); close()
            moveTo(11f, 7f); lineTo(13f, 7f); lineTo(13f, 13f); lineTo(11f, 13f); close()
            moveTo(11.99f, 2f); curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f); curveTo(2f, 17.52f, 6.47f, 22f, 11.99f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f); curveTo(22f, 6.48f, 17.52f, 2f, 11.99f, 2f); close()
            moveTo(12f, 20f); curveTo(7.58f, 20f, 4f, 16.42f, 4f, 12f); curveTo(4f, 7.58f, 7.58f, 4f, 12f, 4f)
            curveTo(16.42f, 4f, 20f, 7.58f, 20f, 12f); curveTo(20f, 16.42f, 16.42f, 20f, 12f, 20f); close()
        }
    }

    val Hub: ImageVector by lazy {
        vec("Hub") {
            moveTo(17f, 16f); lineTo(13f, 12f); lineTo(13f, 8.82f)
            curveTo(14.16f, 8.4f, 15f, 7.3f, 15f, 6f); curveTo(15f, 4.34f, 13.66f, 3f, 12f, 3f)
            curveTo(10.34f, 3f, 9f, 4.34f, 9f, 6f); curveTo(9f, 7.3f, 9.84f, 8.4f, 11f, 8.82f)
            lineTo(11f, 12f); lineTo(7f, 16f); lineTo(3f, 16f); lineTo(3f, 21f); lineTo(8f, 21f)
            lineTo(8f, 17.95f); lineTo(12f, 13.95f); lineTo(16f, 17.95f); lineTo(16f, 21f); lineTo(21f, 21f)
            lineTo(21f, 16f); close()
        }
    }

    val Language: ImageVector by lazy {
        vec("Language") {
            moveTo(11.99f, 2f); curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f); curveTo(2f, 17.52f, 6.47f, 22f, 11.99f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f); curveTo(22f, 6.48f, 17.52f, 2f, 11.99f, 2f); close()
            moveTo(18.92f, 8f); lineTo(15.97f, 8f); curveTo(15.65f, 6.75f, 15.19f, 5.55f, 14.59f, 4.44f)
            curveTo(16.43f, 5.07f, 17.96f, 6.35f, 18.92f, 8f); close()
            moveTo(12f, 4.04f); curveTo(12.83f, 5.24f, 13.48f, 6.57f, 13.91f, 8f); lineTo(10.09f, 8f)
            curveTo(10.52f, 6.57f, 11.17f, 5.24f, 12f, 4.04f); close()
            moveTo(4.26f, 14f); curveTo(4.1f, 13.36f, 4f, 12.69f, 4f, 12f); curveTo(4f, 11.31f, 4.1f, 10.64f, 4.26f, 10f)
            lineTo(7.64f, 10f); curveTo(7.56f, 10.66f, 7.52f, 11.32f, 7.52f, 12f)
            curveTo(7.52f, 12.68f, 7.56f, 13.34f, 7.64f, 14f); close()
            moveTo(5.08f, 16f); lineTo(8.03f, 16f); curveTo(8.35f, 17.25f, 8.81f, 18.45f, 9.41f, 19.56f)
            curveTo(7.57f, 18.93f, 6.04f, 17.66f, 5.08f, 16f); close()
            moveTo(8.03f, 8f); lineTo(5.08f, 8f); curveTo(6.04f, 6.34f, 7.57f, 5.07f, 9.41f, 4.44f)
            curveTo(8.81f, 5.55f, 8.35f, 6.75f, 8.03f, 8f); close()
            moveTo(12f, 19.96f); curveTo(11.17f, 18.76f, 10.52f, 17.43f, 10.09f, 16f); lineTo(13.91f, 16f)
            curveTo(13.48f, 17.43f, 12.83f, 18.76f, 12f, 19.96f); close()
            moveTo(14.34f, 14f); lineTo(9.66f, 14f); curveTo(9.57f, 13.34f, 9.52f, 12.68f, 9.52f, 12f)
            curveTo(9.52f, 11.32f, 9.57f, 10.65f, 9.66f, 10f); lineTo(14.34f, 10f)
            curveTo(14.43f, 10.65f, 14.48f, 11.32f, 14.48f, 12f); curveTo(14.48f, 12.68f, 14.43f, 13.34f, 14.34f, 14f); close()
            moveTo(14.59f, 19.56f); curveTo(15.19f, 18.45f, 15.65f, 17.25f, 15.97f, 16f); lineTo(18.92f, 16f)
            curveTo(17.96f, 17.65f, 16.43f, 18.93f, 14.59f, 19.56f); close()
            moveTo(16.36f, 14f); curveTo(16.44f, 13.34f, 16.48f, 12.68f, 16.48f, 12f)
            curveTo(16.48f, 11.32f, 16.44f, 10.66f, 16.36f, 10f); lineTo(19.74f, 10f)
            curveTo(19.9f, 10.64f, 20f, 11.31f, 20f, 12f); curveTo(20f, 12.69f, 19.9f, 13.36f, 19.74f, 14f); close()
        }
    }

    val PushPin: ImageVector by lazy {
        vec("PushPin") {
            moveTo(16f, 9f); lineTo(16f, 4f); lineTo(17f, 4f); lineTo(17f, 2f); lineTo(7f, 2f)
            lineTo(7f, 4f); lineTo(8f, 4f); lineTo(8f, 9f); curveTo(8f, 10.66f, 6.66f, 12f, 5f, 12f)
            lineTo(5f, 14f); lineTo(10.97f, 14f); lineTo(10.97f, 21f); lineTo(11.97f, 22f)
            lineTo(12.97f, 21f); lineTo(12.97f, 14f); lineTo(19f, 14f); lineTo(19f, 12f)
            curveTo(17.34f, 12f, 16f, 10.66f, 16f, 9f); close()
        }
    }

    val Archive: ImageVector by lazy {
        vec("Archive") {
            moveTo(20.54f, 5.23f); lineTo(19.15f, 3.55f); curveTo(18.88f, 3.21f, 18.47f, 3f, 18f, 3f)
            lineTo(6f, 3f); curveTo(5.53f, 3f, 5.12f, 3.21f, 4.84f, 3.55f); lineTo(3.46f, 5.23f)
            curveTo(3.17f, 5.57f, 3f, 6.02f, 3f, 6.5f); lineTo(3f, 19f)
            curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f); lineTo(19f, 21f)
            curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f); lineTo(21f, 6.5f)
            curveTo(21f, 6.02f, 20.83f, 5.57f, 20.54f, 5.23f); close()
            moveTo(12f, 17.5f); lineTo(6.5f, 12f); lineTo(10f, 12f); lineTo(10f, 10f)
            lineTo(14f, 10f); lineTo(14f, 12f); lineTo(17.5f, 12f); close()
            moveTo(5.12f, 5f); lineTo(5.93f, 4f); lineTo(17.93f, 4f); lineTo(18.87f, 5f); close()
        }
    }

    val MoreVert: ImageVector by lazy {
        vec("MoreVert") {
            moveTo(12f, 8f); curveTo(13.1f, 8f, 14f, 7.1f, 14f, 6f); curveTo(14f, 4.9f, 13.1f, 4f, 12f, 4f)
            curveTo(10.9f, 4f, 10f, 4.9f, 10f, 6f); curveTo(10f, 7.1f, 10.9f, 8f, 12f, 8f); close()
            moveTo(12f, 10f); curveTo(10.9f, 10f, 10f, 10.9f, 10f, 12f); curveTo(10f, 13.1f, 10.9f, 14f, 12f, 14f)
            curveTo(13.1f, 14f, 14f, 13.1f, 14f, 12f); curveTo(14f, 10.9f, 13.1f, 10f, 12f, 10f); close()
            moveTo(12f, 16f); curveTo(10.9f, 16f, 10f, 16.9f, 10f, 18f); curveTo(10f, 19.1f, 10.9f, 20f, 12f, 20f)
            curveTo(13.1f, 20f, 14f, 19.1f, 14f, 18f); curveTo(14f, 16.9f, 13.1f, 16f, 12f, 16f); close()
        }
    }

    val DesktopWindows: ImageVector by lazy {
        vec("DesktopWindows") {
            moveTo(21f, 2f); lineTo(3f, 2f); curveTo(1.9f, 2f, 1f, 2.9f, 1f, 4f); lineTo(1f, 16f)
            curveTo(1f, 17.1f, 1.9f, 18f, 3f, 18f); lineTo(10f, 18f); lineTo(10f, 20f); lineTo(8f, 20f)
            lineTo(8f, 22f); lineTo(16f, 22f); lineTo(16f, 20f); lineTo(14f, 20f); lineTo(14f, 18f)
            lineTo(21f, 18f); curveTo(22.1f, 18f, 23f, 17.1f, 23f, 16f); lineTo(23f, 4f)
            curveTo(23f, 2.9f, 22.1f, 2f, 21f, 2f); close()
            moveTo(21f, 16f); lineTo(3f, 16f); lineTo(3f, 4f); lineTo(21f, 4f); close()
        }
    }

    val PhoneAndroid: ImageVector by lazy {
        vec("PhoneAndroid") {
            moveTo(16f, 1f); lineTo(8f, 1f); curveTo(6.34f, 1f, 5f, 2.34f, 5f, 4f); lineTo(5f, 20f)
            curveTo(5f, 21.66f, 6.34f, 23f, 8f, 23f); lineTo(16f, 23f); curveTo(17.66f, 23f, 19f, 21.66f, 19f, 20f)
            lineTo(19f, 4f); curveTo(19f, 2.34f, 17.66f, 1f, 16f, 1f); close()
            moveTo(14f, 21f); lineTo(10f, 21f); lineTo(10f, 20f); lineTo(14f, 20f); close()
            moveTo(17.25f, 18f); lineTo(6.75f, 18f); lineTo(6.75f, 4f); lineTo(17.25f, 4f); close()
        }
    }

    val OpenInNew: ImageVector by lazy {
        vec("OpenInNew") {
            moveTo(19f, 19f); lineTo(5f, 19f); lineTo(5f, 5f); lineTo(12f, 5f); lineTo(12f, 3f)
            lineTo(5f, 3f); curveTo(3.89f, 3f, 3f, 3.9f, 3f, 5f); lineTo(3f, 19f)
            curveTo(3f, 20.1f, 3.89f, 21f, 5f, 21f); lineTo(19f, 21f)
            curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f); lineTo(21f, 12f); lineTo(19f, 12f); close()
            moveTo(14f, 3f); lineTo(14f, 5f); lineTo(17.59f, 5f); lineTo(7.76f, 14.83f)
            lineTo(9.17f, 16.24f); lineTo(19f, 6.41f); lineTo(19f, 10f); lineTo(21f, 10f); lineTo(21f, 3f); close()
        }
    }

    val Save: ImageVector by lazy {
        vec("Save") {
            moveTo(17f, 3f); lineTo(5f, 3f); curveTo(3.89f, 3f, 3f, 3.9f, 3f, 5f); lineTo(3f, 19f)
            curveTo(3f, 20.1f, 3.89f, 21f, 5f, 21f); lineTo(19f, 21f)
            curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f); lineTo(21f, 7f); close()
            moveTo(12f, 19f); curveTo(10.34f, 19f, 9f, 17.66f, 9f, 16f); curveTo(9f, 14.34f, 10.34f, 13f, 12f, 13f)
            curveTo(13.66f, 13f, 15f, 14.34f, 15f, 16f); curveTo(15f, 17.66f, 13.66f, 19f, 12f, 19f); close()
            moveTo(15f, 9f); lineTo(5f, 9f); lineTo(5f, 5f); lineTo(15f, 5f); close()
        }
    }

    val NoteAdd: ImageVector by lazy {
        vec("NoteAdd") {
            moveTo(14f, 2f); lineTo(6f, 2f); curveTo(4.9f, 2f, 4.01f, 2.9f, 4.01f, 4f)
            lineTo(4f, 20f); curveTo(4f, 21.1f, 4.89f, 22f, 5.99f, 22f); lineTo(18f, 22f)
            curveTo(19.1f, 22f, 20f, 21.1f, 20f, 20f); lineTo(20f, 8f); close()
            moveTo(16f, 16f); lineTo(13f, 16f); lineTo(13f, 19f); lineTo(11f, 19f); lineTo(11f, 16f)
            lineTo(8f, 16f); lineTo(8f, 14f); lineTo(11f, 14f); lineTo(11f, 11f); lineTo(13f, 11f)
            lineTo(13f, 14f); lineTo(16f, 14f); close()
            moveTo(13f, 9f); lineTo(13f, 3.5f); lineTo(18.5f, 9f); close()
        }
    }

    val Wifi: ImageVector by lazy {
        vec("Wifi") {
            moveTo(1f, 9f); lineTo(3f, 11f); curveTo(7.97f, 6.03f, 16.03f, 6.03f, 21f, 11f)
            lineTo(23f, 9f); curveTo(16.93f, 2.93f, 7.08f, 2.93f, 1f, 9f); close()
            moveTo(5f, 13f); lineTo(7f, 15f); curveTo(9.76f, 12.24f, 14.24f, 12.24f, 17f, 15f)
            lineTo(19f, 13f); curveTo(15.14f, 9.14f, 8.87f, 9.14f, 5f, 13f); close()
            moveTo(9f, 17f); lineTo(12f, 20f); lineTo(15f, 17f)
            curveTo(13.35f, 15.34f, 10.66f, 15.34f, 9f, 17f); close()
        }
    }

    val Pets: ImageVector by lazy {
        vec("Pets") {
            moveTo(4.5f, 7f); curveTo(5.88f, 7f, 7f, 8.12f, 7f, 9.5f); curveTo(7f, 10.88f, 5.88f, 12f, 4.5f, 12f)
            curveTo(3.12f, 12f, 2f, 10.88f, 2f, 9.5f); curveTo(2f, 8.12f, 3.12f, 7f, 4.5f, 7f); close()
            moveTo(9f, 3f); curveTo(10.38f, 3f, 11.5f, 4.12f, 11.5f, 5.5f); curveTo(11.5f, 6.88f, 10.38f, 8f, 9f, 8f)
            curveTo(7.62f, 8f, 6.5f, 6.88f, 6.5f, 5.5f); curveTo(6.5f, 4.12f, 7.62f, 3f, 9f, 3f); close()
            moveTo(15f, 3f); curveTo(16.38f, 3f, 17.5f, 4.12f, 17.5f, 5.5f); curveTo(17.5f, 6.88f, 16.38f, 8f, 15f, 8f)
            curveTo(13.62f, 8f, 12.5f, 6.88f, 12.5f, 5.5f); curveTo(12.5f, 4.12f, 13.62f, 3f, 15f, 3f); close()
            moveTo(19.5f, 7f); curveTo(20.88f, 7f, 22f, 8.12f, 22f, 9.5f); curveTo(22f, 10.88f, 20.88f, 12f, 19.5f, 12f)
            curveTo(18.12f, 12f, 17f, 10.88f, 17f, 9.5f); curveTo(17f, 8.12f, 18.12f, 7f, 19.5f, 7f); close()
            moveTo(17.34f, 14.86f); curveTo(16.47f, 13.84f, 15.74f, 12.97f, 14.86f, 11.95f)
            curveTo(14.4f, 11.41f, 13.81f, 10.87f, 13.11f, 10.63f); curveTo(12.74f, 10.51f, 12.37f, 10.45f, 12f, 10.45f)
            curveTo(11.63f, 10.45f, 11.26f, 10.51f, 10.89f, 10.63f); curveTo(10.19f, 10.87f, 9.6f, 11.41f, 9.14f, 11.95f)
            curveTo(8.26f, 12.97f, 7.53f, 13.84f, 6.66f, 14.86f); curveTo(5.35f, 16.17f, 3.73f, 17.63f, 4.04f, 19.65f)
            curveTo(4.33f, 20.67f, 5.06f, 21.68f, 6.36f, 21.95f); curveTo(7.09f, 22.1f, 9.42f, 21.51f, 11.93f, 21.51f)
            lineTo(12.11f, 21.51f); curveTo(14.62f, 21.51f, 16.95f, 22.09f, 17.68f, 21.95f)
            curveTo(18.98f, 21.68f, 19.71f, 20.67f, 20f, 19.65f); curveTo(20.28f, 17.63f, 18.65f, 16.17f, 17.34f, 14.86f); close()
        }
    }

    val Power: ImageVector by lazy {
        vec("Power") {
            moveTo(13f, 3f); lineTo(11f, 3f); lineTo(11f, 13f); lineTo(13f, 13f); close()
            moveTo(17.83f, 5.17f); lineTo(16.41f, 6.59f); curveTo(17.99f, 7.86f, 19f, 9.81f, 19f, 12f)
            curveTo(19f, 15.87f, 15.87f, 19f, 12f, 19f); curveTo(8.13f, 19f, 5f, 15.87f, 5f, 12f)
            curveTo(5f, 9.81f, 6.01f, 7.86f, 7.58f, 6.58f); lineTo(6.17f, 5.17f)
            curveTo(4.23f, 6.82f, 3f, 9.26f, 3f, 12f); curveTo(3f, 16.97f, 7.03f, 21f, 12f, 21f)
            curveTo(16.97f, 21f, 21f, 16.97f, 21f, 12f); curveTo(21f, 9.26f, 19.77f, 6.82f, 17.83f, 5.17f); close()
        }
    }

    val LockClock: ImageVector by lazy {
        vec("LockClock") {
            // Padlock body (CCW)
            moveTo(11f, 17f); curveTo(11f, 13.53f, 13.61f, 10.67f, 17f, 10.11f)
            lineTo(17f, 9f); curveTo(17f, 7.9f, 16.1f, 7f, 15f, 7f); lineTo(14f, 7f); lineTo(14f, 5f)
            curveTo(14f, 2.79f, 12.21f, 1f, 10f, 1f); curveTo(7.79f, 1f, 6f, 2.79f, 6f, 5f)
            lineTo(6f, 7f); lineTo(5f, 7f); curveTo(3.9f, 7f, 3f, 7.9f, 3f, 9f); lineTo(3f, 19f)
            curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f); lineTo(12.26f, 21f)
            curveTo(11.46f, 19.87f, 11f, 18.49f, 11f, 17f); close()
            // Shackle cutout (CW)
            moveTo(8f, 7f); lineTo(8f, 5f); curveTo(8f, 3.9f, 8.9f, 3f, 10f, 3f)
            curveTo(11.1f, 3f, 12f, 3.9f, 12f, 5f); lineTo(12f, 7f); close()
            // Clock outer circle (CCW)
            moveTo(18f, 12f); curveTo(15.24f, 12f, 13f, 14.24f, 13f, 17f)
            curveTo(13f, 19.76f, 15.24f, 22f, 18f, 22f); curveTo(20.76f, 22f, 23f, 19.76f, 23f, 17f)
            curveTo(23f, 14.24f, 20.76f, 12f, 18f, 12f); close()
            // Clock inner cutout (CW)
            moveTo(18f, 20.4f); curveTo(16.12f, 20.4f, 14.6f, 18.88f, 14.6f, 17f)
            curveTo(14.6f, 15.12f, 16.12f, 13.6f, 18f, 13.6f); curveTo(19.88f, 13.6f, 21.4f, 15.12f, 21.4f, 17f)
            curveTo(21.4f, 18.88f, 19.88f, 20.4f, 18f, 20.4f); close()
            // Clock hands
            moveTo(18.6f, 14.5f); lineTo(17.4f, 14.5f); lineTo(17.4f, 17.4f)
            lineTo(19.9f, 18.9f); lineTo(20.5f, 17.9f); lineTo(18.6f, 16.8f); close()
        }
    }

    val Visibility: ImageVector by lazy {
        vec("Visibility") {
            // Outer eye (CCW)
            moveTo(12f, 4.5f); curveTo(7f, 4.5f, 2.73f, 7.61f, 1f, 12f)
            curveTo(2.73f, 16.39f, 7f, 19.5f, 12f, 19.5f); curveTo(17f, 19.5f, 21.27f, 16.39f, 23f, 12f)
            curveTo(21.27f, 7.61f, 17f, 4.5f, 12f, 4.5f); close()
            // Inner iris cutout (CW)
            moveTo(12f, 17f); curveTo(9.24f, 17f, 7f, 14.76f, 7f, 12f)
            curveTo(7f, 9.24f, 9.24f, 7f, 12f, 7f); curveTo(14.76f, 7f, 17f, 9.24f, 17f, 12f)
            curveTo(17f, 14.76f, 14.76f, 17f, 12f, 17f); close()
            // Pupil (CCW)
            moveTo(12f, 9f); curveTo(10.34f, 9f, 9f, 10.34f, 9f, 12f)
            curveTo(9f, 13.66f, 10.34f, 15f, 12f, 15f); curveTo(13.66f, 15f, 15f, 13.66f, 15f, 12f)
            curveTo(15f, 10.34f, 13.66f, 9f, 12f, 9f); close()
        }
    }

    val StopCircle: ImageVector by lazy {
        vec("StopCircle") {
            // Outer circle (CCW)
            moveTo(12f, 2f); curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            curveTo(2f, 17.52f, 6.48f, 22f, 12f, 22f); curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            curveTo(22f, 6.48f, 17.52f, 2f, 12f, 2f); close()
            // Inner square cutout (CW)
            moveTo(8f, 8f); lineTo(16f, 8f); lineTo(16f, 16f); lineTo(8f, 16f); close()
        }
    }

    val Splitscreen: ImageVector by lazy {
        vec("Splitscreen") {
            // Top pane outer (CCW)
            moveTo(19f, 2f); lineTo(5f, 2f); curveTo(3.9f, 2f, 3f, 2.9f, 3f, 4f); lineTo(3f, 9f)
            curveTo(3f, 10.1f, 3.9f, 11f, 5f, 11f); lineTo(19f, 11f); curveTo(20.1f, 11f, 21f, 10.1f, 21f, 9f)
            lineTo(21f, 4f); curveTo(21f, 2.9f, 20.1f, 2f, 19f, 2f); close()
            // Top pane inner cutout (CW)
            moveTo(5f, 4f); lineTo(19f, 4f); lineTo(19f, 9f); lineTo(5f, 9f); close()
            // Bottom pane outer (CCW)
            moveTo(19f, 13f); lineTo(5f, 13f); curveTo(3.9f, 13f, 3f, 13.9f, 3f, 15f); lineTo(3f, 20f)
            curveTo(3f, 21.1f, 3.9f, 22f, 5f, 22f); lineTo(19f, 22f); curveTo(20.1f, 22f, 21f, 21.1f, 21f, 20f)
            lineTo(21f, 15f); curveTo(21f, 13.9f, 20.1f, 13f, 19f, 13f); close()
            // Bottom pane inner cutout (CW)
            moveTo(5f, 15f); lineTo(19f, 15f); lineTo(19f, 20f); lineTo(5f, 20f); close()
        }
    }

    val Fullscreen: ImageVector by lazy {
        vec("Fullscreen") {
            moveTo(7f, 14f); lineTo(5f, 14f); lineTo(5f, 19f); lineTo(10f, 19f); lineTo(10f, 17f); lineTo(7f, 17f); close()
            moveTo(5f, 10f); lineTo(7f, 10f); lineTo(7f, 7f); lineTo(10f, 7f); lineTo(10f, 5f); lineTo(5f, 5f); close()
            moveTo(17f, 17f); lineTo(14f, 17f); lineTo(14f, 19f); lineTo(19f, 19f); lineTo(19f, 14f); lineTo(17f, 14f); close()
            moveTo(14f, 5f); lineTo(14f, 7f); lineTo(17f, 7f); lineTo(17f, 10f); lineTo(19f, 10f); lineTo(19f, 5f); close()
        }
    }

    val Mic: ImageVector by lazy {
        vec("Mic") {
            moveTo(12f, 14f); curveTo(13.66f, 14f, 15f, 12.66f, 15f, 11f); lineTo(15f, 5f)
            curveTo(15f, 3.34f, 13.66f, 2f, 12f, 2f); curveTo(10.34f, 2f, 9f, 3.34f, 9f, 5f)
            lineTo(9f, 11f); curveTo(9f, 12.66f, 10.34f, 14f, 12f, 14f); close()
            moveTo(17.3f, 11f); curveTo(17.3f, 14f, 14.76f, 16.1f, 12f, 16.1f)
            curveTo(9.24f, 16.1f, 6.7f, 14f, 6.7f, 11f); lineTo(5f, 11f)
            curveTo(5f, 14.41f, 7.72f, 17.23f, 11f, 17.72f); lineTo(11f, 21f); lineTo(13f, 21f)
            lineTo(13f, 17.72f); curveTo(16.28f, 17.23f, 19f, 14.41f, 19f, 11f); close()
        }
    }

    val Undo: ImageVector by lazy {
        vec("Undo") {
            moveTo(12.5f, 8f); curveTo(9.85f, 8f, 7.45f, 8.99f, 5.6f, 10.6f)
            lineTo(2f, 7f); lineTo(2f, 16f); lineTo(11f, 16f); lineTo(7.38f, 12.38f)
            curveTo(8.77f, 11.22f, 10.54f, 10.5f, 12.5f, 10.5f)
            curveTo(16.04f, 10.5f, 19.05f, 12.81f, 20.1f, 16f); lineTo(22.47f, 15.22f)
            curveTo(21.08f, 11.03f, 17.15f, 8f, 12.5f, 8f); close()
        }
    }
}
