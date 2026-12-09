package com.csiss.inventory.ui.supplier

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Ink = Color(0xFF182B48)
internal val Muted = Color(0xFF718198)
internal val Blue = Color(0xFF132945)
internal val Background = Color(0xFFF1F6FB)
internal val Line = Color(0xFFE0E6EF)
internal val White = Color.White
internal val Red = Color(0xFFE45465)
internal val RedBorder = Color(0xFFFDA4AF)
internal val Green = Color(0xFF059669)
internal val GreenBg = Color(0xFFD1FAE5)
internal val GrayBadge = Color(0xFF4B5563)
internal val GrayBadgeBg = Color(0xFFE5E7EB)
internal val Yellow = Color(0xFFFBBF24)
internal val Shape = RoundedCornerShape(14.dp)

private val CardColors = listOf(
    Color(0xFF3B82F6),
    Color(0xFF10B981),
    Color(0xFF8B5CF6),
    Color(0xFFF59E0B),
    Color(0xFFEC4899),
    Color(0xFF06B6D4),
    Color(0xFF6366F1)
)

internal fun supplierAvatarColor(supplier: Supplier): Color {
    if (!supplier.isActive) return Color(0xFF9CA3AF)
    val index = ((supplier.id % CardColors.size) + CardColors.size).toInt() % CardColors.size
    return CardColors[index]
}

@Composable
internal fun SupplierCard(
    supplier: Supplier,
    onClick: (() -> Unit)? = null
) {
    val avatarColor = supplierAvatarColor(supplier)
    val cardContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(avatarColor, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = supplier.initials,
                    color = White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    text = supplier.name,
                    color = Ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = supplier.contactPerson.ifBlank { "General Contact" },
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = supplier.phone.ifBlank { "No phone number" },
                    color = Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            Text(
                text = if (supplier.isActive) "Active" else "Inactive",
                color = if (supplier.isActive) Green else GrayBadge,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .background(
                        if (supplier.isActive) GreenBg else GrayBadgeBg,
                        RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )

            if (onClick != null) {
                Text(
                    text = " ›",
                    color = Color(0xFF34B9DB),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clearAndSetSemantics {}
                )
            }
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = White,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
            content = cardContent
        )
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = White,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
            content = cardContent
        )
    }
}

@Composable
internal fun SupplierField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
    isError: Boolean = false,
    errorMessage: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            label = { Text(label) },
            placeholder = if (placeholder.isEmpty()) null else { { Text(placeholder) } },
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            singleLine = singleLine,
            minLines = minLines,
            isError = isError,
            shape = Shape,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = White,
                unfocusedContainerColor = White,
                disabledContainerColor = Color(0xFFF8FAFC),
                unfocusedBorderColor = Line,
                focusedBorderColor = Blue,
                disabledBorderColor = Line,
                focusedTextColor = Ink,
                unfocusedTextColor = Ink,
                disabledTextColor = Muted,
                focusedLabelColor = Blue,
                unfocusedLabelColor = Muted,
                disabledLabelColor = Muted,
                errorBorderColor = Red
            )
        )
        if (isError && errorMessage.isNotEmpty()) {
            Text(
                text = errorMessage,
                color = Red,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

@Composable
internal fun SupplierScreenTitle(
    title: String,
    caption: String,
    back: () -> Unit,
    enabled: Boolean = true
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(
            onClick = back,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) {
            Text("‹ Back", color = if (enabled) Blue else Muted, fontSize = 14.sp)
        }
        Text(
            text = title,
            color = Ink,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = caption,
            color = Muted,
            fontSize = 13.sp
        )
    }
}

@Composable
internal fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    textColor: Color = White,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Blue,
            contentColor = textColor,
            disabledContainerColor = Blue.copy(alpha = 0.55f),
            disabledContentColor = textColor.copy(alpha = 0.85f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = textColor
                )
            }
            Text(
                text = label,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = textColor
            )
        }
    }
}

@Composable
internal fun OutlinedDeleteButton(
    label: String = "Delete",
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (enabled) RedBorder else Line),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = Red,
            disabledContentColor = Muted
        )
    ) {
        Text(
            text = label,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
    }
}
