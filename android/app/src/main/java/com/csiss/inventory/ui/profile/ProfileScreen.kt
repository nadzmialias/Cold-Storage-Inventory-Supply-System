package com.csiss.inventory.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.csiss.inventory.data.CsissUser
import com.csiss.inventory.data.SupplierProfileInfo

private val Navy = Color(0xFF132945)
private val Background = Color(0xFFF1F6FB)
private val TextDark = Color(0xFF182B48)
private val TextMuted = Color(0xFF506583)
private val AlertRed = Color(0xFFC81E32)

@Composable
fun ProfileScreen(
    user: CsissUser,
    userEmail: String? = null,
    supplierProfile: SupplierProfileInfo? = null,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onLogout: () -> Unit
) {
    var showLogoutDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(user.userId) {
        onRefresh?.invoke()
    }

    val roleLabel = when (user.role) {
        "ADMIN" -> "Administrator"
        "SUPPLIER" -> "Supplier"
        else -> "Staff"
    }
    val effectiveEmail = supplierProfile?.email?.takeIf { it.isNotBlank() } ?: userEmail

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "ACCOUNT",
                    color = Color(0xFF506583),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                )

                Text(
                    text = "My Profile",
                    color = TextDark,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (onRefresh != null) {
                TextButton(
                    enabled = !isRefreshing,
                    onClick = onRefresh
                ) {
                    Text(
                        text = if (isRefreshing) "Refreshing…" else "Refresh",
                        color = Navy,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(Color(0xFFE7EFF9), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = user.fullName
                                .trim()
                                .take(1)
                                .uppercase()
                                .ifBlank { "U" },
                            color = Navy,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = user.fullName,
                            color = TextDark,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Text(
                            text = roleLabel,
                            color = TextMuted,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                HorizontalDivider(color = Color(0xFFE8EDF3))

                ProfileInfoRow(label = "Display Name", value = user.fullName)
                ProfileInfoRow(label = "Username", value = user.username)
                if (!effectiveEmail.isNullOrBlank()) {
                    ProfileInfoRow(label = "Email", value = effectiveEmail)
                }
                ProfileInfoRow(label = "Account Role", value = roleLabel)
            }
        }

        if (user.role == "SUPPLIER" && supplierProfile != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Supplier Company Info",
                        color = TextDark,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    HorizontalDivider(color = Color(0xFFE8EDF3))

                    ProfileInfoRow(
                        label = "Company Name",
                        value = supplierProfile.supplierName.ifBlank { "N/A" }
                    )
                    ProfileInfoRow(
                        label = "Contact Person",
                        value = supplierProfile.contactPerson.ifBlank { "N/A" }
                    )
                    ProfileInfoRow(
                        label = "Phone Number",
                        value = supplierProfile.phone.ifBlank { "N/A" }
                    )
                    ProfileInfoRow(
                        label = "Email",
                        value = supplierProfile.email.ifBlank { "N/A" }
                    )
                    ProfileInfoRow(
                        label = "Address",
                        value = supplierProfile.address.ifBlank { "N/A" }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = { showLogoutDialog = true },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AlertRed,
                contentColor = Color.White
            )
        ) {
            Text(
                text = "Log out",
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Log out of CSISS?") },
            text = { Text("You will return to the login screen.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        onLogout()
                    }
                ) {
                    Text(text = "Log out", color = AlertRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ProfileInfoRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = TextMuted,
            fontSize = 13.sp
        )

        Text(
            text = value,
            color = TextDark,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
