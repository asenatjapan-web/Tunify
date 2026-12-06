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
    var relStoreUrl by remember(currentReleaseConfig?.storeUrl) {
        mutableStateOf(currentReleaseConfig?.storeUrl.orEmpty())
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

    LaunchedEffect(actionMessage) {
        if (!actionMessage.isNullOrBlank()) {
            Toast.makeText(context, actionMessage, Toast.LENGTH_SHORT).show()
            onClearMessage()
        }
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

                            Button(
                                onClick = {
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
                                enabled = !isBusy && bcTitle.isNotBlank() && bcBody.isNotBlank(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("admin_publish_broadcast_btn")
                            ) {
                                if (isBusy) {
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
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                            border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.08f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bc.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White
                                    )
                                    Text(
                                        text = bc.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteBroadcast(bc.id) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = copy.adminDeleteBroadcastDesc,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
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
                                value = relGitHubRepo,
                                onValueChange = { relGitHubRepo = it },
                                label = { Text(copy.adminReleaseGitHubLabel) },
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
                                value = relStoreUrl,
                                onValueChange = { relStoreUrl = it },
                                label = { Text(copy.adminReleaseStoreUrlLabel) },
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

                            Button(
                                onClick = {
                                    onPublishRelease(
                                        AdminReleaseDraft(
                                            latestVersion = relVersion,
                                            latestVersionCode = relCodeText.toIntOrNull() ?: BuildConfig.VERSION_CODE,
                                            changelogAr = relChangelogAr,
                                            changelogEn = relChangelogEn,
                                            apkDownloadUrl = relApkUrl,
                                            storeUrl = relStoreUrl,
                                            githubRepo = relGitHubRepo,
                                            forceUpdate = relForceUpdate
                                        )
                                    ) {}
                                },
                                enabled = !isBusy && relVersion.isNotBlank(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("admin_publish_release_btn")
                            ) {
                                if (isBusy) {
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
            }
        }
    }
}
