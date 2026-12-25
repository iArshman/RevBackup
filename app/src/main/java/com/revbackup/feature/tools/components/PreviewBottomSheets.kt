package com.revbackup.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.tabular


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessagePreviewBottomSheet(
    messages: List<MessagePreviewItem>,
    isLoading: Boolean,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isExpressive = LocalIsM3Expressive.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = if (isExpressive) ({ M3ExpressiveSheetDragHandle() }) else ({ BottomSheetDefaults.DragHandle() })
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Recent SMS & MMS (${messages.size})",
                style = (if (isExpressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.titleLarge).copy(fontWeight = FontWeight.Bold)
            )
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isExpressive) {
                            M3ExpressiveLoadingIndicator(contained = true, size = 52.dp)
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }
                messages.isEmpty() -> {
                    EmptyVaultState(
                        icon = Icons.Rounded.Sms,
                        title = "No messages loaded",
                        subtitle = "Grant SMS permission when prompted to preview texts before backing up."
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(messages, key = { "${it.dateMs}:${it.address}:${it.body.hashCode()}" }) { msg ->
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = cs.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = msg.address,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        StatusPill(
                                            text = if (msg.isSent) "Sent" else "Received",
                                            color = if (!msg.isSent) cs.onPrimaryContainer else cs.onSecondaryContainer,
                                            containerColor = if (!msg.isSent) cs.primaryContainer else cs.secondaryContainer
                                        )
                                    }
                                    Text(
                                        text = msg.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = formatFriendlyTimestamp(msg.dateMs.toString()),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant.copy(alpha = 0.92f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Button(
                onClick = onDismiss,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Close", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallLogPreviewBottomSheet(
    calls: List<CallLogPreviewItem>,
    isLoading: Boolean,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = if (isExpressive) ({ M3ExpressiveSheetDragHandle() }) else ({ BottomSheetDefaults.DragHandle() })
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Recent Call Logs (${calls.size})",
                style = (if (isExpressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.titleLarge).copy(fontWeight = FontWeight.Bold)
            )
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isExpressive) {
                            M3ExpressiveLoadingIndicator(contained = true, size = 52.dp)
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }
                calls.isEmpty() -> {
                    EmptyVaultState(
                        icon = Icons.Rounded.Call,
                        title = "No call history loaded",
                        subtitle = "Grant Call Log permission when prompted to preview call entries."
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(calls, key = { "${it.dateMs}:${it.number}:${it.type}" }) { call ->
                            val (typeLabel, iconVec, tint) = when (call.type) {
                                1 -> Triple("Incoming", Icons.AutoMirrored.Rounded.CallReceived, vault.verified)
                                2 -> Triple("Outgoing", Icons.AutoMirrored.Rounded.CallMade, cs.primary)
                                3 -> Triple("Missed", Icons.AutoMirrored.Rounded.CallMissed, vault.danger)
                                else -> Triple("Call", Icons.Rounded.Call, cs.onSurfaceVariant)
                            }
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = cs.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(tint.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(iconVec, contentDescription = typeLabel, tint = tint, modifier = Modifier.size(20.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = call.cachedName.ifBlank { call.number },
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${call.number} · $typeLabel · ${call.durationSec}s · ${formatFriendlyTimestamp(call.dateMs.toString())}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Button(
                onClick = onDismiss,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Close", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiNetworksModalSheet(
    networks: List<WifiNetworkEntry>,
    isLoading: Boolean,
    isRooted: Boolean,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isExpressive = LocalIsM3Expressive.current
    val clipboard = LocalClipboardManager.current
    var revealedSsids by remember { mutableStateOf(emptySet<String>()) }
    var copiedSsid by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = if (isExpressive) ({ M3ExpressiveSheetDragHandle() }) else ({ BottomSheetDefaults.DragHandle() })
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Saved Wi-Fi Networks (${networks.size})",
                style = (if (isExpressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.titleLarge).copy(fontWeight = FontWeight.Bold)
            )
            if (copiedSsid != null) {
                Text(
                    text = "Password for '$copiedSsid' copied to clipboard",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary
                )
            }
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isExpressive) {
                            M3ExpressiveLoadingIndicator(contained = true, size = 52.dp)
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }
                !isRooted -> {
                    EmptyVaultState(
                        icon = Icons.Rounded.WifiLock,
                        title = "Root access required",
                        subtitle = "Android restricts reading saved Wi-Fi passwords unless root access is enabled."
                    )
                }
                networks.isEmpty() -> {
                    EmptyVaultState(
                        icon = Icons.Rounded.WifiOff,
                        title = "No saved Wi-Fi configs found",
                        subtitle = "No networks found in WifiConfigStore.xml."
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(networks, key = { "${it.ssid}:${it.security}" }) { net ->
                            val revealed = revealedSsids.contains(net.ssid)
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = cs.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(cs.primaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (net.preSharedKey.isBlank()) Icons.Rounded.Wifi else Icons.Rounded.WifiLock,
                                            contentDescription = null,
                                            tint = cs.onPrimaryContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = net.ssid,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            StatusPill(
                                                text = net.security.ifBlank { "WPA" },
                                                color = cs.onSecondaryContainer,
                                                containerColor = cs.secondaryContainer
                                            )
                                        }
                                        val passText = when {
                                            net.isEnterprise && net.preSharedKey.isBlank() ->
                                                "Enterprise EAP${if (net.identity.isNotBlank()) " · ${net.identity}" else ""}"
                                            net.preSharedKey.isBlank() -> "Open network / no PSK"
                                            revealed -> net.preSharedKey
                                            else -> "•".repeat(net.preSharedKey.length.coerceIn(6, 14))
                                        }
                                        Text(
                                            text = passText,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = MonoFontFamily,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.clickable(enabled = net.preSharedKey.isNotBlank()) {
                                                revealedSsids = if (revealed) revealedSsids - net.ssid else revealedSsids + net.ssid
                                            }
                                        )
                                        if (net.isEnterprise) {
                                            val meta = buildList {
                                                if (net.phase2Method.isNotBlank()) add("Phase2: ${net.phase2Method}")
                                                if (net.domainSuffixMatch.isNotBlank()) add("Domain: ${net.domainSuffixMatch}")
                                                if (net.caCertAlias.isNotBlank()) add("CA: ${net.caCertAlias}")
                                            }
                                            if (meta.isNotEmpty()) {
                                                Text(
                                                    text = meta.joinToString(" · "),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    if (net.preSharedKey.isNotBlank()) {
                                        IconButton(
                                            onClick = {
                                                revealedSsids = if (revealed) revealedSsids - net.ssid else revealedSsids + net.ssid
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = if (revealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = if (revealed) "Hide password" else "Show password",
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(net.preSharedKey))
                                                copiedSsid = net.ssid
                                            },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy Wi-Fi password",
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Button(
                onClick = onDismiss,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Close", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
