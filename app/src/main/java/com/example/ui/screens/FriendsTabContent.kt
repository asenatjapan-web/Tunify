package com.example.ui.screens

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.model.FriendRequestModel
import com.example.model.FriendUiItem
import com.example.model.FriendsState
import com.example.model.PublicUserProfile
import com.example.model.UserProfile
import com.example.util.LocalAppLanguage
import com.example.util.appStrings
import com.example.util.rememberSocialUpdateCopy

@Composable
fun FriendsTabContent(
    userProfile: UserProfile,
    friendsState: FriendsState,
    onSearchQueryChange: (String) -> Unit,
    onSearchFriends: () -> Unit,
    onAddFriendDirectly: (PublicUserProfile) -> Unit = {},
    onSendFriendRequest: (PublicUserProfile) -> Unit,
    onAcceptRequest: (FriendRequestModel) -> Unit,
    onDeclineOrCancelRequest: (String) -> Unit,
    onRemoveFriend: (String) -> Unit,
    onToggleShareListeningStatus: (Boolean) -> Unit,
    onUpdateHandle: (String) -> Unit,
    onClearFeedback: () -> Unit,
    onOpenUserProfile: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val language = LocalAppLanguage.current
    val copy = rememberSocialUpdateCopy(language)
    val strings = appStrings()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current

    var showHandleDialog by remember { mutableStateOf(false) }
    var handleDraft by remember { mutableStateOf("") }
    var pendingRemoveProfile by remember { mutableStateOf<PublicUserProfile?>(null) }

    LaunchedEffect(friendsState.statusMessage, friendsState.errorMessage) {
        val msg = friendsState.statusMessage ?: friendsState.errorMessage
        if (!msg.isNullOrBlank()) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            onClearFeedback()
        }
    }

    val myDir = friendsState.myDirectoryProfile
    val friendUids = remember(friendsState.friends) {
        friendsState.friends.map { it.friendUid }.toSet()
    }
    val filteredCommunityUsers = remember(friendsState.communityUsers, friendsState.searchQuery) {
        val q = friendsState.searchQuery.trim()
        if (q.isBlank()) {
            friendsState.communityUsers
        } else {
            friendsState.communityUsers.filter { user ->
                user.displayName.contains(q, ignoreCase = true) ||
                    user.handle.contains(q, ignoreCase = true) ||
                    user.inviteCode.contains(q, ignoreCase = true) ||
                    user.emailMasked.contains(q, ignoreCase = true) ||
                    (user.shareListeningStatus && user.nowPlayingTitle.contains(q, ignoreCase = true))
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("friends_tab_content"),
        contentPadding = PaddingValues(bottom = 132.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. My Friend Identity & Live Sharing Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = (myDir?.uid ?: userProfile.id).isNotBlank()) {
                        val myUid = myDir?.uid?.ifBlank { userProfile.id } ?: userProfile.id
                        if (myUid.isNotBlank()) onOpenUserProfile(myUid)
                    }
                    .testTag("friends_my_card")
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FriendAvatar(
                            avatarUrl = myDir?.avatarUrl?.ifBlank { userProfile.avatarUri } ?: userProfile.avatarUri,
                            name = myDir?.displayName ?: userProfile.displayName,
                            size = 48.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = myDir?.displayName?.ifBlank { userProfile.displayName } ?: userProfile.displayName,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "@${myDir?.handle?.ifBlank { "..." } ?: "..."}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                        IconButton(
                            onClick = {
                                handleDraft = myDir?.handle.orEmpty()
                                showHandleDialog = true
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("edit_friend_handle_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = copy.friendsEditHandleBtn,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Invite Code Pill + Copy
                    val code = myDir?.inviteCode.orEmpty()
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = copy.friendsInviteCodeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = code.ifBlank { "..." },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    if (code.isNotBlank()) {
                                        clipboard.setText(AnnotatedString(code))
                                        Toast.makeText(context, copy.friendsCopiedToast, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.testTag("copy_invite_code_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = copy.friendsCopyCodeBtn,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = copy.friendsCopyCodeBtn,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Live Listening Status Opt-In Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = copy.friendsShareListeningToggle,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                            Text(
                                text = copy.friendsShareListeningDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = myDir?.shareListeningStatus ?: true,
                            onCheckedChange = onToggleShareListeningStatus,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("toggle_share_listening_status")
                        )
                    }
                }
            }
        }

        // 2. Search & Add Friends Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = friendsState.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = {
                        Text(
                            text = copy.communityQuickFilterPlaceholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingIcon = {
                        if (friendsState.searchQuery.isNotBlank()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(Icons.Default.Close, contentDescription = null)
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            onSearchFriends()
                        }
                    ),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("friends_search_input")
                )

                Button(
                    onClick = {
                        focusManager.clearFocus()
                        onSearchFriends()
                    },
                    enabled = !friendsState.isSearching && friendsState.searchQuery.trim().length >= 2,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .height(54.dp)
                        .testTag("friends_search_btn")
                ) {
                    if (friendsState.isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(copy.friendsSearchBtn, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 3. Server Search Results (when explicitly queried)
        if (friendsState.searchResults.isNotEmpty()) {
            item {
                Text(
                    text = copy.friendsSearchResultsTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            items(friendsState.searchResults, key = { "search_${it.uid}" }) { candidate ->
                val isFriend = friendUids.contains(candidate.uid)
                CommunityUserDirectoryRow(
                    candidate = candidate,
                    isFriend = isFriend,
                    isBusy = friendsState.isActionBusy,
                    copy = copy,
                    onOpenProfile = { onOpenUserProfile(candidate.uid) },
                    onAddFriend = { onAddFriendDirectly(candidate) },
                    onRequestRemoveFriend = { pendingRemoveProfile = candidate },
                    modifier = Modifier.testTag("search_user_card_${candidate.uid}")
                )
            }
        } else if (friendsState.searchQuery.trim().length >= 2 &&
            !friendsState.isSearching &&
            filteredCommunityUsers.isEmpty()
        ) {
            item {
                Text(
                    text = copy.friendsNoUsersFound,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        // 4. Incoming Friend Requests
        if (friendsState.incomingRequests.isNotEmpty()) {
            item {
                Text(
                    text = copy.friendsIncomingTitle(friendsState.incomingRequests.size),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(friendsState.incomingRequests, key = { "in_${it.id}" }) { req ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FriendAvatar(avatarUrl = req.fromAvatar, name = req.fromName, size = 46.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = req.fromName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (req.fromHandle.isNotBlank()) {
                                Text(
                                    text = "@${req.fromHandle}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        IconButton(
                            onClick = { onDeclineOrCancelRequest(req.id) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("decline_friend_req_${req.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = copy.friendsDeclineBtn,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = { onAcceptRequest(req) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(42.dp)
                                .testTag("accept_friend_req_${req.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(copy.friendsAcceptBtn, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 5. Outgoing Pending Requests
        if (friendsState.outgoingRequests.isNotEmpty()) {
            item {
                Text(
                    text = copy.friendsOutgoingTitle(friendsState.outgoingRequests.size),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(friendsState.outgoingRequests, key = { "out_${it.id}" }) { req ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FriendAvatar(avatarUrl = req.toAvatar, name = req.toName, size = 38.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = req.toName,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1
                            )
                            Text(
                                text = copy.friendsRequestedBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { onDeclineOrCancelRequest(req.id) },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(copy.friendsCancelReqBtn, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 6. Auto-Listed Community Directory ("All Tunify Users / مستخدمو Tunify")
        item {
            Column(modifier = Modifier.padding(top = 6.dp)) {
                Text(
                    text = copy.communityUsersTitle(filteredCommunityUsers.size),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color.White
                )
                Text(
                    text = copy.communityUsersSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (friendsState.isCommunityLoading && filteredCommunityUsers.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.5.dp
                    )
                }
            }
        } else if (filteredCommunityUsers.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = copy.communityEmptyTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = copy.communityEmptyDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(filteredCommunityUsers, key = { "community_${it.uid}" }) { candidate ->
                val isFriend = friendUids.contains(candidate.uid)
                CommunityUserDirectoryRow(
                    candidate = candidate,
                    isFriend = isFriend,
                    isBusy = friendsState.isActionBusy,
                    copy = copy,
                    onOpenProfile = { onOpenUserProfile(candidate.uid) },
                    onAddFriend = { onAddFriendDirectly(candidate) },
                    onRequestRemoveFriend = { pendingRemoveProfile = candidate },
                    modifier = Modifier.testTag("community_user_card_${candidate.uid}")
                )
            }
        }

        // 7. Your Added Friends & Live Listening Activity
        if (friendsState.friends.isNotEmpty() || filteredCommunityUsers.isEmpty()) {
            item {
                Text(
                    text = copy.friendsListTitle(friendsState.friends.size),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color.White,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }

        if (friendsState.friends.isEmpty() && filteredCommunityUsers.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(64.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Group,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = copy.friendsEmptyTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = copy.friendsEmptyDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(friendsState.friends, key = { "friend_${it.friendUid}" }) { friendItem ->
                val prof = friendItem.profile
                val isListening = prof.shareListeningStatus && prof.playingNow && prof.nowPlayingTitle.isNotBlank()

                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ),
                    border = if (isListening) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenUserProfile(friendItem.friendUid) }
                        .testTag("friend_card_${friendItem.friendUid}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            FriendAvatar(
                                avatarUrl = prof.avatarUrl,
                                name = prof.displayName,
                                size = 52.dp
                            )
                            if (isListening) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFF10B981),
                                    modifier = Modifier
                                        .size(16.dp)
                                        .align(Alignment.BottomEnd)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Headphones,
                                        contentDescription = null,
                                        tint = Color.Black,
                                        modifier = Modifier.padding(3.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = prof.displayName,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (prof.handle.isNotBlank()) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "@${prof.handle}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(5.dp))

                            if (isListening) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Equalizer,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        val songLine = if (prof.nowPlayingArtist.isNotBlank()) {
                                            "${copy.friendsListeningNowPrefix} ${prof.nowPlayingTitle} • ${prof.nowPlayingArtist}"
                                        } else {
                                            "${copy.friendsListeningNowPrefix} ${prof.nowPlayingTitle}"
                                        }
                                        Text(
                                            text = songLine,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = if (prof.shareListeningStatus) copy.friendsIdleStatus else copy.friendsPrivacyHiddenStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }

                        IconButton(
                            onClick = { pendingRemoveProfile = prof },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("remove_friend_btn_${friendItem.friendUid}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PersonRemove,
                                contentDescription = copy.friendsRemoveBtn,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showHandleDialog) {
        AlertDialog(
            onDismissRequest = { showHandleDialog = false },
            title = { Text(copy.friendsEditHandleTitle, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = handleDraft,
                    onValueChange = { handleDraft = it },
                    label = { Text(copy.friendsEditHandleLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateHandle(handleDraft)
                        showHandleDialog = false
                    }
                ) {
                    Text(strings.saveChanges)
                }
            },
            dismissButton = {
                TextButton(onClick = { showHandleDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    pendingRemoveProfile?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemoveProfile = null },
            title = { Text(copy.friendsRemoveConfirmTitle, fontWeight = FontWeight.Bold) },
            text = { Text(copy.friendsRemoveConfirmBody(target.displayName)) },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveFriend(target.uid)
                        pendingRemoveProfile = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(copy.friendsRemoveBtn)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveProfile = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@Composable
private fun CommunityUserDirectoryRow(
    candidate: PublicUserProfile,
    isFriend: Boolean,
    isBusy: Boolean,
    copy: com.example.util.TunifySocialUpdateCopy,
    onOpenProfile: () -> Unit,
    onAddFriend: () -> Unit,
    onRequestRemoveFriend: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isListening = candidate.shareListeningStatus &&
        candidate.playingNow &&
        candidate.nowPlayingTitle.isNotBlank()

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        border = if (isListening) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f))
        } else null,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenProfile)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                FriendAvatar(
                    avatarUrl = candidate.avatarUrl,
                    name = candidate.displayName,
                    size = 48.dp
                )
                if (isListening) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF10B981),
                        modifier = Modifier
                            .size(16.dp)
                            .align(Alignment.BottomEnd)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Headphones,
                            contentDescription = null,
                            tint = Color.Black,
                            modifier = Modifier.padding(3.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = candidate.displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val metaParts = buildList {
                    if (candidate.handle.isNotBlank()) add("@${candidate.handle}")
                    if (candidate.emailMasked.isNotBlank()) add(candidate.emailMasked)
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (isListening) {
                    Spacer(modifier = Modifier.height(4.dp))
                    val songLine = if (candidate.nowPlayingArtist.isNotBlank()) {
                        "${copy.friendsListeningNowPrefix} ${candidate.nowPlayingTitle} • ${candidate.nowPlayingArtist}"
                    } else {
                        "${copy.friendsListeningNowPrefix} ${candidate.nowPlayingTitle}"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Equalizer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = songLine,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (isFriend) {
                OutlinedButton(
                    onClick = onRequestRemoveFriend,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        contentColor = MaterialTheme.colorScheme.primary
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("friend_badge_btn_${candidate.uid}")
                ) {
                    Text(
                        text = copy.communityFriendBadge,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1
                    )
                }
            } else {
                Button(
                    onClick = onAddFriend,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("add_friend_one_tap_${candidate.uid}")
                ) {
                    Icon(
                        imageVector = Icons.Default.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = copy.friendsAddBtn,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun FriendAvatar(
    avatarUrl: String?,
    name: String,
    size: androidx.compose.ui.unit.Dp
) {
    var failed by remember(avatarUrl) { mutableStateOf(false) }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(size)
    ) {
        if (!avatarUrl.isNullOrBlank() && !failed) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.secondary
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = name.trim().take(1).uppercase().ifBlank { "T" },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}
