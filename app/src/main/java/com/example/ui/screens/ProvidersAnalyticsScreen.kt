package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.LaunchedEffect
import com.example.data.llm.FetchedModelInfo
import com.example.data.local.ProviderConfigEntity
import com.example.data.local.ProviderType
import com.example.data.local.RoutingStrategy
import com.example.data.local.UsageLogEntity
import com.example.ui.components.DataChartCard
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CyanAgent
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RoseError
import com.example.ui.theme.TerracottaPrimary
import com.example.ui.theme.VioletPlan
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersAnalyticsScreen(
    providers: List<ProviderConfigEntity>,
    usageLogs: List<UsageLogEntity>,
    testingProviderIds: Set<String>,
    multiKeyFailover: Boolean,
    routingStrategy: RoutingStrategy,
    freeModelMode: Boolean,
    fetchedModelsByType: Map<String, List<FetchedModelInfo>>,
    isFetchingModels: Boolean,
    modelFetchError: String?,
    onToggleFreeModelMode: (Boolean) -> Unit,
    onFetchModels: (ProviderType, String, String, ((FetchedModelInfo) -> Unit)?) -> Unit,
    onToggleFailover: (Boolean) -> Unit,
    onSelectRoutingStrategy: (RoutingStrategy) -> Unit,
    onSaveProvider: (ProviderConfigEntity) -> Unit,
    onSaveMultipleKeys: (ProviderConfigEntity, List<String>) -> Unit,
    onToggleProviderEnabled: (ProviderConfigEntity) -> Unit,
    onDeleteProvider: (ProviderConfigEntity) -> Unit,
    onTestProvider: (ProviderConfigEntity) -> Unit,
    onClearUsageLogs: () -> Unit
) {
    var editingProvider by remember { mutableStateOf<ProviderConfigEntity?>(null) }
    var addMoreTemplate by remember { mutableStateOf<ProviderConfigEntity?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }

    val groupedProviders = remember(providers) {
        providers
            .groupBy { it.providerType }
            .entries
            .sortedBy { (_, list) -> list.minOfOrNull { it.priorityOrder } ?: Int.MAX_VALUE }
    }

    val totalTokens = remember(usageLogs) { usageLogs.sumOf { (it.inputTokens + it.outputTokens).toLong() } }
    val totalInputTokens = remember(usageLogs) { usageLogs.sumOf { it.inputTokens.toLong() } }
    val totalOutputTokens = remember(usageLogs) { usageLogs.sumOf { it.outputTokens.toLong() } }
    val totalCost = remember(usageLogs) { usageLogs.sumOf { it.estimatedCostUsd } }
    val successLogs = remember(usageLogs) { usageLogs.filter { it.success } }
    val avgLatency = remember(successLogs) {
        if (successLogs.isEmpty()) 0L else successLogs.map { it.latencyMs }.average().toLong()
    }
    val failoverCount = remember(usageLogs) { usageLogs.count { it.wasFailover } }

    // Group tokens by provider label for chart
    val chartBreakdown = remember(usageLogs) {
        usageLogs.groupBy { it.providerLabel }
            .mapValues { (_, logs) -> logs.sumOf { (it.inputTokens + it.outputTokens).toDouble() } }
            .entries
            .sortedByDescending { it.value }
            .take(6)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingProvider = null
                    addMoreTemplate = null
                    showAddSheet = true
                },
                containerColor = TerracottaPrimary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_provider_fab")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add API Key or AirLLM")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "API Keys, Pooling & Usage",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "Combine multiple cloud API keys and local AirLLM endpoints for higher token quotas and live analytics.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 2x2 KPI Analytics Grid
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KpiMetricCard(
                            label = "TOTAL TOKENS",
                            value = formatTokens(totalTokens),
                            sub = "${formatTokens(totalInputTokens)} in · ${formatTokens(totalOutputTokens)} out",
                            accent = CyanAgent,
                            modifier = Modifier.weight(1f)
                        )
                        KpiMetricCard(
                            label = "EST. API COST",
                            value = "$${"%.4f".format(totalCost)}",
                            sub = "AirLLM local = $0.00",
                            accent = TerracottaPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KpiMetricCard(
                            label = "REQUESTS",
                            value = "${usageLogs.size}",
                            sub = "$failoverCount auto-failovers",
                            accent = VioletPlan,
                            modifier = Modifier.weight(1f)
                        )
                        KpiMetricCard(
                            label = "AVG LATENCY",
                            value = "${avgLatency}ms",
                            sub = "${providers.count { it.isEnabled }} active keys",
                            accent = EmeraldSuccess,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Token Consumption Chart
            if (chartBreakdown.isNotEmpty()) {
                item {
                    DataChartCard(
                        title = "Token Usage by Provider / Key",
                        chartType = "bar",
                        labels = chartBreakdown.map { it.key.take(10) },
                        values = chartBreakdown.map { it.value },
                        unit = "tokens"
                    )
                }
            }

            // Free Model Mode Banner Card
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (freeModelMode) EmeraldSuccess.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, if (freeModelMode) EmeraldSuccess else MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = if (freeModelMode) EmeraldSuccess else TerracottaPrimary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Free Model Mode", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Auto-fetch live models and pick the best free coding model per provider.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = freeModelMode, onCheckedChange = onToggleFreeModelMode)
                    }
                }
            }

            // Multi-Key Pooling & 2-Tier Auto-Routing Pool Card
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SwapHoriz,
                                contentDescription = null,
                                tint = CyanAgent
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-Routing & Key Failover", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Switch keys or providers automatically when rate limits (429) or quotas run out.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = multiKeyFailover, onCheckedChange = onToggleFailover)
                        }

                        if (multiKeyFailover) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = "ROUTING STRATEGY",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            RoutingStrategy.entries.forEach { strategy ->
                                val selected = strategy == routingStrategy
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) TerracottaPrimary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onSelectRoutingStrategy(strategy) }
                                        .testTag("routing_strategy_${strategy.name}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (selected) Icons.Outlined.RadioButtonChecked
                                            else Icons.Outlined.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (selected) TerracottaPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = strategy.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = strategy.desc,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Configured Providers & Keys Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "PROVIDERS & KEYS (${providers.size} TOTAL)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        editingProvider = null
                        addMoreTemplate = null
                        showAddSheet = true
                    }) {
                        Text("+ New Provider / Keys")
                    }
                }
            }

            groupedProviders.forEach { (typeName, keysInProvider) ->
                val displayProviderName = runCatching { ProviderType.valueOf(typeName).displayName }
                    .getOrDefault(typeName)
                val sortedKeys = keysInProvider.sortedWith(
                    compareBy<ProviderConfigEntity> { it.keySlotIndex }.thenBy { it.createdAt }
                )
                val templateForMore = sortedKeys.first()

                item(key = "group_header_$typeName") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayProviderName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${sortedKeys.size} key(s) configured · ${sortedKeys.count { it.isEnabled }} active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CyanAgent
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    editingProvider = null
                                    addMoreTemplate = templateForMore
                                    showAddSheet = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add Keys", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                items(sortedKeys, key = { it.id }) { provider ->
                    ProviderKeyCard(
                        provider = provider,
                        isTesting = provider.id in testingProviderIds,
                        onToggleEnabled = { onToggleProviderEnabled(provider) },
                        onTest = { onTestProvider(provider) },
                        onEdit = {
                            editingProvider = provider
                            addMoreTemplate = null
                            showAddSheet = true
                        },
                        onDelete = { onDeleteProvider(provider) }
                    )
                }
            }

            // Recent Usage Logs
            if (usageLogs.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "RECENT API USAGE LOGS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onClearUsageLogs) {
                            Text("Clear Logs", color = RoseError)
                        }
                    }
                }
                items(usageLogs.take(25), key = { it.id }) { log ->
                    UsageLogRowCard(log)
                }
            }

            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (showAddSheet) {
        ProviderEditorSheet(
            initial = editingProvider,
            prefillTemplate = addMoreTemplate,
            nextPriority = providers.size,
            freeModelMode = freeModelMode,
            fetchedModelsByType = fetchedModelsByType,
            isFetchingModels = isFetchingModels,
            modelFetchError = modelFetchError,
            onFetchModels = onFetchModels,
            onSaveSingle = { saved ->
                onSaveProvider(saved)
                showAddSheet = false
            },
            onSaveMultiple = { template, rawKeys ->
                onSaveMultipleKeys(template, rawKeys)
                showAddSheet = false
            },
            onSwitchToAddMore = { template ->
                editingProvider = null
                addMoreTemplate = template
            },
            onDismiss = { showAddSheet = false }
        )
    }
}

@Composable
private fun KpiMetricCard(
    label: String,
    value: String,
    sub: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = accent,
                maxLines = 1
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ProviderKeyCard(
    provider: ProviderConfigEntity,
    isTesting: Boolean,
    onToggleEnabled: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val statusColor = when (provider.lastStatus) {
        "OK" -> EmeraldSuccess
        "RATE_LIMITED" -> AmberWarn
        "ERROR" -> RoseError
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val quotaProgress = if (provider.dailyTokenCap > 0L) {
        (provider.tokensUsedToday.toFloat() / provider.dailyTokenCap.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val maskedKey = when {
        provider.apiKey.isBlank() -> "No key (Local/AirLLM)"
        provider.apiKey.length <= 8 -> "••••••••"
        else -> "${provider.apiKey.take(5)}•••${provider.apiKey.takeLast(4)}"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (provider.isEnabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Key,
                    contentDescription = null,
                    tint = if (provider.isEnabled) TerracottaPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = provider.label,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = TerracottaPrimary.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = "Key #${provider.keySlotIndex}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TerracottaPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "${provider.providerType} · ${provider.modelId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanAgent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(checked = provider.isEnabled, onCheckedChange = { onToggleEnabled() })
            }

            val cooldownSecs = ((provider.cooldownUntil - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = maskedKey,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (cooldownSecs > 0L) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AmberWarn.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = "Cooldown ${cooldownSecs}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberWarn,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = if (provider.lastLatencyMs > 0) "${provider.lastStatus} · ${provider.lastLatencyMs}ms" else provider.lastStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (provider.dailyTokenCap > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Quota: ${formatTokens(provider.tokensUsedToday)} / ${formatTokens(provider.dailyTokenCap)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${provider.totalRequests} reqs · P${provider.priorityOrder + 1} · Key #${provider.keySlotIndex}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LinearProgressIndicator(
                        progress = { quotaProgress },
                        color = if (quotaProgress > 0.85f) RoseError else TerracottaPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }
            }

            if (provider.lastError.isNotBlank()) {
                Text(
                    text = provider.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = RoseError,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onTest,
                    enabled = !isTesting,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.NetworkCheck, contentDescription = null, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(if (isTesting) "Testing..." else "Test")
                }
                OutlinedButton(
                    onClick = onEdit,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Edit")
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete provider", tint = RoseError)
                }
            }
        }
    }
}

@Composable
private fun UsageLogRowCard(log: UsageLogEntity) {
    val timeStr = remember(log.timestamp) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.timestamp))
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (log.success) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = if (log.success) EmeraldSuccess else RoseError,
                modifier = Modifier.size(16.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${log.providerLabel} (${log.keyHint})${if (log.wasFailover) " · FAILOVER" else ""}",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (log.success) {
                        "$timeStr · ${log.modelId} · ${log.inputTokens}+${log.outputTokens} tok"
                    } else {
                        "$timeStr · ${log.errorMessage}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (log.success) MaterialTheme.colorScheme.onSurfaceVariant else RoseError,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "$${"%.4f".format(log.estimatedCostUsd)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TerracottaPrimary
                )
                Text(
                    text = "${log.latencyMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderEditorSheet(
    initial: ProviderConfigEntity?,
    prefillTemplate: ProviderConfigEntity?,
    nextPriority: Int,
    freeModelMode: Boolean,
    fetchedModelsByType: Map<String, List<FetchedModelInfo>>,
    isFetchingModels: Boolean,
    modelFetchError: String?,
    onFetchModels: (ProviderType, String, String, ((FetchedModelInfo) -> Unit)?) -> Unit,
    onSaveSingle: (ProviderConfigEntity) -> Unit,
    onSaveMultiple: (ProviderConfigEntity, List<String>) -> Unit,
    onSwitchToAddMore: (ProviderConfigEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val seed = initial ?: prefillTemplate
    var selectedType by remember(initial?.id, prefillTemplate?.id) {
        mutableStateOf(
            seed?.let { runCatching { ProviderType.valueOf(it.providerType) }.getOrNull() }
                ?: ProviderType.ANTHROPIC
        )
    }
    var label by remember(initial?.id, prefillTemplate?.id) {
        mutableStateOf(
            initial?.label
                ?: prefillTemplate?.label?.substringBefore(" #")?.trim()
                ?: selectedType.displayName
        )
    }
    var baseUrl by remember(initial?.id, prefillTemplate?.id) {
        mutableStateOf(seed?.baseUrl ?: selectedType.defaultBaseUrl)
    }
    var modelId by remember(initial?.id, prefillTemplate?.id) {
        mutableStateOf(seed?.modelId ?: selectedType.defaultModel)
    }
    var singleApiKey by remember(initial?.id) { mutableStateOf(initial?.apiKey ?: "") }
    val multiKeyInputs = remember(initial?.id, prefillTemplate?.id) {
        mutableStateListOf("")
    }
    var dailyCapText by remember(initial?.id, prefillTemplate?.id) {
        mutableStateOf((seed?.dailyTokenCap ?: 1_000_000L).toString())
    }
    var priorityText by remember(initial?.id, prefillTemplate?.id) {
        mutableStateOf(((seed?.priorityOrder ?: nextPriority) + 1).toString())
    }
    var keySlotText by remember(initial?.id) {
        mutableStateOf((initial?.keySlotIndex ?: 1).toString())
    }
    var showSecret by remember { mutableStateOf(false) }
    var showFreeOnlyFilter by remember { mutableStateOf(freeModelMode) }
    var selectedPromptPrice by remember(initial?.id) { mutableStateOf<Double?>(initial?.inputPricePer1M) }
    var selectedCompletionPrice by remember(initial?.id) { mutableStateOf<Double?>(initial?.outputPricePer1M) }

    val parsedMultiKeys = multiKeyInputs
        .flatMap { it.split(Regex("[\\n,;]+")) }
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()

    val effectiveKeyForFetch = if (initial != null) singleApiKey.trim() else parsedMultiKeys.firstOrNull().orEmpty()
    val liveModels = fetchedModelsByType[selectedType.name].orEmpty()

    LaunchedEffect(selectedType, baseUrl, effectiveKeyForFetch) {
        val canFetchWithoutKey = !selectedType.requiresApiKey || selectedType == ProviderType.OPENROUTER
        if (canFetchWithoutKey || effectiveKeyForFetch.length >= 10) {
            delay(450)
            onFetchModels(selectedType, baseUrl, effectiveKeyForFetch) { bestFree ->
                if (freeModelMode && initial == null) {
                    modelId = bestFree.id
                    selectedPromptPrice = 0.0
                    selectedCompletionPrice = 0.0
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = when {
                    initial != null -> "Edit Provider Key"
                    prefillTemplate != null -> "Add More Keys to ${selectedType.displayName}"
                    else -> "Add Provider & Unlimited Keys"
                },
                style = MaterialTheme.typography.titleLarge
            )

            // Provider Type Preset Chips
            Text("PROVIDER PRESET", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ProviderType.entries.forEach { type ->
                    val active = type == selectedType
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, if (active) TerracottaPrimary else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                selectedType = type
                                if (seed == null) {
                                    label = type.displayName
                                    baseUrl = type.defaultBaseUrl
                                    modelId = type.defaultModel
                                }
                            }
                    ) {
                        Text(
                            text = type.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) TerracottaPrimary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Provider / Key Label (e.g. Gemini Pool, AirLLM)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (initial != null) {
                OutlinedTextField(
                    value = singleApiKey,
                    onValueChange = { singleApiKey = it },
                    label = {
                        Text(if (selectedType.requiresApiKey) "API Key" else "API Key (optional for AirLLM/Local)")
                    },
                    visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showSecret = !showSecret }) {
                            Text(if (showSecret) "Hide" else "Show")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_api_key_input")
                )

                OutlinedButton(
                    onClick = { onSwitchToAddMore(initial) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add More Keys to ${selectedType.displayName}")
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "API KEYS (${parsedMultiKeys.size} READY)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Add as many keys as you want (tap + or paste separated by newline / comma)",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanAgent
                            )
                        }
                        TextButton(onClick = { showSecret = !showSecret }) {
                            Text(if (showSecret) "Hide" else "Show")
                        }
                    }

                    multiKeyInputs.forEachIndexed { idx, value ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = value,
                                onValueChange = { newText ->
                                    if (newText.contains('\n') || newText.contains(',')) {
                                        val split = newText.split(Regex("[\\n,;]+"))
                                            .map { it.trim() }
                                            .filter { it.isNotBlank() }
                                        if (split.isNotEmpty()) {
                                            multiKeyInputs[idx] = split.first()
                                            split.drop(1).forEach { extra -> multiKeyInputs.add(extra) }
                                        }
                                    } else {
                                        multiKeyInputs[idx] = newText
                                    }
                                },
                                label = {
                                    Text(
                                        if (selectedType.requiresApiKey) "Key Slot #${idx + 1}"
                                        else "Key / Token #${idx + 1} (optional for local)"
                                    )
                                },
                                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (idx == 0) Modifier.testTag("provider_api_key_input") else Modifier)
                            )
                            if (multiKeyInputs.size > 1) {
                                IconButton(onClick = { multiKeyInputs.removeAt(idx) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Remove key slot",
                                        tint = RoseError
                                    )
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { multiKeyInputs.add("") },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("add_another_key_slot_button")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Another Key Slot (${multiKeyInputs.size + 1})")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("Model ID") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        onFetchModels(selectedType, baseUrl, effectiveKeyForFetch) { bestFree ->
                            if (freeModelMode) {
                                modelId = bestFree.id
                                selectedPromptPrice = 0.0
                                selectedCompletionPrice = 0.0
                            }
                        }
                    },
                    enabled = !isFetchingModels,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp)
                ) {
                    if (isFetchingModels) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Fetch models from API", modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text("Fetch", style = MaterialTheme.typography.labelMedium)
                }
            }

            // Live API Models + Free Filter + Fallback Suggested Chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (liveModels.isNotEmpty()) "${liveModels.size} live API models" else "Suggested models",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (liveModels.isNotEmpty()) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (liveModels.any { it.isFree }) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (showFreeOnlyFilter) EmeraldSuccess.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, if (showFreeOnlyFilter) EmeraldSuccess else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showFreeOnlyFilter = !showFreeOnlyFilter }
                    ) {
                        Text(
                            text = if (showFreeOnlyFilter) "Free Only ✓" else "Show Free Only",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (showFreeOnlyFilter) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (!modelFetchError.isNullOrBlank() && liveModels.isEmpty()) {
                Text(
                    text = modelFetchError,
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberWarn
                )
            }

            val displayModels = remember(liveModels, showFreeOnlyFilter, selectedType) {
                val filtered = if (showFreeOnlyFilter) liveModels.filter { it.isFree }.ifEmpty { liveModels } else liveModels
                filtered.take(40)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (displayModels.isNotEmpty()) {
                    displayModels.forEach { m ->
                        val active = m.id == modelId
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (active) TerracottaPrimary else if (m.isFree) EmeraldSuccess.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    modelId = m.id
                                    selectedPromptPrice = if (m.isFree) 0.0 else m.promptPricePer1M
                                    selectedCompletionPrice = if (m.isFree) 0.0 else m.completionPricePer1M
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = m.id.substringAfterLast('/'),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (active) TerracottaPrimary else CyanAgent
                                )
                                if (m.isFree) {
                                    Text(
                                        text = "FREE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EmeraldSuccess
                                    )
                                }
                            }
                        }
                    }
                } else {
                    selectedType.suggestedModels.forEach { m ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.clickable { modelId = m }
                        ) {
                            Text(
                                text = m,
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanAgent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("Endpoint Base URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = dailyCapText,
                    onValueChange = { dailyCapText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Daily Token Cap") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = priorityText,
                    onValueChange = { priorityText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Priority (1=first)") },
                    singleLine = true,
                    modifier = Modifier.weight(0.75f)
                )
                if (initial != null) {
                    OutlinedTextField(
                        value = keySlotText,
                        onValueChange = { keySlotText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Key #") },
                        singleLine = true,
                        modifier = Modifier.weight(0.55f)
                    )
                }
            }

            Button(
                onClick = {
                    val template = (initial ?: ProviderConfigEntity(
                        label = label,
                        providerType = selectedType.name,
                        baseUrl = baseUrl,
                        modelId = modelId,
                        apiKey = singleApiKey,
                        inputPricePer1M = selectedPromptPrice ?: selectedType.defaultInputPricePer1M,
                        outputPricePer1M = selectedCompletionPrice ?: selectedType.defaultOutputPricePer1M
                    )).copy(
                        label = label.ifBlank { selectedType.displayName },
                        providerType = selectedType.name,
                        baseUrl = baseUrl.trim().ifBlank { selectedType.defaultBaseUrl },
                        modelId = modelId.trim().ifBlank { selectedType.defaultModel },
                        apiKey = singleApiKey.trim(),
                        isEnabled = true,
                        inputPricePer1M = selectedPromptPrice ?: initial?.inputPricePer1M ?: selectedType.defaultInputPricePer1M,
                        outputPricePer1M = selectedCompletionPrice ?: initial?.outputPricePer1M ?: selectedType.defaultOutputPricePer1M,
                        dailyTokenCap = dailyCapText.toLongOrNull() ?: 1_000_000L,
                        priorityOrder = ((priorityText.toIntOrNull() ?: 1) - 1).coerceAtLeast(0),
                        keySlotIndex = (keySlotText.toIntOrNull() ?: 1).coerceAtLeast(1)
                    )
                    if (initial != null) {
                        onSaveSingle(template)
                    } else {
                        onSaveMultiple(template, parsedMultiKeys)
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("save_provider_button")
            ) {
                val saveLabel = when {
                    initial != null -> "Save Changes"
                    parsedMultiKeys.size > 1 -> "Save ${parsedMultiKeys.size} Keys to ${selectedType.displayName}"
                    parsedMultiKeys.size == 1 -> "Save Key to ${selectedType.displayName}"
                    else -> "Save & Enable in Auto-Routing Pool"
                }
                Text(saveLabel)
            }
        }
    }
}

private fun formatTokens(count: Long): String {
    return when {
        count >= 1_000_000L -> "%.2fM".format(count / 1_000_000.0)
        count >= 1_000L -> "%.1fK".format(count / 1_000.0)
        else -> count.toString()
    }
}
