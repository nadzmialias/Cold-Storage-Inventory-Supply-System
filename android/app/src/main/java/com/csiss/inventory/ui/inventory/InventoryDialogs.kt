package com.csiss.inventory.ui.inventory

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun InventoryDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = White,
        shape = RoundedCornerShape(20.dp),
        title = {
            ProvideTextStyle(
                MaterialTheme.typography.headlineSmall.copy(
                    color = Ink,
                    fontWeight = FontWeight.Bold
                )
            ) {
                title()
            }
        },
        text = {
            ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(color = Muted)) {
                text()
            }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton
    )
}
