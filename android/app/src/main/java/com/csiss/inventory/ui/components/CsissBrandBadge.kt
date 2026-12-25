package com.csiss.inventory.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.csiss.inventory.R

private val BadgeNavyStart = Color(0xFF0D1F38)
private val BadgeNavyEnd = Color(0xFF19355C)
private val BadgeIceBorder = Color(0xFF38BDF8)

@Composable
fun CsissBrandBadge(
    size: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    showBorder: Boolean = false,
    contentDescription: String? = null
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(BadgeNavyStart, BadgeNavyEnd)
                )
            )
            .then(
                if (showBorder) {
                    Modifier.border(1.dp, BadgeIceBorder.copy(alpha = 0.4f), shape)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_csiss_brand_mark),
            contentDescription = contentDescription,
            modifier = Modifier.size(size * 0.78f)
        )
    }
}
