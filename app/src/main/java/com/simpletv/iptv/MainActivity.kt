package com.simpletv.iptv

import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val CardShape = RoundedCornerShape(14.dp)
private val RowShape = RoundedCornerShape(8.dp)
private val EpgSlotShape = RoundedCornerShape(10.dp)
private val PillShape = RoundedCornerShape(24.dp)

@Immutable
private data class ChannelRowItem(
    val channel: Channel,
    val isFav: Boolean,
    val nowPlaying: String,
    val abbr: String,
    val badgeColor: Color
)

@Immutable
private data class EpgSlotUi(
    val timeRange: String,
    val title: String,
    val isLive: Boolean,
    val progress: Float = 0f,
    val remainingText: String = ""
)

@Immutable
private data class ChannelEpgInfo(
    val nowTitle: String,
    val bannerSubtitle: String,
    val slots: List<EpgSlotUi>
)

/**
 * LOCKED Android TV BringIntoViewSpec for LazyColumn (DO NOT MODIFY — see AGENTS.md):
 * 1. Keeps a 1.15x row lookahead margin at top & bottom of the viewport so adjacent rows are
 *    already composed before D-Pad focus moves onto them.
 * 2. Uses a tight 70ms LinearOutSlowInEasing curve instead of Compose's default ~350ms curve,
 *    giving crisp carbon-smooth TV scrolling with zero rubber-band jitter.
 */
@kotlin.OptIn(ExperimentalFoundationApi::class)
private val TvChannelListBringIntoViewSpec = object : BringIntoViewSpec {
    override val scrollAnimationSpec: AnimationSpec<Float> =
        tween(durationMillis = 70, easing = LinearOutSlowInEasing)

    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float
    ): Float {
        if (containerSize <= 0f) return 0f
        val margin = (size * 1.15f).coerceAtMost(containerSize * 0.25f)
        val topLimit = margin
        val bottomLimit = (containerSize - margin).coerceAtLeast(topLimit + size)
        return when {
            offset < topLimit -> offset - topLimit
            offset + size > bottomLimit -> (offset + size) - bottomLimit
            else -> 0f
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SimpleTvApp()
        }
    }
}

private fun loadStringList(context: Context, key: String): List<String> {
    val raw = context.getSharedPreferences("simpletv_prefs", Context.MODE_PRIVATE)
        .getString(key, "") ?: ""
    return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
}

private fun saveStringList(context: Context, key: String, list: List<String>) {
    context.getSharedPreferences("simpletv_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString(key, list.joinToString("\n"))
        .apply()
}

private fun loadThemeMode(context: Context): AppThemeMode {
    val saved = context.getSharedPreferences("simpletv_prefs", Context.MODE_PRIVATE)
        .getString("theme_mode", AppThemeMode.ESPRESSO.name)
    return runCatching { AppThemeMode.valueOf(saved ?: "") }.getOrDefault(AppThemeMode.ESPRESSO)
}

private fun saveThemeMode(context: Context, mode: AppThemeMode) {
    context.getSharedPreferences("simpletv_prefs", Context.MODE_PRIVATE)
        .edit()
        .putString("theme_mode", mode.name)
        .apply()
}

private fun isOkKeyCode(code: Int): Boolean =
    code == KeyEvent.KEYCODE_DPAD_CENTER ||
        code == KeyEvent.KEYCODE_ENTER ||
        code == KeyEvent.KEYCODE_NUMPAD_ENTER

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun SimpleTvApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var themeMode by remember { mutableStateOf(loadThemeMode(context)) }
    val palette = if (themeMode == AppThemeMode.ESPRESSO) EspressoPalette else CreamPalette

    var allChannels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var epgMap by remember { mutableStateOf<Map<String, List<EpgProgram>>>(emptyMap()) }
    var epgByChannelId by remember { mutableStateOf<Map<String, ChannelEpgInfo>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedCategory by remember { mutableStateOf("Nasional TV") }

    // Held in MutableState containers without reading .value in SimpleTvApp so neither D-Pad focus
    // changes nor toggling Live Preview ever recompose SimpleTvApp or LazyColumn.
    val focusedChannelState = remember { mutableStateOf<Channel?>(null) }
    val previewChannelState = remember { mutableStateOf<Channel?>(null) }

    var playingIndex by remember { mutableStateOf<Int?>(null) }
    var pendingFocusId by remember { mutableStateOf<String?>(null) }
    var initialFocusDone by remember { mutableStateOf(false) }

    var showImportDialog by remember { mutableStateOf(false) }
    var optionsChannel by remember { mutableStateOf<Channel?>(null) }

    // Fresh LazyListState per category avoids 1-frame scroll-clamping jumps when switching tabs.
    val listState = remember(selectedCategory) { LazyListState(0, 0) }
    val rowFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val tabFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    var favoritesList by remember { mutableStateOf(loadStringList(context, "favorites_urls")) }
    var pinnedTopList by remember { mutableStateOf(loadStringList(context, "pinned_top_urls")) }
    val favoritesSet = remember(favoritesList) { favoritesList.toSet() }
    val pinnedTopSet = remember(pinnedTopList) { pinnedTopList.toSet() }

    val categories = remember(allChannels) {
        val base = mutableListOf("Nasional TV", "Favorit", "Indonesia National News", "US News")
        val extras = allChannels.map { it.group }.distinct().filter { it !in base && it != "Lainnya" }
        base.addAll(extras)
        base.add("Semua")
        base
    }

    suspend fun reloadData(forceRefresh: Boolean) {
        coroutineScope {
            val chDeferred = async { PlaylistRepository.loadChannels(context, forceRefresh = forceRefresh) }
            val epgDeferred = async { EpgRepository.loadEpg(context, forceRefresh = forceRefresh) }
            val loadedChannels = chDeferred.await()
            val loadedEpg = epgDeferred.await()
            val precomputedEpg = withContext(Dispatchers.Default) {
                buildEpgSnapshots(loadedChannels, loadedEpg)
            }
            allChannels = loadedChannels
            epgMap = loadedEpg
            epgByChannelId = precomputedEpg
        }
    }

    LaunchedEffect(Unit) {
        reloadData(forceRefresh = false)
        isLoading = false
    }

    // Keep EPG live progress & active show up to date if the app stays open for hours.
    LaunchedEffect(allChannels, epgMap) {
        if (allChannels.isEmpty() || epgMap.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(60_000L)
            val refreshed = withContext(Dispatchers.Default) {
                buildEpgSnapshots(allChannels, epgMap)
            }
            epgByChannelId = refreshed
        }
    }

    LaunchedEffect(allChannels) {
        val validIds = allChannels.map { it.id }.toSet()
        rowFocusRequesters.keys.retainAll(validIds)
    }

    val visibleChannels = remember(allChannels, selectedCategory, favoritesSet, pinnedTopList, pinnedTopSet) {
        val raw = when (selectedCategory) {
            "Semua" -> allChannels.distinctBy { "${it.name.lowercase()}|${it.url}" }
            "Favorit" -> allChannels.filter { it.url in favoritesSet }.distinctBy { it.url }
            else -> allChannels.filter { it.group.equals(selectedCategory, ignoreCase = true) }
        }
        if (pinnedTopList.isEmpty()) raw
        else {
            val pinned = pinnedTopList.mapNotNull { u -> raw.firstOrNull { it.url == u } }
            val rest = raw.filter { it.url !in pinnedTopSet }
            pinned + rest
        }
    }

    val rowItems = remember(visibleChannels, favoritesSet, epgByChannelId) {
        visibleChannels.map { ch ->
            val nowTitle = epgByChannelId[ch.id]?.nowTitle ?: "Siaran Langsung"
            val (abbr, badgeColor) = badgeStyle(ch.name)
            ChannelRowItem(
                channel = ch,
                isFav = ch.url in favoritesSet,
                nowPlaying = nowTitle,
                abbr = abbr,
                badgeColor = badgeColor
            )
        }
    }

    LaunchedEffect(visibleChannels) {
        val cur = focusedChannelState.value
        if (cur == null || visibleChannels.none { it.id == cur.id }) {
            focusedChannelState.value = visibleChannels.firstOrNull()
        }
        if (!initialFocusDone && visibleChannels.isNotEmpty()) {
            initialFocusDone = true
            pendingFocusId = visibleChannels.first().id
        }
    }

    val activePlayIdx = playingIndex
    if (activePlayIdx != null && visibleChannels.isNotEmpty()) {
        PlayerScreen(
            channels = visibleChannels,
            initialIndex = activePlayIdx,
            epgMap = epgMap,
            onBack = { lastWatchedUrl ->
                playingIndex = null
                val match = visibleChannels.firstOrNull { it.url == lastWatchedUrl } ?: visibleChannels.firstOrNull()
                pendingFocusId = match?.id
            }
        )
        return
    }

    LaunchedEffect(pendingFocusId, playingIndex, optionsChannel, showImportDialog, visibleChannels) {
        val targetId = pendingFocusId ?: return@LaunchedEffect
        if (playingIndex != null || optionsChannel != null || showImportDialog) return@LaunchedEffect
        val idx = visibleChannels.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
            val visibleIndices = listState.layoutInfo.visibleItemsInfo.map { it.index }
            if (idx !in visibleIndices) {
                listState.scrollToItem(idx)
            }
            withFrameNanos { }
            rowFocusRequesters[targetId]?.let { req ->
                try {
                    req.requestFocus()
                } catch (_: Exception) {
                }
            }
            focusedChannelState.value = visibleChannels[idx]
        }
        pendingFocusId = null
    }

    val moveFocusToChannelList: () -> Boolean = {
        if (rowItems.isNotEmpty()) {
            val targetIdx = listState.firstVisibleItemIndex.coerceIn(0, rowItems.lastIndex)
            val targetId = rowItems[targetIdx].channel.id
            val req = rowFocusRequesters[targetId]
            if (req != null) {
                try {
                    req.requestFocus()
                    true
                } catch (_: Exception) {
                    false
                }
            } else {
                pendingFocusId = targetId
                true
            }
        } else {
            true
        }
    }

    val moveFocusToActiveTab: () -> Boolean = {
        val req = tabFocusRequesters[selectedCategory]
        if (req != null) {
            try {
                req.requestFocus()
                true
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bgGradient)
    ) {
        // Lightweight static radial ambient glows matching Dual Mode design (zero blur/animation).
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r1 = size.maxDimension * 0.52f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.ambientTopRight, Color.Transparent),
                    center = Offset(size.width * 0.78f, size.height * 0.25f),
                    radius = r1
                ),
                center = Offset(size.width * 0.78f, size.height * 0.25f),
                radius = r1
            )
            val r2 = size.maxDimension * 0.48f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.ambientBottomLeft, Color.Transparent),
                    center = Offset(size.width * 0.18f, size.height * 0.85f),
                    radius = r2
                ),
                center = Offset(size.width * 0.18f, size.height * 0.85f),
                radius = r2
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 44.dp, vertical = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "ShellaTV",
                        color = palette.textPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (cat in categories) {
                            key(cat) {
                                val tabReq = tabFocusRequesters.getOrPut(cat) { FocusRequester() }
                                val label = if (cat == "Indonesia National News") "Berita ID" else cat
                                CreamPill(
                                    label = label,
                                    selected = selectedCategory == cat,
                                    palette = palette,
                                    modifier = Modifier.focusRequester(tabReq),
                                    onDownKey = moveFocusToChannelList,
                                    onClick = {
                                        if (selectedCategory != cat) {
                                            selectedCategory = cat
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CreamPill(
                        label = "+ Tambah Playlist",
                        selected = false,
                        palette = palette,
                        onDownKey = moveFocusToChannelList,
                        onClick = { showImportDialog = true }
                    )
                    CreamPill(
                        label = if (isLoading) "Memuat..." else "Refresh",
                        selected = false,
                        palette = palette,
                        onDownKey = moveFocusToChannelList,
                        onClick = {
                            if (!isLoading) {
                                scope.launch {
                                    isLoading = true
                                    reloadData(forceRefresh = true)
                                    isLoading = false
                                }
                            }
                        }
                    )
                    CreamPill(
                        label = if (themeMode == AppThemeMode.ESPRESSO) "🌙 Gelap" else "☀ Terang",
                        selected = false,
                        palette = palette,
                        onDownKey = moveFocusToChannelList,
                        onClick = {
                            val next = if (themeMode == AppThemeMode.ESPRESSO) {
                                AppThemeMode.CREAM
                            } else {
                                AppThemeMode.ESPRESSO
                            }
                            themeMode = next
                            saveThemeMode(context, next)
                        }
                    )
                    WibClockPill(palette = palette)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (isLoading && rowItems.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.accent)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(0.34f)
                            .fillMaxHeight()
                            .background(palette.cardBg, CardShape)
                            .border(1.dp, palette.cardBorder, CardShape)
                            .clip(CardShape)
                    ) {
                        if (rowItems.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Belum ada channel di kategori ini.\nTahan OK pada channel untuk menambah ke Favorit.",
                                    color = palette.textMuted,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        } else {
                            CompositionLocalProvider(LocalBringIntoViewSpec provides TvChannelListBringIntoViewSpec) {
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(top = 6.dp, bottom = 18.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    itemsIndexed(
                                        items = rowItems,
                                        key = { _, item -> item.channel.id },
                                        contentType = { _, _ -> "channel_row" }
                                    ) { index, item ->
                                        val req = rowFocusRequesters.getOrPut(item.channel.id) { FocusRequester() }
                                        ChannelListRow(
                                            number = index + 1,
                                            item = item,
                                            palette = palette,
                                            focusRequester = req,
                                            onUpFromTop = if (index == 0) moveFocusToActiveTab else null,
                                            onFocused = { focusedChannelState.value = item.channel },
                                            onClick = {
                                                if (previewChannelState.value?.url == item.channel.url) {
                                                    previewChannelState.value = null
                                                    playingIndex = index
                                                } else {
                                                    previewChannelState.value = item.channel
                                                }
                                            },
                                            onLongClick = { optionsChannel = item.channel }
                                        )
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(22.dp)
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, palette.listFadeEnd)
                                        )
                                    )
                            )
                        }
                    }

                    RightGuidePane(
                        modifier = Modifier
                            .weight(0.66f)
                            .fillMaxHeight(),
                        palette = palette,
                        focusedChannelState = focusedChannelState,
                        fallbackChannel = visibleChannels.firstOrNull(),
                        previewChannelState = previewChannelState,
                        epgByChannelId = epgByChannelId
                    )
                }
            }
        }
    }

    if (showImportDialog) {
        ImportPlaylistDialog(
            palette = palette,
            getCustomPlaylists = { PlaylistRepository.getCustomPlaylists(context) },
            onPlaylistAdded = { name, url ->
                PlaylistRepository.addCustomPlaylist(context, name, url)
                scope.launch(Dispatchers.Main) {
                    isLoading = true
                    reloadData(forceRefresh = true)
                    isLoading = false
                }
            },
            onPlaylistDeleted = { url ->
                PlaylistRepository.removeCustomPlaylist(context, url)
                scope.launch(Dispatchers.Main) {
                    isLoading = true
                    reloadData(forceRefresh = true)
                    isLoading = false
                }
            },
            onDismiss = { showImportDialog = false }
        )
    }

    optionsChannel?.let { ch ->
        ChannelOptionsDialog(
            channel = ch,
            isFav = ch.url in favoritesSet,
            palette = palette,
            onToggleFav = {
                val updated = if (ch.url in favoritesSet) {
                    favoritesList.filter { it != ch.url }
                } else {
                    favoritesList + ch.url
                }
                favoritesList = updated
                saveStringList(context, "favorites_urls", updated)
                optionsChannel = null
                pendingFocusId = ch.id
            },
            onPinToTop = {
                val updated = listOf(ch.url) + pinnedTopList.filter { it != ch.url }
                pinnedTopList = updated
                saveStringList(context, "pinned_top_urls", updated)
                optionsChannel = null
                pendingFocusId = ch.id
                scope.launch { listState.scrollToItem(0) }
            },
            onDismiss = {
                optionsChannel = null
                pendingFocusId = ch.id
            }
        )
    }
}

@Composable
private fun WibClockPill(palette: ShellaPalette) {
    var timeText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("Asia/Jakarta")
        }
        while (true) {
            timeText = "${fmt.format(Date())} WIB"
            delay(30_000L)
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .background(palette.pillBg, PillShape)
            .border(1.dp, palette.pillBorder, PillShape)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = timeText.ifBlank { "--:-- WIB" },
            color = palette.textMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

private fun buildEpgSnapshots(
    channels: List<Channel>,
    epgMap: Map<String, List<EpgProgram>>
): Map<String, ChannelEpgInfo> {
    if (channels.isEmpty()) return emptyMap()
    val nowMs = System.currentTimeMillis()
    val out = HashMap<String, ChannelEpgInfo>(channels.size * 2)
    for (ch in channels) {
        val epgKey = ch.id.substringBeforeLast("_")
        val progs = epgMap[epgKey].orEmpty()
        val cur = findCurrentProgram(progs, nowMs)
        val nowTitle = cur?.title ?: "Siaran Langsung"
        val bannerSub = cur?.let { "${it.title} • ${it.timeRangeWib()}" } ?: "Siaran Langsung"
        val slots = ArrayList<EpgSlotUi>(3)
        for (p in progs) {
            if (p.stopMs >= nowMs) {
                val isLive = p.isLive(nowMs)
                val progress = if (isLive) p.progress(nowMs) else 0f
                val remText = if (isLive && p.stopMs > nowMs) {
                    val mins = ((p.stopMs - nowMs) / 60_000L).coerceAtLeast(1L)
                    "Sisa $mins mnt"
                } else {
                    ""
                }
                slots.add(EpgSlotUi(p.timeRangeWib(), p.title, isLive, progress, remText))
                if (slots.size == 3) break
            }
        }
        out[ch.id] = ChannelEpgInfo(
            nowTitle = nowTitle,
            bannerSubtitle = bannerSub,
            slots = slots
        )
    }
    return out
}

@Composable
private fun RightGuidePane(
    modifier: Modifier,
    palette: ShellaPalette,
    focusedChannelState: State<Channel?>,
    fallbackChannel: Channel?,
    previewChannelState: State<Channel?>,
    epgByChannelId: Map<String, ChannelEpgInfo>
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.64f)
                .background(Color(0xFF14100E), CardShape)
                .border(1.dp, palette.cardBorder, CardShape)
                .clip(CardShape)
        ) {
            PreviewVideoSurface(previewChannelState = previewChannelState)
            PreviewOverlayInfo(
                focusedChannelState = focusedChannelState,
                fallbackChannel = fallbackChannel,
                previewChannelState = previewChannelState,
                epgByChannelId = epgByChannelId
            )
        }

        EpgScheduleBox(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.36f),
            palette = palette,
            focusedChannelState = focusedChannelState,
            fallbackChannel = fallbackChannel,
            epgByChannelId = epgByChannelId
        )
    }
}

@Composable
private fun PreviewVideoSurface(previewChannelState: State<Channel?>) {
    val previewChannel = previewChannelState.value
    if (previewChannel != null) {
        AutoPreviewPlayer(channel = previewChannel)
    } else {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Tekan OK 1x untuk Preview • OK 2x untuk Fullscreen",
                color = Color(0xFFFDE68A),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun BoxScope.PreviewOverlayInfo(
    focusedChannelState: State<Channel?>,
    fallbackChannel: Channel?,
    previewChannelState: State<Channel?>,
    epgByChannelId: Map<String, ChannelEpgInfo>
) {
    val active = focusedChannelState.value ?: fallbackChannel ?: return
    val previewChannel = previewChannelState.value
    val epgInfo = epgByChannelId[active.id]
    val (abbr, badgeColor) = remember(active.name) { badgeStyle(active.name) }

    Row(
        modifier = Modifier
            .align(Alignment.TopStart)
            .fillMaxWidth()
            .padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (previewChannel != null) "● LIVE PREVIEW" else "PREVIEW SIAP",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier
                .background(
                    if (previewChannel != null) Color(0xFFDC2626) else Color(0xFF786B59),
                    RoundedCornerShape(6.dp)
                )
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
        Text(
            text = if (previewChannel?.url == active.url) {
                "Tekan OK lagi: Fullscreen"
            } else {
                "OK: Preview • Tahan OK: Opsi"
            },
            color = Color(0xFFF5EFE6),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .background(Color(0xCC1C1917), RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }

    Row(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .background(PreviewScrimGradient)
            .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ChannelLogoBadge(
            logoUrl = active.logoUrl,
            abbr = abbr,
            badgeColor = badgeColor,
            size = 34.dp
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = active.name,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = epgInfo?.bannerSubtitle ?: "Siaran Langsung",
                color = Color(0xFFFDE68A),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EpgScheduleBox(
    modifier: Modifier,
    palette: ShellaPalette,
    focusedChannelState: State<Channel?>,
    fallbackChannel: Channel?,
    epgByChannelId: Map<String, ChannelEpgInfo>
) {
    val rawActive = focusedChannelState.value ?: fallbackChannel
    var settledChannel by remember { mutableStateOf(rawActive) }

    LaunchedEffect(rawActive) {
        if (settledChannel == null) {
            settledChannel = rawActive
        } else {
            delay(55)
            settledChannel = rawActive
        }
    }

    val active = settledChannel ?: rawActive
    Box(
        modifier = modifier
            .background(palette.cardBg, CardShape)
            .border(1.dp, palette.cardBorder, CardShape)
            .padding(14.dp)
    ) {
        if (active == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                Text("Pilih channel untuk melihat jadwal acara.", color = palette.textMuted, fontSize = 13.sp)
            }
            return@Box
        }

        val slots = epgByChannelId[active.id]?.slots.orEmpty()

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "JADWAL ACARA (EPG • WIB)",
                    color = palette.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = active.name,
                    color = palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (slots.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = "Jadwal EPG belum tersedia untuk channel ini.",
                        color = palette.textMuted,
                        fontSize = 13.sp
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (slot in slots) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(if (slot.isLive) palette.epgLiveBg else palette.epgSlotBg, EpgSlotShape)
                                .border(
                                    width = 1.dp,
                                    color = if (slot.isLive) palette.accent else palette.cardBorder,
                                    shape = EpgSlotShape
                                )
                                .padding(10.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = slot.timeRange,
                                    color = if (slot.isLive) palette.accent else palette.textMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                if (slot.isLive) {
                                    Text(
                                        text = "LIVE",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier
                                            .background(palette.accent, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }

                            if (slot.isLive) {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(palette.epgProgressTrack)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(slot.progress.coerceIn(0.02f, 1f))
                                                .fillMaxHeight()
                                                .background(palette.accent)
                                        )
                                    }
                                    if (slot.remainingText.isNotEmpty()) {
                                        Text(
                                            text = slot.remainingText,
                                            color = palette.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            Text(
                                text = slot.title,
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelOptionsDialog(
    channel: Channel,
    isFav: Boolean,
    palette: ShellaPalette,
    onToggleFav: () -> Unit,
    onPinToTop: () -> Unit,
    onDismiss: () -> Unit
) {
    var armedByFreshPress by remember(channel.id) { mutableStateOf(false) }
    val firstOptionFocus = remember { FocusRequester() }

    LaunchedEffect(channel.id) {
        withFrameNanos { }
        try {
            firstOptionFocus.requestFocus()
        } catch (_: Exception) {
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(400.dp)
                .background(palette.dialogBg, CardShape)
                .border(2.dp, palette.dialogBorder, CardShape)
                .onPreviewKeyEvent { ev ->
                    val code = ev.nativeKeyEvent.keyCode
                    if (isOkKeyCode(code)) {
                        when (ev.type) {
                            KeyEventType.KeyDown -> {
                                if (ev.nativeKeyEvent.repeatCount == 0) {
                                    armedByFreshPress = true
                                    false
                                } else {
                                    !armedByFreshPress
                                }
                            }
                            KeyEventType.KeyUp -> {
                                if (!armedByFreshPress) {
                                    true
                                } else {
                                    false
                                }
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = channel.name,
                color = palette.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Pilih aksi untuk channel ini:",
                color = palette.textMuted,
                fontSize = 13.sp
            )

            CreamPill(
                label = if (isFav) "★ Hapus dari Favorit" else "☆ Tambah ke Favorit",
                selected = isFav,
                palette = palette,
                fullWidth = true,
                modifier = Modifier.focusRequester(firstOptionFocus),
                onClick = onToggleFav
            )
            CreamPill(
                label = "⬆ Pindahkan ke Atas",
                selected = false,
                palette = palette,
                fullWidth = true,
                onClick = onPinToTop
            )
            CreamPill(
                label = "Tutup",
                selected = false,
                palette = palette,
                fullWidth = true,
                onClick = onDismiss
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun AutoPreviewPlayer(channel: Channel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isBuffering by remember(channel.url) { mutableStateOf(true) }
    var previewError by remember(channel.url) { mutableStateOf<String?>(null) }

    val dataSourceFactory = remember {
        OkHttpDataSource.Factory(NetworkClient.okHttp)
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    LaunchedEffect(channel.url) {
        isBuffering = true
        previewError = null
        val headers = mutableMapOf<String, String>()
        headers["User-Agent"] = channel.userAgent.ifBlank {
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 VLC/3.0.20"
        }
        if (channel.referer.isNotBlank()) headers["Referer"] = channel.referer
        dataSourceFactory.setDefaultRequestProperties(headers)

        exoPlayer.setMediaItem(MediaItem.fromUri(channel.url))
        exoPlayer.playWhenReady = true
        exoPlayer.prepare()
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val playerListener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> isBuffering = true
                    Player.STATE_READY -> {
                        isBuffering = false
                        previewError = null
                    }
                    Player.STATE_IDLE, Player.STATE_ENDED -> isBuffering = false
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                previewError = "Preview gangguan (${error.errorCodeName}) • OK untuk Fullscreen"
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> exoPlayer.play()
                else -> Unit
            }
        }
        exoPlayer.addListener(playerListener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.removeListener(playerListener)
            exoPlayer.release()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    keepScreenOn = true
                    player = exoPlayer
                }
            },
            update = { view -> view.player = exoPlayer },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize()
        )

        val statusLabel = previewError ?: if (isBuffering) "Memuat stream..." else null
        if (statusLabel != null) {
            Text(
                text = statusLabel,
                color = if (previewError != null) Color(0xFFFCA5A5) else Color(0xFFFDE68A),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xCC14100E), RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

private fun findCurrentProgram(progs: List<EpgProgram>?, nowMs: Long = System.currentTimeMillis()): EpgProgram? {
    if (progs.isNullOrEmpty()) return null
    return progs.firstOrNull { it.isLive(nowMs) } ?: progs.firstOrNull { it.startMs >= nowMs }
}

@Composable
private fun ChannelListRow(
    number: Int,
    item: ChannelRowItem,
    palette: ShellaPalette,
    focusRequester: FocusRequester,
    onUpFromTop: (() -> Boolean)? = null,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var okDownFresh by remember { mutableStateOf(false) }
    var longPressTriggered by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .background(if (focused) palette.rowFocusedBg else palette.rowBg, RowShape)
            .then(
                if (focused) Modifier.border(2.dp, palette.rowFocusedBorder, RowShape)
                else Modifier
            )
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                focused = state.isFocused
                if (!state.isFocused) {
                    okDownFresh = false
                    longPressTriggered = false
                } else {
                    onFocused()
                }
            }
            .onPreviewKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                if (code == KeyEvent.KEYCODE_DPAD_UP && ev.type == KeyEventType.KeyDown && onUpFromTop != null) {
                    return@onPreviewKeyEvent onUpFromTop()
                }
                if (isOkKeyCode(code)) {
                    when (ev.type) {
                        KeyEventType.KeyDown -> {
                            val rep = ev.nativeKeyEvent.repeatCount
                            if (rep == 0) {
                                okDownFresh = true
                                longPressTriggered = false
                            } else if (okDownFresh && !longPressTriggered && (ev.nativeKeyEvent.isLongPress || rep >= 5)) {
                                longPressTriggered = true
                                onLongClick()
                            }
                            true
                        }
                        KeyEventType.KeyUp -> {
                            val shouldClick = okDownFresh && !longPressTriggered
                            okDownFresh = false
                            longPressTriggered = false
                            if (shouldClick) onClick()
                            true
                        }
                        else -> true
                    }
                } else {
                    false
                }
            }
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = number.toString().padStart(2, '0'),
            color = if (focused) palette.accent else palette.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
        ChannelLogoBadge(
            logoUrl = item.channel.logoUrl,
            abbr = item.abbr,
            badgeColor = item.badgeColor,
            size = 30.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = if (item.isFav) "★ ${item.channel.name}" else item.channel.name,
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.nowPlaying,
                color = palette.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ImportPlaylistDialog(
    palette: ShellaPalette,
    getCustomPlaylists: () -> List<CustomPlaylist>,
    onPlaylistAdded: (name: String, url: String) -> Unit,
    onPlaylistDeleted: (url: String) -> Unit,
    onDismiss: () -> Unit
) {
    val server = remember {
        PhoneImportServer(
            port = 8787,
            getCustomPlaylists = getCustomPlaylists,
            onPlaylistAdded = onPlaylistAdded,
            onPlaylistDeleted = onPlaylistDeleted
        )
    }
    val localIp = remember { server.getLocalIpAddress() }
    val importUrl = remember(localIp) { "http://$localIp:8787" }
    val qrBitmap = remember(importUrl) { generateQrBitmap(importUrl, 240) }
    val closeFocus = remember { FocusRequester() }

    DisposableEffect(Unit) {
        server.start()
        onDispose { server.stop() }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        try {
            closeFocus.requestFocus()
        } catch (_: Exception) {
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Row(
            modifier = Modifier
                .width(600.dp)
                .background(palette.dialogBg, CardShape)
                .border(2.dp, palette.dialogBorder, CardShape)
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (qrBitmap != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(168.dp)
                            .background(Color.White, RoundedCornerShape(12.dp))
                            .border(1.dp, palette.cardBorder, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "QR Code Import Playlist",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Text(
                        text = "Scan pakai kamera HP",
                        color = palette.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Tambah & Kelola Playlist",
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black
                )
                Text("1. Pastikan HP & TV di Wi-Fi yang sama.", color = palette.textPrimary, fontSize = 13.sp)
                Text("2. Scan QR di samping atau buka alamat ini:", color = palette.textPrimary, fontSize = 13.sp)
                Text(
                    text = importUrl,
                    color = palette.accent,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black
                )
                Text(
                    text = "3. Tambah URL M3U atau hapus playlist tambahan langsung dari browser HP.",
                    color = palette.textMuted,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                CreamPill(
                    label = "Tutup",
                    selected = true,
                    palette = palette,
                    fullWidth = true,
                    modifier = Modifier.focusRequester(closeFocus),
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
fun CreamPill(
    label: String,
    selected: Boolean,
    palette: ShellaPalette,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = false,
    onDownKey: (() -> Boolean)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var okPressedFresh by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    val bg = when {
        focused -> palette.accent
        selected -> palette.pillSelectedBg
        else -> palette.pillBg
    }
    val textColor = when {
        focused -> Color.White
        selected -> palette.pillSelectedText
        else -> palette.textPrimary
    }
    val borderColor = if (focused || selected) palette.accent else palette.pillBorder
    val borderWidth = if (focused) 2.dp else 1.dp

    Box(
        contentAlignment = if (fullWidth) Alignment.CenterStart else Alignment.Center,
        modifier = modifier
            .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
            .background(bg, PillShape)
            .border(borderWidth, borderColor, PillShape)
            .onFocusChanged { state ->
                focused = state.isFocused
                if (!state.isFocused) okPressedFresh = false
            }
            .onKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                if (code == KeyEvent.KEYCODE_DPAD_DOWN && ev.type == KeyEventType.KeyDown && onDownKey != null) {
                    return@onKeyEvent onDownKey()
                }
                if (isOkKeyCode(code)) {
                    when (ev.type) {
                        KeyEventType.KeyDown -> {
                            if (ev.nativeKeyEvent.repeatCount == 0) {
                                okPressedFresh = true
                            }
                            true
                        }
                        KeyEventType.KeyUp -> {
                            val trigger = okPressedFresh
                            okPressedFresh = false
                            if (trigger) onClick()
                            true
                        }
                        else -> true
                    }
                } else {
                    false
                }
            }
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 15.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}
