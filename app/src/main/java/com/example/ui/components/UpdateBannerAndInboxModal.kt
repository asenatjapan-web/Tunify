package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppReleaseInfo
import com.example.model.AppUpdateCheckState
import com.example.model.BroadcastNotification
import com.example.model.BroadcastPriority
import com.example.model.LocalPushAlert
import com.example.update.AppUpdateManager
import com.example.util.AppLanguage
import com.example.util.LocalAppLanguage
import com.example.util.rememberSocialUpdateCopy
import com.example.ui.theme.tabularNums
import java.text.DateFormat
import java.util.Date

@Composable
fun InAppUpdateBanner(
    release: AppReleaseInfo,
    isDownloading: Boolean = false,
    downloadProgress: Float = 0f,
    hasDownloadedApk: Boolean = false,
    downloadError: String? = null,
    onUpdateNow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val isAr = language == AppLanguage.ARABIC
    val changelog = remember(release, isAr) {
        if (isAr) release.changelogAr.ifBlank { release.changelogEn }
        else release.changelogEn.ifBlank { release.changelogAr }
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("in_app_update_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f)
                        )
                    )
                )
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = copy.updateBannerTitle(release.latestVersion),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = changelog.ifBlank { copy.updateBannerSubtitle },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!release.forceUpdate) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("dismiss_update_banner_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = copy.updateDismissDesc,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (isDownloading) {
                LinearProgressIndicator(
                    progress = { downloadProgress.coerceIn(0.02f, 1f) },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.White.copy(alpha = 0.14f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (!downloadError.isNullOrBlank()) {
                Text(
                    text = downloadError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            val pct = (downloadProgress * 100f).toInt().coerceIn(0, 100)
            Button(
                onClick = onUpdateNow,
                enabled = !isDownloading,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("banner_update_now_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.SystemUpdate,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = when {
                        isDownloading -> copy.updateDownloadingProgress(pct)
                        hasDownloadedApk -> copy.updateInstallNowBtn
                        else -> copy.updateNowBtn
                    },
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun InAppBroadcastBanner(
    broadcast: BroadcastNotification,
    onViewInbox: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val context = LocalContext.current
    val priority = remember(broadcast.priority) { broadcast.resolvedPriority() }
    val bodyText = remember(broadcast) { broadcast.resolvedBody() }

    val accentColor = when (priority) {
        BroadcastPriority.UPDATE -> MaterialTheme.colorScheme.primary
        BroadcastPriority.IMPORTANT -> Color(0xFFF59E0B)
        BroadcastPriority.NORMAL -> MaterialTheme.colorScheme.secondary
    }
    val priorityLabel = when (priority) {
        BroadcastPriority.UPDATE -> copy.priorityUpdate
        BroadcastPriority.IMPORTANT -> copy.priorityImportant
        BroadcastPriority.NORMAL -> copy.priorityNormal
    }
    val icon = when (priority) {
        BroadcastPriority.UPDATE -> Icons.Default.SystemUpdate
        BroadcastPriority.IMPORTANT -> Icons.Default.PriorityHigh
        BroadcastPriority.NORMAL -> Icons.Default.Campaign
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("in_app_broadcast_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            accentColor.copy(alpha = 0.22f),
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
                        )
                    )
                )
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.22f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = accentColor.copy(alpha = 0.20f)
                        ) {
                            Text(
                                text = priorityLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = accentColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (broadcast.versionTag.isNotBlank()) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "v${broadcast.versionTag.removePrefix("v")}",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = broadcast.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("dismiss_broadcast_banner_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = copy.broadcastDismissBtn,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (bodyText.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.92f),
                    lineHeight = 20.sp,
                    modifier = Modifier.testTag("in_app_broadcast_banner_message")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onViewInbox,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accentColor,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("broadcast_banner_inbox_btn")
                ) {
                    Text(copy.broadcastViewInboxBtn, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (AppUpdateManager.isSafeHttpUrl(broadcast.actionUrl)) {
                    OutlinedButton(
                        onClick = { AppUpdateManager.openExternalUrl(context, broadcast.actionUrl) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Text(copy.notificationsOpenAction, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}

private data class UnifiedInboxEntry(
    val id: String,
    val title: String,
    val body: String,
    val priority: BroadcastPriority,
    val actionUrl: String,
    val versionTag: String,
    val timestampMs: Long,
    val isUnread: Boolean
)

@Composable
fun NotificationsInboxScreen(
    updateState: AppUpdateCheckState,
    broadcasts: List<BroadcastNotification>,
    localPushAlerts: List<LocalPushAlert>,
    readIds: Set<String>,
    unreadCount: Int,
    onMarkRead: (String) -> Unit,
    onMarkAllRead: () -> Unit,
    onUpdateNow: () -> Unit,
    onBack: () -> Unit,
    isAdminUser: Boolean = false,
    onOpenAdminConsole: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val context = LocalContext.current
    val isAr = language == AppLanguage.ARABIC
    val dateFmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    val entries = remember(broadcasts, localPushAlerts, readIds) {
        val fromFirestore = broadcasts.map { bc ->
            UnifiedInboxEntry(
                id = bc.id,
                title = bc.title,
                body = bc.resolvedBody(),
                priority = bc.resolvedPriority(),
                actionUrl = bc.actionUrl,
                versionTag = bc.versionTag,
                timestampMs = bc.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                isUnread = bc.id.isNotBlank() && !readIds.contains(bc.id)
            )
        }
        val firestoreIds = fromFirestore.map { it.id }.toSet()
        val fromFcm = localPushAlerts
            .filterNot { firestoreIds.contains(it.id) }
            .map { push ->
                UnifiedInboxEntry(
                    id = push.id,
                    title = push.title,
                    body = push.body,
                    priority = BroadcastPriority.fromRaw(push.priority),
                    actionUrl = push.actionUrl,
                    versionTag = push.versionTag,
                    timestampMs = push.receivedAtMs,
                    isUnread = !readIds.contains(push.id)
                )
            }
        (fromFirestore + fromFcm).sortedByDescending { it.timestampMs }
    }

    val availableUpdate = updateState.updateAvailable
    val updateEntryId = availableUpdate?.let { "update_${it.latestVersion}" } ?: ""
    val isUpdateUnread = availableUpdate != null && !readIds.contains(updateEntryId)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("notifications_inbox_screen")
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("inbox_back_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = copy.notificationsTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (unreadCount > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary
                        ) {
                            Text(
                                text = copy.notificationsUnreadBadge(unreadCount),
                                style = MaterialTheme.typography.labelSmall.tabularNums().copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = copy.notificationsSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isAdminUser) {
                IconButton(
                    onClick = onOpenAdminConsole,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("inbox_admin_console_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.AdminPanelSettings,
                        contentDescription = copy.adminQuickPanelBtn,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (unreadCount > 0) {
                TextButton(
                    onClick = onMarkAllRead,
                    modifier = Modifier.testTag("inbox_mark_all_read_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.DoneAll,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = copy.notificationsMarkAllRead,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (availableUpdate != null) {
                item(key = "inbox_update_card") {
                    val changelog = if (isAr) {
                        availableUpdate.changelogAr.ifBlank { availableUpdate.changelogEn }
                    } else {
                        availableUpdate.changelogEn.ifBlank { availableUpdate.changelogAr }
                    }
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                        ),
                        border = BorderStroke(
                            width = 1.2.dp,
                            color = if (isUpdateUnread) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onMarkRead(updateEntryId) }
                            .testTag("inbox_update_card")
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SystemUpdate,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(9.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = copy.updateBannerTitle(availableUpdate.latestVersion),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                        color = Color.White
                                    )
                                    Text(
                                        text = copy.updateChangelogLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (isUpdateUnread) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                }
                            }
                            if (changelog.isNotBlank()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = changelog,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.9f),
                                    lineHeight = 20.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            if (updateState.isDownloadingApk) {
                                LinearProgressIndicator(
                                    progress = { updateState.downloadProgress.coerceIn(0.02f, 1f) },
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = Color.White.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            updateState.downloadError?.takeIf { it.isNotBlank() }?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
                            }
                            val pct = (updateState.downloadProgress * 100f).toInt().coerceIn(0, 100)
                            Button(
                                onClick = {
                                    onMarkRead(updateEntryId)
                                    onUpdateNow()
                                },
                                enabled = !updateState.isDownloadingApk,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Text(
                                    text = when {
                                        updateState.isDownloadingApk -> copy.updateDownloadingProgress(pct)
                                        !updateState.downloadedApkPath.isNullOrBlank() -> copy.updateInstallNowBtn
                                        else -> copy.updateNowBtn
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            if (entries.isEmpty() && availableUpdate == null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 36.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(64.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NotificationsNone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = copy.notificationsEmptyTitle,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = copy.notificationsEmptyDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(entries, key = { it.id }) { item ->
                    val badgeColor = when (item.priority) {
                        BroadcastPriority.UPDATE -> MaterialTheme.colorScheme.primary
                        BroadcastPriority.IMPORTANT -> Color(0xFFF59E0B)
                        BroadcastPriority.NORMAL -> MaterialTheme.colorScheme.secondary
                    }
                    val badgeLabel = when (item.priority) {
                        BroadcastPriority.UPDATE -> copy.priorityUpdate
                        BroadcastPriority.IMPORTANT -> copy.priorityImportant
                        BroadcastPriority.NORMAL -> copy.priorityNormal
                    }
                    val icon = when (item.priority) {
                        BroadcastPriority.UPDATE -> Icons.Default.SystemUpdate
                        BroadcastPriority.IMPORTANT -> Icons.Default.PriorityHigh
                        BroadcastPriority.NORMAL -> Icons.Default.Campaign
                    }

                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (item.isUnread) {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                        ),
                        border = BorderStroke(
                            width = if (item.isUnread) 1.dp else 0.5.dp,
                            color = if (item.isUnread) badgeColor.copy(alpha = 0.55f)
                            else Color.White.copy(alpha = 0.08f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onMarkRead(item.id) }
                            .testTag("inbox_item_${item.id}")
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = CircleShape,
                                    color = badgeColor.copy(alpha = 0.18f),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = badgeColor,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = badgeColor.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = badgeLabel,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = badgeColor,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                        if (item.versionTag.isNotBlank()) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "v${item.versionTag.removePrefix("v")}",
                                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (item.isUnread) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(badgeColor)
                                    )
                                }
                            }

                            if (item.body.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = item.body,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f),
                                    lineHeight = 21.sp,
                                    maxLines = Int.MAX_VALUE,
                                    modifier = Modifier.testTag("inbox_item_body_${item.id}")
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = dateFmt.format(Date(item.timestampMs)),
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (AppUpdateManager.isSafeHttpUrl(item.actionUrl)) {
                                    TextButton(
                                        onClick = {
                                            onMarkRead(item.id)
                                            AppUpdateManager.openExternalUrl(context, item.actionUrl)
                                        }
                                    ) {
                                        Text(
                                            text = copy.notificationsOpenAction,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InstallPermissionDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = copy.updateInstallPermissionTitle,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = copy.updateInstallPermissionBody,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(copy.updateGrantInstallPermissionBtn, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(copy.broadcastDismissBtn)
            }
        }
    )
}
