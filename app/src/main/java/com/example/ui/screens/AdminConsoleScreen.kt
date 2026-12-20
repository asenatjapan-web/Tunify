package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.data.firebase.AdminReleaseDraft
import com.example.data.firebase.BroadcastDraft
import com.example.model.AppReleaseInfo
import com.example.model.BroadcastNotification
import com.example.util.LocalAppLanguage
import com.example.util.rememberSocialUpdateCopy

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminConsoleScreen(
    isAdminUser: Boolean,
    broadcasts: List<BroadcastNotification>,
    currentReleaseConfig: AppReleaseInfo?,
    isBusy: Boolean,
    actionMessage: String?,
    onPublishBroadcast: (BroadcastDraft, onSuccess: () -> Unit) -> Unit,
    onDeleteBroadcast: (String) -> Unit,
    onPublishRelease: (AdminReleaseDraft, onSuccess: () -> Unit) -> Unit,
    onDeleteReleaseConfig: () -> Unit = {},
    onFetchGitHubRelease: (String, (Result<AppReleaseInfo?>) -> Unit) -> Unit = { _, cb -> cb(Result.success(null)) },
    onClearActiveUpdateAlert: () -> Unit = {},
    onClearMessage: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!isAdminUser) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var busyTarget by remember { mutableStateOf("") }
    var isFetchingGitHub by remember { mutableStateOf(false) }

    LaunchedEffect(isBusy) {
        if (!isBusy) {
            busyTarget = ""
        }
    }

    // Broadcast form state
    var bcTitle by remember { mutableStateOf("") }
    var bcBody by remember { mutableStateOf("") }
    var bcPriority by remember { mutableStateOf("normal") }
    var bcActionUrl by remember { mutableStateOf("") }
    var bcVersionTag by remember { mutableStateOf("") }

    // Release config form state
    var relVersion by remember(currentReleaseConfig?.latestVersion) {
        mutableStateOf(currentReleaseConfig?.latestVersion?.ifBlank { BuildConfig.VERSION_NAME } ?: BuildConfig.VERSION_NAME)
    }
    var relCodeText by remember(currentReleaseConfig?.latestVersionCode) {
        mutableStateOf((currentReleaseConfig?.latestVersionCode?.takeIf { it > 0 } ?: BuildConfig.VERSION_CODE).toString())
    }
    var relGitHubRepo by remember(currentReleaseConfig?.githubRepo) {
        mutableStateOf(currentReleaseConfig?.githubRepo.orEmpty())
    }
    var relApkUrl by remember(currentReleaseConfig?.apkDownloadUrl) {
        mutableStateOf(currentReleaseConfig?.apkDownloadUrl.orEmpty())
    }
    var relChangelogAr by remember(currentReleaseConfig?.changelogAr) {
        mutableStateOf(currentReleaseConfig?.changelogAr.orEmpty())
    }
    var relChangelogEn by remember(currentReleaseConfig?.changelogEn) {
        mutableStateOf(currentReleaseConfig?.changelogEn.orEmpty())
    }
    var relForceUpdate by remember(currentReleaseConfig?.forceUpdate) {
        mutableStateOf(currentReleaseConfig?.forceUpdate ?: false)
    }

    var inlineFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(actionMessage) {
        if (!actionMessage.isNullOrBlank()) {
            inlineFeedback = actionMessage
            Toast.makeText(context, actionMessage, Toast.LENGTH_SHORT).show()
            onClearMessage()
        }
    }

    val updateBroadcasts = remember(broadcasts) {
        broadcasts.filter { it.priority.equals("update", ignoreCase = true) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("admin_console_screen")
    ) {
        // Header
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
                    .testTag("admin_console_back_btn")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Default.AdminPanelSettings,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = copy.adminConsoleTitle,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = copy.adminConsoleSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        PrimaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = Color.Transparent,
            modifier = Modifier.fillMaxWidth()
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text(copy.adminTabBroadcast, fontWeight = FontWeight.Bold) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text(copy.adminTabRelease, fontWeight = FontWeight.Bold) }
            )
        }

        if (!inlineFeedback.isNullOrBlank()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                AdminInlineFeedbackBanner(inlineFeedback)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selectedTab == 0) {
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = bcTitle,
                                onValueChange = { bcTitle = it },
                                label = { Text(copy.adminBroadcastTitleLabel) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_broadcast_title_input")
                            )
                            OutlinedTextField(
                                value = bcBody,
                                onValueChange = { bcBody = it },
                                label = { Text(copy.adminBroadcastBodyLabel) },
                                minLines = 3,
                                maxLines = 6,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_broadcast_body_input")
                            )

                            Text(
                                text = copy.adminBroadcastPriorityLabel,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "normal" to copy.priorityNormal,
                                    "important" to copy.priorityImportant,
                                    "update" to copy.priorityUpdate
                                ).forEach { (key, label) ->
                                    FilterChip(
                                        selected = bcPriority == key,
                                        onClick = { bcPriority = key },
                                        label = { Text(label) }
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = bcVersionTag,
                                onValueChange = { bcVersionTag = it },
                                label = { Text(copy.adminBroadcastVersionTagLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = bcActionUrl,
                                onValueChange = { bcActionUrl = it },
                                label = { Text(copy.adminBroadcastActionUrlLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            val publishingBroadcast = isBusy && busyTarget == "broadcast"
                            Button(
                                onClick = {
                                    if (bcTitle.isBlank() || bcBody.isBlank()) {
                                        val msg = if (language == com.example.util.AppLanguage.ARABIC) {
                                            "تعذر النشر: اكتب عنوان الإشعار ونص الرسالة أولاً"
                                        } else {
                                            "Failed: Please enter both title and message body"
                                        }
                                        inlineFeedback = msg
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    inlineFeedback = null
                                    busyTarget = "broadcast"
                                    onPublishBroadcast(
                                        BroadcastDraft(
                                            title = bcTitle,
                                            body = bcBody,
                                            priority = bcPriority,
                                            actionUrl = bcActionUrl,
                                            versionTag = bcVersionTag
                                        )
                                    ) {
                                        bcTitle = ""
                                        bcBody = ""
                                        bcActionUrl = ""
                                        bcVersionTag = ""
                                    }
                                },
                                enabled = !publishingBroadcast,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("admin_publish_broadcast_btn")
                            ) {
                                if (publishingBroadcast) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(copy.adminPublishBroadcastBtn, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                if (broadcasts.isNotEmpty()) {
                    item {
                        Text(
                            text = copy.adminRecentBroadcastsTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                    }
                    items(broadcasts, key = { it.id }) { bc ->
                        AdminRemovableNoticeCard(
                            title = bc.title,
                            body = bc.resolvedBody(),
                            badge = when {
                                bc.priority.equals("update", ignoreCase = true) -> copy.priorityUpdate
                                bc.priority.equals("important", ignoreCase = true) -> copy.priorityImportant
                                else -> copy.priorityNormal
                            },
                            badgeColor = when {
                                bc.priority.equals("update", ignoreCase = true) -> MaterialTheme.colorScheme.primary
                                bc.priority.equals("important", ignoreCase = true) -> Color(0xFFF59E0B)
                                else -> MaterialTheme.colorScheme.secondary
                            },
                            deleteDesc = copy.adminDeleteBroadcastDesc,
                            onDelete = {
                                inlineFeedback = null
                                onDeleteBroadcast(bc.id)
                            }
                        )
                    }
                }
            } else {
                // Section 1: Active Update Notices (visible & removable just like Broadcasts)
                item {
                    Text(
                        text = copy.adminActiveUpdatesTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }

                if (currentReleaseConfig == null && updateBroadcasts.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFF10B981).copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_active_updates_empty_card")
                        ) {
                            Text(
                                text = copy.adminActiveUpdatesEmpty,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = Color(0xFF6EE7B7),
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }

                if (currentReleaseConfig != null) {
                    item(key = "admin_release_doc_card") {
                        val relBody = buildString {
                            val notes = currentReleaseConfig.changelogAr.ifBlank { currentReleaseConfig.changelogEn }
                            if (notes.isNotBlank()) append(notes)
                            val repoOrUrl = currentReleaseConfig.apkDownloadUrl.ifBlank { currentReleaseConfig.githubRepo }
                            if (repoOrUrl.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append(repoOrUrl)
                            }
                        }.ifBlank { "Code ${currentReleaseConfig.latestVersionCode}" }

                        AdminRemovableNoticeCard(
                            title = "${copy.updateBannerTitle(currentReleaseConfig.latestVersion)} (Code ${currentReleaseConfig.latestVersionCode})",
                            body = relBody,
                            badge = if (currentReleaseConfig.isActive) copy.adminActiveStatusBadge else copy.adminInactiveStatusBadge,
                            badgeColor = if (currentReleaseConfig.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            deleteDesc = copy.adminDeleteReleaseDesc,
                            onDelete = {
                                inlineFeedback = null
                                onDeleteReleaseConfig()
                            },
                            modifier = Modifier.testTag("admin_active_release_card")
                        )
                    }
                }

                items(updateBroadcasts, key = { "upd_bc_${it.id}" }) { bc ->
                    AdminRemovableNoticeCard(
                        title = bc.title,
                        body = bc.resolvedBody(),
                        badge = copy.priorityUpdate,
                        badgeColor = MaterialTheme.colorScheme.primary,
                        deleteDesc = copy.adminDeleteBroadcastDesc,
                        onDelete = {
                            inlineFeedback = null
                            onDeleteBroadcast(bc.id)
                        }
                    )
                }

                // Clear all button (fast, isolated spinner, never freezes)
                if (currentReleaseConfig != null || updateBroadcasts.isNotEmpty()) {
                    item {
                        val clearingNow = isBusy && busyTarget == "clear"
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = copy.adminClearUpdateAlertDesc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.9f)
                                )
                                androidx.compose.material3.OutlinedButton(
                                    onClick = {
                                        inlineFeedback = null
                                        busyTarget = "clear"
                                        onClearActiveUpdateAlert()
                                    },
                                    enabled = !isBusy,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("admin_clear_update_alert_btn")
                                ) {
                                    if (clearingNow) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = copy.adminClearUpdateAlertBtn,
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Section 2: Release form + GitHub Auto-Fetch
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = relGitHubRepo,
                                    onValueChange = { relGitHubRepo = it },
                                    label = { Text(copy.adminReleaseGitHubLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                androidx.compose.material3.OutlinedButton(
                                    onClick = {
                                        inlineFeedback = null
                                        isFetchingGitHub = true
                                        onFetchGitHubRelease(relGitHubRepo) { res ->
                                            isFetchingGitHub = false
                                            res.onSuccess { fetched ->
                                                if (fetched != null) {
                                                    relVersion = fetched.latestVersion
                                                    if (fetched.apkDownloadUrl.isNotBlank()) {
                                                        relApkUrl = fetched.apkDownloadUrl
                                                    }
                                                    if (fetched.changelogEn.isNotBlank()) {
                                                        if (relChangelogAr.isBlank()) relChangelogAr = fetched.changelogEn
                                                        if (relChangelogEn.isBlank()) relChangelogEn = fetched.changelogEn
                                                    }
                                                    inlineFeedback = copy.adminFetchGitHubSuccess(fetched.latestVersion)
                                                } else {
                                                    inlineFeedback = "لم يتم العثور على Release منشور في المستودع"
                                                }
                                            }.onFailure { err ->
                                                inlineFeedback = err.localizedMessage ?: "Failed"
                                            }
                                        }
                                    },
                                    enabled = !isFetchingGitHub && relGitHubRepo.isNotBlank(),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.height(52.dp)
                                ) {
                                    if (isFetchingGitHub) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Text(copy.adminFetchGitHubBtn, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = relVersion,
                                onValueChange = { relVersion = it },
                                label = { Text(copy.adminReleaseVersionLabel) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_release_version_input")
                            )
                            OutlinedTextField(
                                value = relCodeText,
                                onValueChange = { relCodeText = it.filter { ch -> ch.isDigit() } },
                                label = { Text(copy.adminReleaseCodeLabel) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = relApkUrl,
                                onValueChange = { relApkUrl = it },
                                label = { Text(copy.adminReleaseApkUrlLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = relChangelogAr,
                                onValueChange = { relChangelogAr = it },
                                label = { Text(copy.adminReleaseChangelogArLabel) },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = relChangelogEn,
                                onValueChange = { relChangelogEn = it },
                                label = { Text(copy.adminReleaseChangelogEnLabel) },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = copy.adminReleaseForceLabel,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = relForceUpdate,
                                    onCheckedChange = { relForceUpdate = it }
                                )
                            }

                            val publishingRelease = isBusy && busyTarget == "release"
                            Button(
                                onClick = {
                                    if (relVersion.isBlank() && relGitHubRepo.isBlank()) {
                                        val msg = if (language == com.example.util.AppLanguage.ARABIC) {
                                            "تعذر النشر: أدخل رقم الإصدار أو مستودع GitHub أولاً"
                                        } else {
                                            "Failed: Enter version or GitHub repository first"
                                        }
                                        inlineFeedback = msg
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    inlineFeedback = null
                                    busyTarget = "release"
                                    onPublishRelease(
                                        AdminReleaseDraft(
                                            latestVersion = relVersion,
                                            latestVersionCode = relCodeText.toIntOrNull() ?: BuildConfig.VERSION_CODE,
                                            changelogAr = relChangelogAr,
                                            changelogEn = relChangelogEn,
                                            apkDownloadUrl = relApkUrl,
                                            storeUrl = "",
                                            githubRepo = relGitHubRepo,
                                            isActive = true,
                                            forceUpdate = relForceUpdate
                                        )
                                    ) {}
                                },
                                enabled = !publishingRelease,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("admin_publish_release_btn")
                            ) {
                                if (publishingRelease) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(copy.adminPublishReleaseBtn, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // Section 3: Helper card for upgrading older-version users without uninstalling
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = copy.adminUpgradeOldUsersTitle,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                                color = Color.White
                            )
                            Text(
                                text = copy.adminUpgradeOldUsersDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.88f),
                                lineHeight = 19.sp
                            )
                            androidx.compose.material3.OutlinedButton(
                                onClick = {
                                    val fallbackReleasePage = relGitHubRepo.trim()
                                        .takeIf { it.contains("/") }
                                        ?.let { "https://github.com/$it/releases/latest" }
                                        .orEmpty()
                                    val directUrl = relApkUrl.trim().ifBlank { fallbackReleasePage }
                                    val verClean = relVersion.trim().ifBlank { BuildConfig.VERSION_NAME }
                                    bcTitle = "تحديث تونيفاي v$verClean"
                                    bcBody = relChangelogAr.ifBlank {
                                        "تحديث جديد جاهز للتحميل مباشرة! افتح الرابط لتحميل ملف التحديث وتثبيته فوق نسختك الحالية بدون مسح التطبيق أو فقدان أغانيك."
                                    }
                                    bcPriority = "update"
                                    bcVersionTag = verClean
                                    bcActionUrl = directUrl
                                    selectedTab = 0
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(copy.adminSendApkBroadcastBtn, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminRemovableNoticeCard(
    title: String,
    body: String,
    badge: String,
    badgeColor: Color,
    deleteDesc: String,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.08f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
                if (body.isNotBlank()) {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = deleteDesc,
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun AdminInlineFeedbackBanner(feedbackText: String?) {
    if (feedbackText.isNullOrBlank()) return
    val isErrorFeedback = feedbackText.contains("تعذر") ||
        feedbackText.contains("Failed", ignoreCase = true) ||
        feedbackText.contains("لم يتم")
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isErrorFeedback) {
            MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_publish_feedback_banner")
    ) {
        Text(
            text = feedbackText,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (isErrorFeedback) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}
