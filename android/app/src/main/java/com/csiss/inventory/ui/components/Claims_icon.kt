package com.csiss.inventory.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

val SupplierClaimIcon: ImageVector
    get() {
        if (_SupplierClaimIcon != null) return _SupplierClaimIcon!!

        _SupplierClaimIcon = ImageVector.Builder(
            name = "supplier-claim",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 32f,
            viewportHeight = 32f
        ).apply {
            // Top-left background document
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3f, 25f)
                horizontalLineTo(2f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, -1f)
                verticalLineTo(2f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineTo(20f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineTo(7f)
            }
            // Right background document
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(24f, 3f)
                horizontalLineTo(30f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineTo(26f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, 1f)
                horizontalLineTo(26f)
            }
            // Front document frame
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 7f)
                horizontalLineTo(25f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineTo(30f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, 1f)
                horizontalLineTo(7f)
                arcToRelative(1f, 1f, 0f, false, true, -1f, -1f)
                verticalLineTo(8f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                close()
            }
            // Document content lines
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 13f)
                horizontalLineTo(15f)
                moveTo(12f, 16f)
                horizontalLineTo(20f)
                moveTo(12f, 20f)
                horizontalLineTo(20f)
                moveTo(12f, 24f)
                horizontalLineTo(20f)
            }
        }.build()

        return _SupplierClaimIcon!!
    }

private var _SupplierClaimIcon: ImageVector? = null
