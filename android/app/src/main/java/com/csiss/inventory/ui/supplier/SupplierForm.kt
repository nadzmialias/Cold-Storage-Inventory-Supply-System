package com.csiss.inventory.ui.supplier

import android.util.Patterns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SupplierUsernameRegex = Regex("^[A-Za-z0-9._-]{3,40}$")
private val SupplierPhoneCharsRegex = Regex("^[+0-9()\\-\\s]+$")

@Composable
internal fun SupplierForm(
    supplier: Supplier?,
    isSaving: Boolean = false,
    serverError: String? = null,
    onClearServerError: () -> Unit = {},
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
    var contactPersonError by rememberSaveable { mutableStateOf("") }
    var usernameError by rememberSaveable { mutableStateOf("") }
    var phoneError by rememberSaveable { mutableStateOf("") }
    var emailError by rememberSaveable { mutableStateOf("") }

    val isEdit = supplier != null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            SupplierScreenTitle(
                title = if (isEdit) "Edit supplier" else "Add supplier",
                caption = if (isEdit) {
                    "Update the supplier information."
                } else {
                    "Complete the details below. An invitation will be sent to the representative's email."
                },
                back = { if (!isSaving) back() },
                enabled = !isSaving
            )
        }

        if (!serverError.isNullOrBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFFFF1F2),
                    border = BorderStroke(1.dp, RedBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = serverError,
                        color = Red,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        item {
            SupplierField(
                value = name,
                onChange = {
                    name = it
                    nameError = ""
                    if (serverError != null) onClearServerError()
                },
                label = "Supplier company name *",
                isError = nameError.isNotEmpty(),
                errorMessage = nameError,
                enabled = !isSaving
            )
        }

        item {
            SupplierField(
                value = contactPerson,
                onChange = {
                    contactPerson = it
                    contactPersonError = ""
                    if (serverError != null) onClearServerError()
                },
                label = "Contact person",
                isError = contactPersonError.isNotEmpty(),
                errorMessage = contactPersonError,
                enabled = !isSaving
            )
        }

        if (!isEdit) {
            item {
                SupplierField(
                    value = username,
                    onChange = {
                        username = it
                        usernameError = ""
                        if (serverError != null) onClearServerError()
                    },
                    label = "Account username * (for supplier login)",
                    isError = usernameError.isNotEmpty(),
                    errorMessage = usernameError,
                    enabled = !isSaving
                )
            }
        }

        item {
            SupplierField(
                value = phone,
                onChange = {
                    phone = it
                    phoneError = ""
                    if (serverError != null) onClearServerError()
                },
                label = "Phone number * (e.g. 012-3456789 or 03-88881234)",
                keyboard = KeyboardType.Phone,
                isError = phoneError.isNotEmpty(),
                errorMessage = phoneError,
                enabled = !isSaving
            )
        }

        item {
            SupplierField(
                value = email,
                onChange = {
                    email = it
                    emailError = ""
                    if (serverError != null) onClearServerError()
                },
                label = if (isEdit) {
                    "Email address * (syncs portal login email)"
                } else {
                    "Representative email * (invitation will be sent)"
                },
                keyboard = KeyboardType.Email,
                isError = emailError.isNotEmpty(),
                errorMessage = emailError,
                enabled = !isSaving
            )
        }

        item {
            SupplierField(
                value = address,
                onChange = {
                    address = it
                    if (serverError != null) onClearServerError()
                },
                label = "Address",
                singleLine = false,
                minLines = 3,
                enabled = !isSaving
            )
        }

        item {
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                label = when {
                    isSaving && !isEdit -> "Sending Invitation…"
                    isSaving -> "Updating…"
                    isEdit -> "Update"
                    else -> "Save & Invite"
                },
                enabled = !isSaving,
                loading = isSaving,
                onClick = {
                    if (isSaving) return@PrimaryButton
                    var isValid = true

                    val trimmedName = name.trim()
                    if (trimmedName.isBlank()) {
                        nameError = "Supplier company name is required"
                        isValid = false
                    } else if (trimmedName.length > 100) {
                        nameError = "Company name must be 100 characters or fewer"
                        isValid = false
                    }

                    val trimmedContact = contactPerson.trim()
                    if (trimmedContact.length > 100) {
                        contactPersonError = "Contact person must be 100 characters or fewer"
                        isValid = false
                    }

                    val trimmedUsername = username.trim()
                    if (!isEdit) {
                        if (trimmedUsername.isBlank()) {
                            usernameError = "Username is required"
                            isValid = false
                        } else if (!SupplierUsernameRegex.matches(trimmedUsername)) {
                            usernameError = "Username must be 3–40 characters (letters, numbers, ., _, -)"
                            isValid = false
                        }
                    }

                    val trimmedPhone = phone.trim()
                    val digits = trimmedPhone.filter { it.isDigit() }
                    if (trimmedPhone.isBlank()) {
                        phoneError = "Phone number is required"
                        isValid = false
                    } else if (
                        trimmedPhone.length > 20 ||
                        !SupplierPhoneCharsRegex.matches(trimmedPhone) ||
                        digits.length !in 7..15
                    ) {
                        phoneError = "Enter a valid phone number (7–15 digits, e.g. 012-3456789 or 03-88881234)"
                        isValid = false
                    }

                    val trimmedEmail = email.trim()
                    if (trimmedEmail.isBlank()) {
                        emailError = "Email address is required"
                        isValid = false
                    } else if (trimmedEmail.length > 100 || !Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches()) {
                        emailError = "Please enter a valid email address (e.g. name@example.com)"
                        isValid = false
                    }

                    if (isValid) {
                        save(
                            trimmedName,
                            trimmedContact,
                            trimmedPhone,
                            trimmedEmail,
                            address.trim(),
                            trimmedUsername
                        )
                    }
                }
            )
        }

        if (isEdit && delete != null) {
            item {
                OutlinedDeleteButton(
                    label = "Delete",
                    enabled = !isSaving,
                    onClick = { if (!isSaving) delete() }
                )
            }
        }

        item {
            TextButton(
                onClick = { if (!isSaving) back() },
                enabled = !isSaving,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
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
