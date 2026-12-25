package com.csiss.inventory.ui.components

/*
MIT License

Copyright (c) 2020 Microsoft Corporation

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
*/
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

// Bullets positioned on the left (LTR) for English navigation; property name retained for callers.
val FluentuiSystemIconsClipboardBulletListRtl: ImageVector
    get() {
        if (_FluentuiSystemIconsClipboardBulletListRtl != null) return _FluentuiSystemIconsClipboardBulletListRtl!!

        _FluentuiSystemIconsClipboardBulletListRtl = ImageVector.Builder(
            name = "clipboard-bullet-list-ltr",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 20f,
            viewportHeight = 20f
        ).apply {
            path(
                fill = SolidColor(Color.Black)
            ) {
                // Left-side bullets (x = 7.25, r = 0.75)
                moveTo(7.25f, 9.25f)
                curveTo(6.8358f, 9.25f, 6.5f, 8.91421f, 6.5f, 8.5f)
                curveTo(6.5f, 8.08579f, 6.8358f, 7.75f, 7.25f, 7.75f)
                curveTo(7.6642f, 7.75f, 8f, 8.08579f, 8f, 8.5f)
                curveTo(8f, 8.91421f, 7.6642f, 9.25f, 7.25f, 9.25f)
                close()
                moveTo(7.25f, 12.25f)
                curveTo(6.8358f, 12.25f, 6.5f, 11.9142f, 6.5f, 11.5f)
                curveTo(6.5f, 11.0858f, 6.8358f, 10.75f, 7.25f, 10.75f)
                curveTo(7.6642f, 10.75f, 8f, 11.0858f, 8f, 11.5f)
                curveTo(8f, 11.9142f, 7.6642f, 12.25f, 7.25f, 12.25f)
                close()
                moveTo(6.5f, 14.5f)
                curveTo(6.5f, 14.9142f, 6.8358f, 15.25f, 7.25f, 15.25f)
                curveTo(7.6642f, 15.25f, 8f, 14.9142f, 8f, 14.5f)
                curveTo(8f, 14.0858f, 7.6642f, 13.75f, 7.25f, 13.75f)
                curveTo(6.8358f, 13.75f, 6.5f, 14.0858f, 6.5f, 14.5f)
                close()
                // Right-side lines (x = 9.0..13.5)
                moveTo(9f, 8.5f)
                curveTo(9f, 8.22386f, 9.22386f, 8f, 9.5f, 8f)
                horizontalLineTo(13f)
                curveTo(13.2761f, 8f, 13.5f, 8.22386f, 13.5f, 8.5f)
                curveTo(13.5f, 8.77614f, 13.2761f, 9f, 13f, 9f)
                horizontalLineTo(9.5f)
                curveTo(9.22386f, 9f, 9f, 8.77614f, 9f, 8.5f)
                close()
                moveTo(9f, 11.5f)
                curveTo(9f, 11.2239f, 9.22386f, 11f, 9.5f, 11f)
                horizontalLineTo(13f)
                curveTo(13.2761f, 11f, 13.5f, 11.2239f, 13.5f, 11.5f)
                curveTo(13.5f, 11.7761f, 13.2761f, 12f, 13f, 12f)
                horizontalLineTo(9.5f)
                curveTo(9.22386f, 12f, 9f, 11.7761f, 9f, 11.5f)
                close()
                moveTo(9f, 14.5f)
                curveTo(9f, 14.2239f, 9.22386f, 14f, 9.5f, 14f)
                horizontalLineTo(13f)
                curveTo(13.2761f, 14f, 13.5f, 14.2239f, 13.5f, 14.5f)
                curveTo(13.5f, 14.7761f, 13.2761f, 15f, 13f, 15f)
                horizontalLineTo(9.5f)
                curveTo(9.22386f, 15f, 9f, 14.7761f, 9f, 14.5f)
                close()
                moveTo(8.5f, 2f)
                curveTo(7.84689f, 2f, 7.29127f, 2.4174f, 7.08535f, 3f)
                horizontalLineTo(5.5f)
                curveTo(4.67157f, 3f, 4f, 3.67157f, 4f, 4.5f)
                verticalLineTo(16.5f)
                curveTo(4f, 17.3284f, 4.67157f, 18f, 5.5f, 18f)
                horizontalLineTo(14.5f)
                curveTo(15.3284f, 18f, 16f, 17.3284f, 16f, 16.5f)
                verticalLineTo(4.5f)
                curveTo(16f, 3.67157f, 15.3284f, 3f, 14.5f, 3f)
                horizontalLineTo(12.9146f)
                curveTo(12.7087f, 2.4174f, 12.1531f, 2f, 11.5f, 2f)
                horizontalLineTo(8.5f)
                close()
                moveTo(8f, 3.5f)
                curveTo(8f, 3.22386f, 8.22386f, 3f, 8.5f, 3f)
                horizontalLineTo(11.5f)
                curveTo(11.7761f, 3f, 12f, 3.22386f, 12f, 3.5f)
                curveTo(12f, 3.77614f, 11.7761f, 4f, 11.5f, 4f)
                horizontalLineTo(8.5f)
                curveTo(8.22386f, 4f, 8f, 3.77614f, 8f, 3.5f)
                close()
                moveTo(5.5f, 4f)
                horizontalLineTo(7.08535f)
                curveTo(7.29127f, 4.5826f, 7.84689f, 5f, 8.5f, 5f)
                horizontalLineTo(11.5f)
                curveTo(12.1531f, 5f, 12.7087f, 4.5826f, 12.9146f, 4f)
                horizontalLineTo(14.5f)
                curveTo(14.7761f, 4f, 15f, 4.22386f, 15f, 4.5f)
                verticalLineTo(16.5f)
                curveTo(15f, 16.7761f, 14.7761f, 17f, 14.5f, 17f)
                horizontalLineTo(5.5f)
                curveTo(5.22386f, 17f, 5f, 16.7761f, 5f, 16.5f)
                verticalLineTo(4.5f)
                curveTo(5f, 4.22386f, 5.22386f, 4f, 5.5f, 4f)
                close()
            }
        }.build()
        
        return _FluentuiSystemIconsClipboardBulletListRtl!!
    }

private var _FluentuiSystemIconsClipboardBulletListRtl: ImageVector? = null