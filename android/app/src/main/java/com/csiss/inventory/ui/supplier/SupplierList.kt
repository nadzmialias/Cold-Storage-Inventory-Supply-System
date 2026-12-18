package com.csiss.inventory.ui.supplier

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.csiss.inventory.ui.components.SummaryStat
import com.csiss.inventory.ui.components.SummaryStatsCard

@Composable
internal fun SupplierList(
    suppliers: List<Supplier>,
    search: String,
    onSearch: (String) -> Unit,
    onAdd: (() -> Unit)?,
    onSelect: (Long) -> Unit,
    isRefreshing: Boolean,
    hasLoadedData: Boolean
) {
    val filtered = if (search.isBlank()) {
        suppliers
    } else {
        val query = search.trim().lowercase()
        suppliers.filter { s ->
            s.name.lowercase().contains(query) ||
                s.contactPerson.lowercase().contains(query) ||
                s.phone.lowercase().contains(query) ||
                s.email.lowercase().contains(query)
        }
    }

    val totalCount = suppliers.size
    val activeCount = suppliers.count { it.isActive }
    val inactiveCount = totalCount - activeCount

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp,
            bottom = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "SUPPLIER CATALOGUE",
                        color = Color(0xFF506583),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Supplier",
                        color = Ink,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        item {
            SummaryStatsCard(
                stats = listOf(
                    SummaryStat("TOTAL SUPPLIERS", totalCount.toString()),
                    SummaryStat("ACTIVE", activeCount.toString(), Color(0xFF9BE8CA)),
                    SummaryStat(
                        "INACTIVE",
                        inactiveCount.toString(),
                        if (inactiveCount > 0) Color(0xFFFFB7C5) else Color.White
                    )
                ),
                showPlaceholders = !hasLoadedData
            )
        }

        item {
            SupplierField(
                value = search,
                onChange = onSearch,
                label = "Search supplier..."
            )
        }

        if (onAdd != null) {
            item {
                PrimaryButton(
                    label = "+ Add New Supplier",
                    onClick = onAdd
                )
            }
        }

        item {
            Text(
                text = "Suppliers (${filtered.size})",
                color = Ink,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        if (filtered.isEmpty() && !isRefreshing && hasLoadedData) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = White,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (search.isNotBlank()) {
                            "No suppliers match \"${search.trim()}\""
                        } else {
                            "No suppliers found"
                        },
                        color = Muted,
                        modifier = Modifier.padding(24.dp),
                        fontSize = 13.sp
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { supplier ->
            SupplierCard(
                supplier = supplier,
                onClick = { onSelect(supplier.id) }
            )
        }
    }
}
