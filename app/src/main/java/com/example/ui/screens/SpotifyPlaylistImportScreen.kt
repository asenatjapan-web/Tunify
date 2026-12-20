package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SpotifyBatchRunState
import com.example.model.SpotifyFixMatchState
import com.example.model.SpotifyPlaylistImportState
import com.example.model.SpotifyPlaylistTrackItem
import com.example.model.SpotifyTrackImportStatus
import com.example.model.YouTubeSearchResult
import com.example.ui.components.SongArtwork
import com.example.ui.components.formatDuration
import com.example.ui.theme.tabularNums
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberUpgradeCopy

private val SpotifyGreen = Color(0xFF1DB954)
private val NeedsReviewAmber = Color(0xFFF59E0B)
private val ObsidianBase = Color(0xFF121212)
private val ObsidianCard = Color(0xFF181818)
private val ObsidianElevated = Color(0xFF222222)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyPlaylistImportScreen(
    state: SpotifyPlaylistImportState,
    onInputUrlChange: (String) -> Unit,
    onTargetPlaylistNameChange: (String) -> Unit,
    onFetchPlaylist: () -> Unit,
    onToggleTrackSelection: (String) -> Unit,
    onSelectAllTracks: (Boolean) -> Unit,
    onStartBatchDownload: () -> Unit,
    onPauseBatchDownload: () -> Unit,
    onResumeBatchDownload: () -> Unit,
    onCancelBatchDownload: () -> Unit,
    onRetryFailedTracks: () -> Unit,
    onRetrySingleTrack: (String) -> Unit,
    onOpenFixMatch: (String) -> Unit,
    onCloseFixMatch: () -> Unit,
    onFixMatchQueryChange: (String) -> Unit,
    onSearchFixMatch: () -> Unit,
    onSelectFixMatchCandidate: (String, YouTubeSearchResult) -> Unit,
    onOpenCreatedPlaylist: (Long) -> Unit,
    onResetImport: () -> Unit,
    onBack: () -> Unit,
    trackProgressFlow: StateFlow<Map<String, Float>>? = null,
    modifier: Modifier = Modifier
) {
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    val strings = appStrings()
    val clipboard = LocalClipboardManager.current

    val isQueueActive = state.runState == SpotifyBatchRunState.RUNNING ||
        state.runState == SpotifyBatchRunState.PAUSED
    val canEditSelection = state.runState == SpotifyBatchRunState.PREVIEW ||
        state.runState == SpotifyBatchRunState.CANCELLED ||
        state.runState == SpotifyBatchRunState.COMPLETED

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to SpotifyGreen.copy(alpha = 0.14f),
                        0.28f to Color.Transparent,
                        1.0f to Color.Transparent
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("spotify_playlist_import_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("spotify_import_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.back,
                        tint = Color.White
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(SpotifyGreen)
                        )
                        Text(
                            text = copy.spotifyImportScreenTitle,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = copy.spotifyImportScreenSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.tracks.isNotEmpty() && !isQueueActive) {
                    TextButton(
                        onClick = onResetImport,
                        modifier = Modifier.testTag("spotify_import_reset_btn")
                    ) {
                        Text(
                            text = copy.spotifyImportNewLinkBtn,
                            color = SpotifyGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Playlist URL Input Card
                item(key = "url_input_card") {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedTextField(
                                value = state.inputUrl,
                                onValueChange = onInputUrlChange,
                                enabled = !state.isFetchingPlaylist && !isQueueActive,
                                label = { Text(copy.spotifyImportUrlLabel) },
                                placeholder = { Text(copy.spotifyImportUrlPlaceholder) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Link,
                                        contentDescription = null,
                                        tint = SpotifyGreen
                                    )
                                },
                                trailingIcon = {
                                    if (state.inputUrl.isNotEmpty() && !state.isFetchingPlaylist && !isQueueActive) {
                                        IconButton(onClick = { onInputUrlChange("") }) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = strings.close
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = SpotifyGreen,
                                    focusedLabelColor = SpotifyGreen,
                                    cursorColor = SpotifyGreen
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("spotify_import_url_input")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                        if (pasted.isNotBlank()) {
                                            onInputUrlChange(pasted)
                                        }
                                    },
                                    enabled = !state.isFetchingPlaylist && !isQueueActive,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("spotify_import_paste_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentPaste,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(copy.spotifyImportPasteBtn, fontWeight = FontWeight.SemiBold)
                                }

                                Button(
                                    onClick = onFetchPlaylist,
                                    enabled = state.inputUrl.isNotBlank() && !state.isFetchingPlaylist && !isQueueActive,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SpotifyGreen,
                                        contentColor = Color.Black
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("spotify_import_fetch_btn")
                                ) {
                                    if (state.isFetchingPlaylist) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.2.dp,
                                            color = Color.Black
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (state.fetchedTrackCount > 0) {
                                                copy.spotifyImportFetchingProgress(
                                                    state.fetchedTrackCount,
                                                    state.totalExpectedTracks
                                                )
                                            } else {
                                                copy.spotifyImportFetching
                                            },
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.QueueMusic,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = copy.spotifyImportFetchBtn,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Fetch Error Banner
                if (!state.fetchError.isNullOrBlank()) {
                    item(key = "fetch_error_banner") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF2B1417),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("spotify_import_error_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = state.fetchError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFFB4AB),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // 3. Playlist Header, Overall Progress & Batch Controls
                if (state.tracks.isNotEmpty()) {
                    item(key = "playlist_summary_card") {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = ObsidianCard),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SongArtwork(
                                        coverUri = state.coverUrl,
                                        songId = (state.playlistId ?: state.playlistTitle).hashCode().toLong(),
                                        size = 64.dp,
                                        shapeRadius = 12.dp
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = state.playlistTitle,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (state.playlistSubtitle.isNotBlank()) {
                                            Text(
                                                text = state.playlistSubtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = copy.spotifyImportSelectedSummary(
                                                state.selectedCount,
                                                state.tracks.size
                                            ),
                                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                                            color = SpotifyGreen
                                        )
                                    }
                                }

                                // Editable Tunify Playlist Name
                                OutlinedTextField(
                                    value = state.targetPlaylistName,
                                    onValueChange = onTargetPlaylistNameChange,
                                    enabled = state.createdPlaylistId == null && !isQueueActive,
                                    label = { Text(copy.spotifyImportTargetNameLabel) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = SpotifyGreen,
                                        focusedLabelColor = SpotifyGreen
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("spotify_import_playlist_name_input")
                                )

                                // Overall Batch Progress Bar (visible when running, paused, completed, or cancelled with saved items)
                                AnimatedVisibility(
                                    visible = state.runState != SpotifyBatchRunState.PREVIEW && state.runState != SpotifyBatchRunState.IDLE
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = state.statusBanner
                                                    ?: copy.spotifyImportProgressSummary(state.savedCount, state.selectedCount),
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = Color.White,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = copy.spotifyImportProgressSummary(state.savedCount, state.selectedCount),
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold).tabularNums(),
                                                color = SpotifyGreen
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { state.overallProgress },
                                            color = SpotifyGreen,
                                            trackColor = Color.White.copy(alpha = 0.10f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(7.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                        )

                                        if (state.needsReviewCount > 0) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = NeedsReviewAmber.copy(alpha = 0.13f),
                                                border = BorderStroke(1.dp, NeedsReviewAmber.copy(alpha = 0.4f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("spotify_needs_review_banner")
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.WarningAmber,
                                                        contentDescription = null,
                                                        tint = NeedsReviewAmber,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text(
                                                        text = copy.spotifyFixMatchNeedsReviewBanner(state.needsReviewCount),
                                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                        color = Color(0xFFFDE68A),
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Batch Controls Row
                                when (state.runState) {
                                    SpotifyBatchRunState.PREVIEW,
                                    SpotifyBatchRunState.IDLE -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedButton(
                                                onClick = { onSelectAllTracks(!state.allSelected) },
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("spotify_import_select_all_btn")
                                            ) {
                                                Text(
                                                    text = if (state.allSelected) copy.spotifyImportDeselectAll else copy.spotifyImportSelectAll,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Button(
                                                onClick = onStartBatchDownload,
                                                enabled = state.selectedCount > 0,
                                                shape = RoundedCornerShape(12.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = SpotifyGreen,
                                                    contentColor = Color.Black
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("spotify_import_start_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Download,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = copy.spotifyImportStartBtn(state.selectedCount),
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }

                                    SpotifyBatchRunState.RUNNING -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = onPauseBatchDownload,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("spotify_import_pause_btn")
                                            ) {
                                                Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(copy.spotifyImportPauseBtn, fontWeight = FontWeight.SemiBold)
                                            }
                                            OutlinedButton(
                                                onClick = onCancelBatchDownload,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("spotify_import_cancel_btn")
                                            ) {
                                                Icon(
                                                    Icons.Default.Cancel,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    copy.spotifyImportCancelBtn,
                                                    color = MaterialTheme.colorScheme.error,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }

                                    SpotifyBatchRunState.PAUSED -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Button(
                                                onClick = onResumeBatchDownload,
                                                shape = RoundedCornerShape(12.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = SpotifyGreen,
                                                    contentColor = Color.Black
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("spotify_import_resume_btn")
                                            ) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(copy.spotifyImportResumeBtn, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = onCancelBatchDownload,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .testTag("spotify_import_cancel_btn")
                                            ) {
                                                Icon(
                                                    Icons.Default.Cancel,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    copy.spotifyImportCancelBtn,
                                                    color = MaterialTheme.colorScheme.error,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }

                                    SpotifyBatchRunState.COMPLETED,
                                    SpotifyBatchRunState.CANCELLED -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            if (state.failedCount > 0) {
                                                OutlinedButton(
                                                    onClick = onRetryFailedTracks,
                                                    shape = RoundedCornerShape(12.dp),
                                                    border = BorderStroke(1.dp, SpotifyGreen.copy(alpha = 0.65f)),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp)
                                                        .testTag("spotify_import_retry_failed_btn")
                                                ) {
                                                    Icon(
                                                        Icons.Default.Refresh,
                                                        contentDescription = null,
                                                        tint = SpotifyGreen,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = copy.spotifyImportRetryFailedBtn(state.failedCount),
                                                        color = SpotifyGreen,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            } else if (state.pendingCount > 0 && state.selectedCount > 0) {
                                                Button(
                                                    onClick = onStartBatchDownload,
                                                    shape = RoundedCornerShape(12.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = SpotifyGreen,
                                                        contentColor = Color.Black
                                                    ),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp)
                                                        .testTag("spotify_import_start_btn")
                                                ) {
                                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = copy.spotifyImportStartBtn(state.pendingCount),
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }

                                            if (state.createdPlaylistId != null && state.savedCount > 0) {
                                                Button(
                                                    onClick = { onOpenCreatedPlaylist(state.createdPlaylistId) },
                                                    shape = RoundedCornerShape(12.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = SpotifyGreen,
                                                        contentColor = Color.Black
                                                    ),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp)
                                                        .testTag("spotify_import_open_playlist_btn")
                                                ) {
                                                    Icon(
                                                        Icons.AutoMirrored.Filled.PlaylistAdd,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = copy.spotifyImportOpenPlaylistBtn,
                                                        fontWeight = FontWeight.Bold,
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
                    }

                    // 4. Track Checklist & Live Batch Status Items
                    items(
                        items = state.tracks,
                        key = { it.id },
                        contentType = { "spotify_track" }
                    ) { track ->
                        SpotifyTrackImportRow(
                            item = track,
                            canToggleSelection = canEditSelection && track.status == SpotifyTrackImportStatus.PENDING,
                            trackProgressFlow = if (track.status == SpotifyTrackImportStatus.DOWNLOADING) trackProgressFlow else null,
                            onToggleSelection = { onToggleTrackSelection(track.id) },
                            onRetryTrack = { onRetrySingleTrack(track.id) },
                            onFixMatch = { onOpenFixMatch(track.id) }
                        )
                    }
                }
            }
        }

        // 5. Compact Fix / Re-Match Modal Sheet
        val fixState = state.fixMatchState
        if (fixState != null) {
            SpotifyFixMatchBottomSheet(
                fixState = fixState,
                onQueryChange = onFixMatchQueryChange,
                onSearch = onSearchFixMatch,
                onSelectCandidate = { cand -> onSelectFixMatchCandidate(fixState.trackId, cand) },
                onDismiss = onCloseFixMatch
            )
        }
    }
}

@Composable
private fun SpotifyTrackImportRow(
    item: SpotifyPlaylistTrackItem,
    canToggleSelection: Boolean,
    trackProgressFlow: StateFlow<Map<String, Float>>? = null,
    onToggleSelection: () -> Unit,
    onRetryTrack: () -> Unit,
    onFixMatch: () -> Unit
) {
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)

    val rowBg = when (item.status) {
        SpotifyTrackImportStatus.SAVED -> Color(0xFF15221A)
        SpotifyTrackImportStatus.NEEDS_REVIEW -> Color(0xFF251E10)
        SpotifyTrackImportStatus.FAILED -> Color(0xFF231518)
        SpotifyTrackImportStatus.MATCHING,
        SpotifyTrackImportStatus.DOWNLOADING -> ObsidianElevated
        SpotifyTrackImportStatus.PENDING -> if (item.isSelected) ObsidianCard else ObsidianCard.copy(alpha = 0.55f)
    }

    val borderStroke = when (item.status) {
        SpotifyTrackImportStatus.SAVED -> BorderStroke(1.dp, SpotifyGreen.copy(alpha = 0.35f))
        SpotifyTrackImportStatus.NEEDS_REVIEW -> BorderStroke(1.dp, NeedsReviewAmber.copy(alpha = 0.55f))
        SpotifyTrackImportStatus.FAILED -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
        SpotifyTrackImportStatus.DOWNLOADING,
        SpotifyTrackImportStatus.MATCHING -> BorderStroke(1.dp, SpotifyGreen.copy(alpha = 0.5f))
        SpotifyTrackImportStatus.PENDING -> BorderStroke(1.dp, Color.White.copy(alpha = 0.06f))
    }

    val isBusy = item.status == SpotifyTrackImportStatus.MATCHING ||
        item.status == SpotifyTrackImportStatus.DOWNLOADING

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = rowBg,
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(
                if (canToggleSelection) {
                    Modifier.clickable(onClick = onToggleSelection)
                } else Modifier
            )
            .testTag("spotify_track_row_${item.index}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (canToggleSelection) {
                    Checkbox(
                        checked = item.isSelected,
                        onCheckedChange = { onToggleSelection() },
                        colors = CheckboxDefaults.colors(
                            checkedColor = SpotifyGreen,
                            checkmarkColor = Color.Black
                        ),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.White.copy(alpha = 0.06f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${item.index + 1}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold).tabularNums(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (item.isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (item.durationMs > 0L) {
                            Text(
                                text = "• ${formatDuration(item.durationMs)}",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                            )
                        }
                    }
                    if (item.status == SpotifyTrackImportStatus.SAVED && !item.matchedSourceLabel.isNullOrBlank()) {
                        Text(
                            text = item.matchedSourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = SpotifyGreen.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else if ((item.status == SpotifyTrackImportStatus.FAILED || item.status == SpotifyTrackImportStatus.NEEDS_REVIEW) &&
                        !item.errorMessage.isNullOrBlank()
                    ) {
                        Text(
                            text = item.errorMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (item.status == SpotifyTrackImportStatus.NEEDS_REVIEW) Color(0xFFFCD34D) else Color(0xFFFFB4AB),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Trailing status badge / Retry action
                when (item.status) {
                    SpotifyTrackImportStatus.PENDING -> {
                        if (item.isSelected) {
                            StatusPill(
                                text = copy.spotifyImportStatusPending,
                                textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                bgColor = Color.White.copy(alpha = 0.07f)
                            )
                        }
                    }

                    SpotifyTrackImportStatus.MATCHING -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = SpotifyGreen
                            )
                            Text(
                                text = copy.spotifyImportStatusMatching,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = SpotifyGreen
                            )
                        }
                    }

                    SpotifyTrackImportStatus.DOWNLOADING -> {
                        SpotifyDownloadingBadge(
                            trackId = item.id,
                            fallbackProgress = item.progress,
                            trackProgressFlow = trackProgressFlow
                        )
                    }

                    SpotifyTrackImportStatus.SAVED -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = copy.spotifyImportStatusSaved,
                                tint = SpotifyGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = copy.spotifyImportStatusSaved,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = SpotifyGreen
                            )
                        }
                    }

                    SpotifyTrackImportStatus.NEEDS_REVIEW -> {
                        StatusPill(
                            text = copy.spotifyImportStatusNeedsReview,
                            textColor = Color(0xFFFDE68A),
                            bgColor = NeedsReviewAmber.copy(alpha = 0.22f)
                        )
                    }

                    SpotifyTrackImportStatus.FAILED -> {
                        IconButton(
                            onClick = onRetryTrack,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("spotify_track_retry_${item.index}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = copy.spotifyImportRetryTrackDesc,
                                tint = Color(0xFFFFB4AB)
                            )
                        }
                    }
                }
            }

            if (item.status == SpotifyTrackImportStatus.DOWNLOADING) {
                Spacer(modifier = Modifier.height(6.dp))
                SpotifyDownloadingLinearBar(
                    trackId = item.id,
                    fallbackProgress = item.progress,
                    trackProgressFlow = trackProgressFlow
                )
            }

            // One-tap Fix / Re-Match action available on any track (highlighted for Needs Review)
            if (!isBusy) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isUrgent = item.status == SpotifyTrackImportStatus.NEEDS_REVIEW
                    Surface(
                        onClick = onFixMatch,
                        shape = RoundedCornerShape(10.dp),
                        color = if (isUrgent) NeedsReviewAmber.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isUrgent) NeedsReviewAmber.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.12f)
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("spotify_track_fix_match_${item.index}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = if (isUrgent) NeedsReviewAmber else Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = copy.spotifyImportFixMatchBtn,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isUrgent) FontWeight.Bold else FontWeight.SemiBold
                                ),
                                color = if (isUrgent) Color(0xFFFDE68A) else Color.White.copy(alpha = 0.9f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpotifyFixMatchBottomSheet(
    fixState: SpotifyFixMatchState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelectCandidate: (YouTubeSearchResult) -> Unit,
    onDismiss: () -> Unit
) {
    val language = LocalAppLanguage.current
    val copy = rememberUpgradeCopy(language)
    val strings = appStrings()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianCard,
        contentColor = Color.White,
        modifier = Modifier.testTag("spotify_fix_match_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = copy.spotifyFixMatchTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White
                    )
                    Text(
                        text = copy.spotifyFixMatchSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("spotify_fix_match_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = strings.close,
                        tint = Color.White
                    )
                }
            }

            // Target Spotify Track Info Card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ObsidianElevated,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(SpotifyGreen.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "#${fixState.trackIndex + 1}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold).tabularNums(),
                            color = SpotifyGreen
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = fixState.trackTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = fixState.trackArtist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (fixState.trackDurationMs > 0L) {
                                Text(
                                    text = "• ${formatDuration(fixState.trackDurationMs)}",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = SpotifyGreen
                                )
                            }
                        }
                    }
                }
            }

            // Custom Search Bar + Search Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = fixState.searchQuery,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text(copy.spotifyFixMatchSearchPlaceholder) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    trailingIcon = {
                        if (fixState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = strings.close
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SpotifyGreen,
                        cursorColor = SpotifyGreen
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("spotify_fix_match_query_input")
                )

                Button(
                    onClick = onSearch,
                    enabled = fixState.searchQuery.isNotBlank() && !fixState.isSearching,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SpotifyGreen,
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("spotify_fix_match_search_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = copy.spotifyFixMatchSearchBtn,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = copy.spotifyFixMatchSearchBtn,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Text(
                text = copy.spotifyFixMatchTopMatches,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            when {
                fixState.isSearching -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 22.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.4.dp,
                            color = SpotifyGreen
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = copy.spotifyFixMatchSearching,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                !fixState.errorMessage.isNullOrBlank() -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF2B1417),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = fixState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFB4AB),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                fixState.candidates.isEmpty() -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ObsidianElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = copy.spotifyFixMatchEmpty,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }

                else -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        fixState.candidates.take(4).forEachIndexed { idx, cand ->
                            Surface(
                                onClick = { onSelectCandidate(cand) },
                                shape = RoundedCornerShape(14.dp),
                                color = ObsidianElevated,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .heightIn(min = 66.dp)
                                    .testTag("spotify_fix_match_candidate_$idx")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SongArtwork(
                                        coverUri = cand.thumbnailUrl,
                                        songId = cand.id.hashCode().toLong(),
                                        size = 50.dp,
                                        shapeRadius = 10.dp
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = cand.title,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = cand.artist,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (cand.duration.isNotBlank()) {
                                                Text(
                                                    text = "• ${cand.duration}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold).tabularNums(),
                                                    color = SpotifyGreen
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(SpotifyGreen.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = copy.spotifyImportFixMatchBtn,
                                            tint = SpotifyGreen,
                                            modifier = Modifier.size(18.dp)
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
private fun SpotifyDownloadingBadge(
    trackId: String,
    fallbackProgress: Float,
    trackProgressFlow: StateFlow<Map<String, Float>>?
) {
    val liveMap = trackProgressFlow?.collectAsStateWithLifecycle()?.value
    val liveProgress = (liveMap?.get(trackId) ?: fallbackProgress).coerceIn(0.05f, 1f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        CircularProgressIndicator(
            progress = { liveProgress },
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.2.dp,
            color = SpotifyGreen
        )
        Text(
            text = "${(liveProgress * 100).toInt().coerceIn(1, 99)}%",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold).tabularNums(),
            color = SpotifyGreen
        )
    }
}

@Composable
private fun SpotifyDownloadingLinearBar(
    trackId: String,
    fallbackProgress: Float,
    trackProgressFlow: StateFlow<Map<String, Float>>?
) {
    val liveMap = trackProgressFlow?.collectAsStateWithLifecycle()?.value
    val liveProgress = (liveMap?.get(trackId) ?: fallbackProgress).coerceIn(0f, 1f)
    LinearProgressIndicator(
        progress = { liveProgress },
        color = SpotifyGreen,
        trackColor = Color.White.copy(alpha = 0.08f),
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
    )
}

@Composable
private fun StatusPill(
    text: String,
    textColor: Color,
    bgColor: Color
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor
        )
    }
}
