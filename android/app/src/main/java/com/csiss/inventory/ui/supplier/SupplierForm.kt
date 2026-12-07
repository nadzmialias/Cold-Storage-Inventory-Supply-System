package com.csiss.inventory.ui.supplier

import android.util.Patterns
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SupplierForm(
    supplier: Supplier?,
    isSaving: Boolean = false,
    back: () -> Unit,
    save: (String, String, String, String, String, String) -> Unit,
    delete: (() -> Unit)? = null
) {
    var name by rememberSaveable(supplier?.id) { mutableStateOf(supplier?.name.orEmpty()) }
    var contactPerson by rememberSaveable(supplier?.id) { mutableStateOf(supplier?.contactPerson.orEmpty()) }
    var username by rememberSaveable(supplier?.id) { mutableStateOf("") }
    var phone by rememberSaveable(supplier?.id) { mutableStateOf(supplier?.phone.orEmpty()) }
    var email by rememberSaveable(supplier?.id) { mutableStateOf(supplier?.email.orEmpty()) }
    var address by rememberSaveable(supplier?.id) { mutableStateOf(supplier?.address.orEmpty()) }

    var nameError by rememberSaveable { mutableStateOf("") }
    var usernameError by rememberSaveable { mutableStateOf("") }
    var phoneError by rememberSaveable { mutableStateOf("") }
    var emailError by rememberSaveable { mutableStateOf("") }

    val isEdit = supplier != null

    LazyColumn(
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Screen Title
        item {
            SupplierScreenTitle(
                title = if (isEdit) "Edit supplier" else "Add supplier",
                caption = if (isEdit) {
                    "Update the supplier information."
                } else {
                    "Complete the details below. An invitation will be sent to the representative's email."
                },
                back = { if (!isSaving) back() }
            )
        }

        // Supplier Company Name *
        item {
            SupplierField(
                value = name,
                onChange = {
                    name = it
                    nameError = ""
                },
                label = "Supplier company name *",
                isError = nameError.isNotEmpty(),
                errorMessage = nameError
            )
        }

        // Contact Person
        item {
            SupplierField(
                value = contactPerson,
                onChange = { contactPerson = it },
                label = "Contact person"
            )
        }

        // Portal Account Username * (new supplier only)
        if (!isEdit) {
            item {
                SupplierField(
                    value = username,
                    onChange = {
                        username = it
                        usernameError = ""
                    },
                    label = "Account username * (for supplier login)",
                    isError = usernameError.isNotEmpty(),
                    errorMessage = usernameError
                )
            }
        }

        // Phone Number *
        item {
            SupplierField(
                value = phone,
                onChange = {
                    phone = it
                    phoneError = ""
                },
                label = "Phone number * (e.g. 012-3456789)",
                keyboard = KeyboardType.Phone,
                isError = phoneError.isNotEmpty(),
                errorMessage = phoneError
            )
        }

        // Email Address *
        item {
            SupplierField(
                value = email,
                onChange = {
                    email = it
                    emailError = ""
                },
                label = if (isEdit) {
                    "Email address * (must have @)"
                } else {
                    "Representative email * (invitation will be sent)"
                },
                keyboard = KeyboardType.Email,
                isError = emailError.isNotEmpty(),
                errorMessage = emailError
            )
        }

        // Address
        item {
            SupplierField(
                value = address,
                onChange = { address = it },
                label = "Address",
                singleLine = false,
                minLines = 3
            )
        }

        // Save / Update Button
        item {
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                label = when {
                    isSaving && !isEdit -> "Sending Invitation…"
                    isSaving -> "Updating…"
                    isEdit -> "Update"
                    else -> "Save & Invite"
                },
                onClick = {
                    if (isSaving) return@PrimaryButton
                    var isValid = true

                    // 1. Name validation
                    if (name.trim().isBlank()) {
                        nameError = "Supplier company name is required"
                        isValid = false
                    }

                    // 2. Username validation (create only)
                    val trimmedUsername = username.trim()
                    if (!isEdit) {
                        if (trimmedUsername.isBlank()) {
                            usernameError = "Username is required"
                            isValid = false
                        } else if (trimmedUsername.any { it.isWhitespace() }) {
                            usernameError = "Username cannot contain spaces"
                            isValid = false
                        } else if (trimmedUsername.length < 3 || trimmedUsername.length > 50) {
                            usernameError = "Username must be 3–50 characters"
                            isValid = false
                        }
                    }

                    // 3. Phone validation
                    val trimmedPhone = phone.trim()
                    val digits = trimmedPhone.filter { it.isDigit() }
                    if (trimmedPhone.isBlank()) {
                        phoneError = "Phone number is required"
                        isValid = false
                    } else if (!trimmedPhone.startsWith("01") && !digits.startsWith("01") && !digits.startsWith("601")) {
                        phoneError = "Phone number must start with 01 (e.g. 012-3456789)"
                        isValid = false
                    } else if (digits.length < 9 || digits.length > 12) {
                        phoneError = "Please enter a valid phone number (e.g. 012-3456789)"
                        isValid = false
                    }

                    // 4. Email validation
                    val trimmedEmail = email.trim()
                    if (trimmedEmail.isBlank()) {
                        emailError = "Email address is required"
                        isValid = false
                    } else if (!trimmedEmail.contains("@")) {
                        emailError = "Email address must contain '@' (e.g. name@example.com)"
                        isValid = false
                    } else if (!Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches()) {
                        emailError = "Please enter a valid email address (e.g. name@example.com)"
                        isValid = false
                    }

                    if (isValid) {
                        save(
                            name.trim(),
                            contactPerson.trim(),
                            trimmedPhone,
                            trimmedEmail,
                            address.trim(),
                            trimmedUsername
                        )
                    }
                }
            )
        }

        // Delete button if in edit mode (optional)
        if (isEdit && delete != null) {
            item {
                OutlinedDeleteButton(
                    label = "Delete",
                    onClick = { if (!isSaving) delete() }
                )
            }
        }

        // Cancel Button
        item {
            TextButton(
                onClick = { if (!isSaving) back() },
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Cancel",
                    color = Muted,
                    fontSize = 14.sp
                )
            }
        }
    }
}
