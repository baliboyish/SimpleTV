package com.simpletv.iptv

import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CreamGradient = Brush.verticalGradient(
    colors = listOf(Color(0xFFFFF8EE), Color(0xFFEFE3D0), Color(0xFFDECAB0))
)
private val IvoryCard = Color(0xCCFFFDF9)
private val LatteSurface = Color(0x99FAF5EC)
private val CreamBorder = Color(0xBFD6C7B2)
private val EspressoText = Color(0xFF1F1D1A)
private val MochaMuted = Color(0xFF6B5E4E)
private val CaramelAccent = Color(0xFFB45309)
private val CaramelSoft = Color(0xFFFEF3C7)
private val SelectedRowBg = Color(0xFFF3E8D6)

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

@Composable
fun SimpleTvApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var allChannels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var epgMap by remember { mutableStateOf<Map<String, List<EpgProgram>>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedCategory by remember { mutableStateOf("Nasional TV") }
    var focusedChannel by remember { mutableStateOf<Channel?>(null) }
    var previewChannel by remember { mutableStateOf<Channel?>(null) }
    var playingIndex by remember { mutableStateOf<Int?>(null) }
    var lastPlayedUrl by remember { mutableStateOf<String?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var optionsChannel by remember { mutableStateOf<Channel?>(null) }

    val listState = rememberLazyListState()
    val rowFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }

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

    LaunchedEffect(Unit) {
        coroutineScope {
            val chDeferred = async { PlaylistRepository.loadChannels(context, forceRefresh = false) }
            val epgDeferred = async { EpgRepository.loadEpg(context, forceRefresh = false) }
            allChannels = chDeferred.await()
            epgMap = epgDeferred.await()
            isLoading = false
        }
    }

    val visibleChannels = remember(allChannels, selectedCategory, favoritesSet, pinnedTopList, pinnedTopSet) {
        val base = when (selectedCategory) {
            "Semua" -> allChannels
            "Favorit" -> allChannels.filter { it.url in favoritesSet }
            else -> allChannels.filter { it.group.equals(selectedCategory, ignoreCase = true) }
        }
        if (pinnedTopList.isEmpty()) base
        else {
            val pinned = pinnedTopList.mapNotNull { u -> base.firstOrNull { it.url == u } }
            val rest = base.filter { it.url !in pinnedTopSet }
            pinned + rest
        }
    }

    LaunchedEffect(visibleChannels) {
        if (focusedChannel == null || focusedChannel !in visibleChannels) {
            focusedChannel = visibleChannels.firstOrNull()
        }
    }

    LaunchedEffect(playingIndex) {
        if (playingIndex == null && lastPlayedUrl != null) {
            val idx = visibleChannels.indexOfFirst { it.url == lastPlayedUrl }
            if (idx >= 0) {
                listState.scrollToItem(idx)
                withFrameNanos { }
                rowFocusRequesters[lastPlayedUrl]?.let { req ->
                    try { req.requestFocus() } catch (_: Exception) {}
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(CreamGradient)
                .padding(horizontal = 44.dp, vertical = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = "ShellaTV",
                        color = EspressoText,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(categories, key = { it }) { cat ->
                            val label = if (cat == "Indonesia National News") "Berita ID" else cat
                            CreamPill(
                                label = label,
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat }
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CreamPill(
                        label = "+ Tambah Playlist",
                        selected = false,
                        onClick = { showImportDialog = true }
                    )
                    CreamPill(
                        label = if (isLoading) "Memuat..." else "Refresh",
                        selected = false,
                        onClick = {
                            scope.launch {
                                isLoading = true
                                coroutineScope {
                                    val chD = async { PlaylistRepository.loadChannels(context, forceRefresh = true) }
                                    val epgD = async { EpgRepository.loadEpg(context, forceRefresh = true) }
                                    allChannels = chD.await()
                                    epgMap = epgD.await()
                                }
                                isLoading = false
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (isLoading && visibleChannels.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CaramelAccent)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = IvoryCard,
                        border = BorderStroke(1.dp, CreamBorder),
                        modifier = Modifier
                            .weight(0.34f)
                            .fillMaxHeight()
                    ) {
                        if (visibleChannels.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Belum ada channel di kategori ini.\nTahan OK pada channel untuk menambah ke Favorit.",
                                    color = MochaMuted,
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            val nowPlayingByUrl = remember(visibleChannels, epgMap) {
                                val nowMs = System.currentTimeMillis()
                                visibleChannels.associate { ch ->
                                    val epgKey = ch.id.substringBeforeLast("_")
                                    ch.url to (findCurrentProgram(epgMap[epgKey], nowMs)?.title ?: "Siaran Langsung")
                                }
                            }
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(vertical = 6.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                itemsIndexed(visibleChannels, key = { _, ch -> ch.url }) { index, ch ->
                                    val req = rowFocusRequesters.getOrPut(ch.url) { FocusRequester() }
                                    ChannelListRow(
                                        number = index + 1,
                                        channel = ch,
                                        isFav = ch.url in favoritesSet,
                                        nowPlaying = nowPlayingByUrl[ch.url] ?: "Siaran Langsung",
                                        focusRequester = req,
                                        onFocused = { focusedChannel = ch },
                                        onClick = {
                                            if (previewChannel?.url == ch.url) {
                                                lastPlayedUrl = ch.url
                                                previewChannel = null
                                                playingIndex = index
                                            } else {
                                                previewChannel = ch
                                            }
                                        },
                                        onLongClick = { optionsChannel = ch }
                                    )
                                }
                            }
                        }
                    }

                    val active = focusedChannel ?: visibleChannels.firstOrNull()
                    Column(
                        modifier = Modifier
                            .weight(0.66f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (active != null) {
                            val epgKey = active.id.substringBeforeLast("_")
                            val progs = epgMap[epgKey].orEmpty()
                            val nowMs = System.currentTimeMillis()
                            val currentProg = remember(active.url, progs) { findCurrentProgram(progs, nowMs) }
                            val upcoming3 = remember(active.url, progs) { progs.filter { it.stopMs >= nowMs }.take(3) }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF1C1917),
                                border = BorderStroke(1.dp, CreamBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(0.64f)
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    val pCh = previewChannel
                                    if (pCh != null && playingIndex == null) {
                                        AutoPreviewPlayer(channel = pCh)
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

                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (pCh != null) "● LIVE PREVIEW" else "PREVIEW SIAP",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier
                                                .background(
                                                    if (pCh != null) Color(0xFFDC2626) else Color(0xFF786B59),
                                                    RoundedCornerShape(6.dp)
                                                )
                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                        Text(
                                            text = if (pCh?.url == active.url) "Tekan OK lagi: Fullscreen" else "OK: Preview • Tahan OK: Opsi",
                                            color = Color(0xFFF5EFE6),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .background(Color(0x991C1917), RoundedCornerShape(6.dp))
                                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }

                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .fillMaxWidth()
                                            .background(Color(0xB31C1917))
                                            .padding(horizontal = 16.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            text = active.name,
                                            color = Color.White,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                        Text(
                                            text = currentProg?.let { "${it.title} • ${it.timeRangeWib()}" }
                                                ?: "Siaran Langsung",
                                            color = Color(0xFFFDE68A),
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = IvoryCard,
                                border = BorderStroke(1.dp, CreamBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(0.36f)
                            ) {
                                Crossfade(targetState = active.url, animationSpec = tween(220), label = "epg") { _ ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "JADWAL ACARA (EPG • WIB)",
                                                color = MochaMuted,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "3 Slot Terdekat",
                                                color = MochaMuted,
                                                fontSize = 12.sp
                                            )
                                        }

                                        if (upcoming3.isEmpty()) {
                                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                                                Text(
                                                    text = "Jadwal EPG belum tersedia untuk channel ini.",
                                                    color = MochaMuted,
                                                    fontSize = 13.sp
                                                )
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                for (prog in upcoming3) {
                                                    val live = prog.isLive(nowMs)
                                                    Surface(
                                                        shape = RoundedCornerShape(10.dp),
                                                        color = if (live) CaramelSoft else LatteSurface,
                                                        border = BorderStroke(
                                                            1.dp,
                                                            if (live) CaramelAccent else CreamBorder
                                                        ),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .fillMaxHeight()
                                                    ) {
                                                        Column(
                                                            modifier = Modifier.padding(10.dp),
                                                            verticalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Text(
                                                                    text = prog.timeRangeWib(),
                                                                    color = if (live) CaramelAccent else MochaMuted,
                                                                    fontSize = 12.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    maxLines = 1
                                                                )
                                                                if (live) {
                                                                    Text(
                                                                        text = "LIVE",
                                                                        color = Color.White,
                                                                        fontSize = 10.sp,
                                                                        fontWeight = FontWeight.ExtraBold,
                                                                        modifier = Modifier
                                                                            .background(CaramelAccent, RoundedCornerShape(4.dp))
                                                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                                                    )
                                                                }
                                                            }
                                                            Text(
                                                                text = prog.title,
                                                                color = EspressoText,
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
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = playingIndex != null && visibleChannels.isNotEmpty(),
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180))
        ) {
            PlayerScreen(
                channels = visibleChannels,
                initialIndex = playingIndex ?: 0,
                epgMap = epgMap,
                onBack = { playingIndex = null }
            )
        }
    }

    if (showImportDialog) {
        ImportPlaylistDialog(
            onPlaylistAdded = { name, url ->
                PlaylistRepository.addCustomPlaylist(context, name, url)
                scope.launch {
                    isLoading = true
                    allChannels = PlaylistRepository.loadChannels(context, forceRefresh = true)
                    isLoading = false
                }
            },
            onDismiss = { showImportDialog = false }
        )
    }

    optionsChannel?.let { ch ->
        val isFav = ch.url in favoritesSet
        var dialogReady by remember(ch.url) { mutableStateOf(false) }
        val firstBtnFocus = remember { FocusRequester() }
        LaunchedEffect(ch.url) {
            try { firstBtnFocus.requestFocus() } catch (_: Exception) {}
            delay(350)
            dialogReady = true
        }
        AlertDialog(
            onDismissRequest = { optionsChannel = null },
            containerColor = IvoryCard,
            title = {
                Text(ch.name, color = EspressoText, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CreamPill(
                        label = "⬆ Pindahkan ke Atas",
                        selected = false,
                        modifier = Modifier.focusRequester(firstBtnFocus),
                        onClick = {
                            if (!dialogReady) return@CreamPill
                            val updated = (listOf(ch.url) + pinnedTopList.filter { it != ch.url })
                            pinnedTopList = updated
                            saveStringList(context, "pinned_top_urls", updated)
                            optionsChannel = null
                        }
                    )
                    CreamPill(
                        label = if (isFav) "★ Hapus dari Favorit" else "☆ Tambah ke Favorit",
                        selected = isFav,
                        onClick = {
                            if (!dialogReady) return@CreamPill
                            val updated = if (isFav) favoritesList.filter { it != ch.url } else favoritesList + ch.url
                            favoritesList = updated
                            saveStringList(context, "favorites_urls", updated)
                            optionsChannel = null
                        }
                    )
                }
            },
            confirmButton = {
                CreamPill(label = "Tutup", selected = true, onClick = { if (dialogReady) optionsChannel = null })
            }
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
fun AutoPreviewPlayer(channel: Channel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val dataSourceFactory = remember {
        OkHttpDataSource.Factory(NetworkClient.okHttp)
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    LaunchedEffect(channel.url) {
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
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                player = exoPlayer
            }
        },
        update = { view -> view.player = exoPlayer },
        onRelease = { view -> view.player = null },
        modifier = Modifier.fillMaxSize()
    )
}

private fun findCurrentProgram(progs: List<EpgProgram>?, nowMs: Long = System.currentTimeMillis()): EpgProgram? {
    if (progs.isNullOrEmpty()) return null
    return progs.firstOrNull { it.isLive(nowMs) } ?: progs.firstOrNull { it.startMs >= nowMs }
}

private fun badgeStyle(name: String): Pair<String, Color> {
    val n = name.lowercase()
    return when {
        "rcti" in n -> "RCTI" to Color(0xFFDC2626)
        "antv" in n -> "ANTV" to Color(0xFFB91C1C)
        "sctv" in n -> "SCTV" to Color(0xFF2563EB)
        "indosiar" in n -> "IDS" to Color(0xFFE11D48)
        "mnctv" in n -> "MNC" to Color(0xFF0284C7)
        "gtv" in n -> "GTV" to Color(0xFF7C3AED)
        "trans7" in n -> "T7" to Color(0xFF0F766E)
        "trans tv" in n -> "TTV" to Color(0xFF059669)
        "mdtv" in n || "net" in n -> "NET" to Color(0xFF4F46E5)
        "rtv" in n -> "RTV" to Color(0xFFEA580C)
        "moji" in n -> "MOJI" to Color(0xFFDB2777)
        "cnn" in n -> "CNN" to Color(0xFFDC2626)
        "kompas" in n -> "KMP" to Color(0xFF1D4ED8)
        "metro" in n -> "MTR" to Color(0xFF0369A1)
        "tvone" in n -> "ONE" to Color(0xFFB91C1C)
        "inews" in n -> "iN" to Color(0xFF0EA5E9)
        "tvri" in n -> "TVRI" to Color(0xFF1E3A8A)
        "cbs" in n -> "CBS" to Color(0xFF334155)
        "fox" in n -> "FOX" to Color(0xFF1E40AF)
        "abc" in n -> "ABC" to Color(0xFF0F172A)
        else -> name.take(3).uppercase() to CaramelAccent
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChannelListRow(
    number: Int,
    channel: Channel,
    isFav: Boolean,
    nowPlaying: String,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var longPressHandled by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = if (focused) SelectedRowBg else Color.Transparent,
        animationSpec = tween(140),
        label = "rowBg"
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.02f else 1f,
        animationSpec = tween(140),
        label = "rowScale"
    )
    val border = if (focused) BorderStroke(2.dp, CaramelAccent) else null
    val (abbr, badgeColor) = remember(channel.name) { badgeStyle(channel.name) }

    Surface(
        color = bg,
        border = border,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) longPressHandled = false
                if (it.isFocused) onFocused()
            }
            .onPreviewKeyEvent { ev ->
                val code = ev.nativeKeyEvent.keyCode
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    if (ev.type == KeyEventType.KeyDown && (ev.nativeKeyEvent.isLongPress || ev.nativeKeyEvent.repeatCount >= 4)) {
                        if (!longPressHandled) {
                            longPressHandled = true
                            onLongClick()
                        }
                        true
                    } else if (ev.type == KeyEventType.KeyUp && longPressHandled) {
                        longPressHandled = false
                        true
                    } else false
                } else false
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = number.toString().padStart(2, '0'),
                color = if (focused) CaramelAccent else MochaMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .background(badgeColor, RoundedCornerShape(7.dp))
            ) {
                Text(
                    text = abbr,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isFav) "★ ${channel.name}" else channel.name,
                    color = EspressoText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = nowPlaying,
                    color = MochaMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ImportPlaylistDialog(
    onPlaylistAdded: (name: String, url: String) -> Unit,
    onDismiss: () -> Unit
) {
    val server = remember { PhoneImportServer(8787, onPlaylistAdded) }
    val localIp = remember { server.getLocalIpAddress() }

    DisposableEffect(Unit) {
        server.start()
        onDispose { server.stop() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = IvoryCard,
        title = {
            Text("Tambah Playlist dari HP", color = EspressoText, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Pastikan HP & TV di Wi-Fi yang sama.", color = EspressoText, fontSize = 14.sp)
                Text("2. Buka browser di HP dan ketik alamat ini:", color = EspressoText, fontSize = 14.sp)
                Text(
                    text = "http://$localIp:8787",
                    color = CaramelAccent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black
                )
                Text("3. Masukkan URL M3U lalu klik Kirim ke TV.", color = MochaMuted, fontSize = 13.sp)
            }
        },
        confirmButton = {
            CreamPill(label = "Tutup", selected = true, onClick = onDismiss)
        }
    )
}

@Composable
fun CreamPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = when {
            focused -> CaramelAccent
            selected -> CaramelSoft
            else -> IvoryCard
        },
        animationSpec = tween(140),
        label = "pillBg"
    )
    val textColor by animateColorAsState(
        targetValue = when {
            focused -> Color.White
            selected -> CaramelAccent
            else -> EspressoText
        },
        animationSpec = tween(140),
        label = "pillText"
    )
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.04f else 1f,
        animationSpec = tween(140),
        label = "pillScale"
    )
    val border = BorderStroke(if (focused) 2.dp else 1.dp, if (focused || selected) CaramelAccent else CreamBorder)

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = bg,
        border = border,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}
