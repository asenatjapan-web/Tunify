package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.LyricsState
import com.example.model.Song
import com.example.util.AmbientPalette
import com.example.util.AppLanguage
import com.example.util.ArtistNormalizer
import com.example.util.LyricCardRenderer
import com.example.util.LyricCardTheme
import com.example.util.rememberUpgradeCopy
import kotlinx.coroutines.launch

/**
 * Instagram-Ready 9:16 Share Lyric Card Modal:
 * - Pick 1–4 lines from synced/plain lyrics, type custom lines, or click "AI Suggest" (Gemini).
 * - Switch between 3 dark luxury themes (Ambient Cover Blur, Obsidian & Gold, Vinyl Midnight).
 * - Export crisp 1080x1920 PNG to Gallery or Share directly via Android Share Sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricCardModal(
    song: Song,
    lyricsState: LyricsState,
    palette: AmbientPalette,
    language: AppLanguage,
    onAiSuggestLines: suspend (Song) -> Result<List<String>>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copy = rememberUpgradeCopy(language)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val norm = remember(song.title, song.artist, language) {
        ArtistNormalizer.normalizeTrack(song.title, song.artist, language)
    }

    // Build selectable source lines from synced or plain lyrics if matching this song
    val availableLines = remember(song.id, lyricsState) {
        if (lyricsState.songId == song.id) {
            if (lyricsState.lines.isNotEmpty()) {
                lyricsState.lines.map { it.text.trim() }.filter { it.isNotBlank() }
            } else {
                lyricsState.plainLyrics.lines().map { it.trim() }.filter { it.isNotBlank() }
            }
        } else {
            emptyList()
        }
    }

    val selectedIndices = remember { mutableStateListOf<Int>() }
    var customText by remember {
        mutableStateOf(
            if (availableLines.isNotEmpty()) availableLines.take(2).joinToString("\n")
            else "${norm.cleanTitle}\n${norm.displayArtist}"
        )
    }
    var selectedTheme by remember { mutableStateOf(LyricCardTheme.AMBIENT_BLUR) }
    var isAiSuggesting by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }

    val activeLines = remember(customText) {
        customText.lines().map { it.trim() }.filter { it.isNotBlank() }.take(4)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF181818),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = copy.lyricCardModalTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("lyric_card_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = Color.White.copy(alpha = 0.8f)
                    )
                }
            }

            // Live 9:16 Luxury Preview Card
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                LyricCardLivePreview(
                    title = norm.cleanTitle,
                    artist = norm.displayArtist,
                    coverUri = song.coverUri,
                    songId = song.id,
                    lines = activeLines,
                    theme = selectedTheme,
                    palette = palette
                )
            }

            // Theme selector (3 Dark Luxury Themes)
            Text(
                text = copy.lyricCardThemeHeader,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.85f)
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                items(LyricCardTheme.entries) { theme ->
                    val isSelected = selectedTheme == theme
                    Surface(
                        onClick = { selectedTheme = theme },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) palette.accentColor.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) palette.accentColor else Color.White.copy(alpha = 0.12f)
                        ),
                        modifier = Modifier.testTag("lyric_theme_${theme.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = palette.accentColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = if (language == AppLanguage.ARABIC) theme.labelAr else theme.labelEn,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                }
            }

            // AI Suggest Iconic Line Button (Firebase AI Logic)
            OutlinedButton(
                onClick = {
                    if (isAiSuggesting) return@OutlinedButton
                    isAiSuggesting = true
                    aiError = null
                    scope.launch {
                        val res = onAiSuggestLines(song)
                        isAiSuggesting = false
                        res.onSuccess { suggested ->
                            if (suggested.isNotEmpty()) {
                                selectedIndices.clear()
                                customText = suggested.take(4).joinToString("\n")
                            }
                        }.onFailure { err ->
                            aiError = err.localizedMessage
                        }
                    }
                },
                enabled = !isAiSuggesting,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, palette.accentColor.copy(alpha = 0.7f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.accentColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("lyric_card_ai_suggest_btn")
            ) {
                if (isAiSuggesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = palette.accentColor,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(copy.lyricCardAiSuggesting, fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(copy.lyricCardAiSuggestBtn, fontWeight = FontWeight.SemiBold)
                }
            }

            if (!aiError.isNullOrBlank()) {
                Text(
                    text = aiError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFCA5A5)
                )
            }

            // Pick from song lyrics (if available)
            if (availableLines.isNotEmpty()) {
                Text(
                    text = copy.lyricCardPickHint,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.65f)
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White.copy(alpha = 0.04f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp)
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(availableLines.take(30)) { idx, line ->
                            val picked = idx in selectedIndices
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (picked) palette.accentColor.copy(alpha = 0.22f) else Color.Transparent)
                                    .clickable {
                                        if (picked) {
                                            selectedIndices.remove(idx)
                                        } else if (selectedIndices.size < 4) {
                                            selectedIndices.add(idx)
                                            selectedIndices.sort()
                                        }
                                        if (selectedIndices.isNotEmpty()) {
                                            customText = selectedIndices.mapNotNull { availableLines.getOrNull(it) }
                                                .joinToString("\n")
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (picked) Color.White else Color.White.copy(alpha = 0.72f),
                                    fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (picked) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = palette.accentColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Editable Custom Lyrics Box
            OutlinedTextField(
                value = customText,
                onValueChange = { customText = it },
                label = { Text(copy.lyricCardCustomLabel) },
                placeholder = { Text(copy.lyricCardCustomPlaceholder) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.accentColor,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedLabelColor = palette.accentColor,
                    unfocusedLabelColor = Color.White.copy(alpha = 0.6f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lyric_card_text_input")
            )

            // Download PNG & Share Story Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (activeLines.isEmpty()) {
                            Toast.makeText(context, copy.lyricCardEmptyWarning, Toast.LENGTH_SHORT).show()
                            return@OutlinedButton
                        }
                        if (isExporting) return@OutlinedButton
                        isExporting = true
                        scope.launch {
                            val bmp = LyricCardRenderer.renderLyricCard(
                                context = context,
                                title = norm.cleanTitle,
                                artist = norm.displayArtist,
                                coverUri = song.coverUri,
                                lyricLines = activeLines,
                                theme = selectedTheme,
                                primaryGlowArgb = palette.primaryGlow.toArgb(),
                                secondaryGlowArgb = palette.secondaryGlow.toArgb(),
                                accentArgb = palette.accentColor.toArgb()
                            )
                            val saveRes = LyricCardRenderer.savePngToGallery(context, bmp, "Tunify_LyricCard")
                            bmp.recycle()
                            isExporting = false
                            saveRes.onSuccess {
                                Toast.makeText(context, copy.lyricCardSavedToast, Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.localizedMessage ?: "Save failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !isExporting,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("lyric_card_download_png_btn")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(copy.lyricCardDownloadPng, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }

                Button(
                    onClick = {
                        if (activeLines.isEmpty()) {
                            Toast.makeText(context, copy.lyricCardEmptyWarning, Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (isExporting) return@Button
                        isExporting = true
                        scope.launch {
                            val bmp = LyricCardRenderer.renderLyricCard(
                                context = context,
                                title = norm.cleanTitle,
                                artist = norm.displayArtist,
                                coverUri = song.coverUri,
                                lyricLines = activeLines,
                                theme = selectedTheme,
                                primaryGlowArgb = palette.primaryGlow.toArgb(),
                                secondaryGlowArgb = palette.secondaryGlow.toArgb(),
                                accentArgb = palette.accentColor.toArgb()
                            )
                            val shareRes = LyricCardRenderer.sharePng(
                                context = context,
                                bitmap = bmp,
                                fileNamePrefix = "Tunify_Story",
                                shareChooserTitle = copy.lyricCardShareBtn
                            )
                            bmp.recycle()
                            isExporting = false
                            shareRes.onFailure { err ->
                                Toast.makeText(context, err.localizedMessage ?: "Share failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !isExporting,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentColor,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("lyric_card_share_btn")
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.Black,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(copy.lyricCardShareBtn, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricCardLivePreview(
    title: String,
    artist: String,
    coverUri: String?,
    songId: Long,
    lines: List<String>,
    theme: LyricCardTheme,
    palette: AmbientPalette
) {
    val bgBrush = when (theme) {
        LyricCardTheme.AMBIENT_BLUR -> Brush.verticalGradient(
            listOf(palette.primaryGlow, palette.secondaryGlow, Color(0xFF0A0912))
        )
        LyricCardTheme.OBSIDIAN_GOLD -> Brush.verticalGradient(
            listOf(Color(0xFF0A0A0D), Color(0xFF151218), Color(0xFF070709))
        )
        LyricCardTheme.VINYL_MIDNIGHT -> Brush.verticalGradient(
            listOf(Color(0xFF0B1637), Color(0xFF070D21), Color(0xFF040611))
        )
    }

    val borderCol = when (theme) {
        LyricCardTheme.AMBIENT_BLUR -> Color.White.copy(alpha = 0.22f)
        LyricCardTheme.OBSIDIAN_GOLD -> Color(0x88D4AF37)
        LyricCardTheme.VINYL_MIDNIGHT -> Color(0x5538BDF8)
    }

    Box(
        modifier = Modifier
            .width(200.dp)
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(22.dp))
            .background(bgBrush)
            .padding(14.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 18.dp, bottom = 28.dp),
            shape = RoundedCornerShape(16.dp),
            color = when (theme) {
                LyricCardTheme.AMBIENT_BLUR -> Color(0xBB13131F)
                LyricCardTheme.OBSIDIAN_GOLD -> Color(0xFF121116)
                LyricCardTheme.VINYL_MIDNIGHT -> Color(0x55091128)
            },
            border = BorderStroke(1.dp, borderCol)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                if (theme == LyricCardTheme.VINYL_MIDNIGHT) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier
                                    .padding(start = 26.dp)
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF0B0D14))
                            )
                            SongArtwork(coverUri = coverUri, songId = songId, size = 58.dp, shapeRadius = 10.dp)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = title,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = artist,
                            fontSize = 9.sp,
                            color = Color(0xFF93C5FD),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SongArtwork(coverUri = coverUri, songId = songId, size = 34.dp, shapeRadius = 8.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = artist,
                                fontSize = 8.sp,
                                color = if (theme == LyricCardTheme.OBSIDIAN_GOLD) Color(0xFFD4AF37) else Color.White.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Lyric lines preview
                Text(
                    text = lines.joinToString("\n").ifBlank { "…" },
                    fontSize = 12.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = if (theme == LyricCardTheme.VINYL_MIDNIGHT) TextAlign.Center else TextAlign.Start,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(4.dp))
            }
        }

        Text(
            text = "TUNIFY",
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
            color = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
