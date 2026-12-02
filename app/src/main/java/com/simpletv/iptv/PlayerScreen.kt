package com.simpletv.iptv

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    channels: List<Channel>,
    initialIndex: Int,
    epgMap: Map<String, List<EpgProgram>>,
    onBack: (lastWatchedUrl: String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var currentIndex by remember { mutableIntStateOf(initialIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0))) }
    var retryTrigger by remember { mutableIntStateOf(0) }
    var autoRetryCount by remember(currentIndex) { mutableIntStateOf(0) }
    var pendingAutoRetry by remember(currentIndex) { mutableStateOf(false) }
    var videoHeight by remember(currentIndex) { mutableIntStateOf(0) }
    val channel = channels.getOrNull(currentIndex) ?: return

    var showOsd by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val focusRequester = remember { FocusRequester() }

    val dataSourceFactory = remember {
        OkHttpDataSource.Factory(NetworkClient.okHttp)
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(showOsd) {
        if (showOsd) {
            nowMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(currentIndex, retryTrigger) {
        errorMsg = null
        pendingAutoRetry = false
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

    LaunchedEffect(pendingAutoRetry) {
        if (pendingAutoRetry) {
            delay(2500L)
            pendingAutoRetry = false
            retryTrigger++
        }
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    videoHeight = videoSize.height
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    autoRetryCount = 0
                    errorMsg = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (autoRetryCount < 2) {
                    autoRetryCount++
                    errorMsg = "Menghubungkan ulang ($autoRetryCount/2)..."
                    showOsd = true
                    pendingAutoRetry = true
                } else {
                    errorMsg = "Stream gangguan (${error.errorCodeName}). Tekan OK untuk Retry atau Atas/Bawah pindah channel."
                    showOsd = true
                }
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> exoPlayer.play()
                else -> Unit
            }
        }
        exoPlayer.addListener(listener)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(currentIndex, showOsd, retryTrigger) {
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {
        }
        if (showOsd && errorMsg == null) {
            delay(4000)
            showOsd = false
        }
    }

    BackHandler { onBack(channel.url) }

    val epgKey = channel.id.substringBeforeLast("_")
    val progs = epgMap[epgKey].orEmpty()
    val currentProg = progs.firstOrNull { it.isLive(nowMs) } ?: progs.firstOrNull { it.startMs >= nowMs }
    val nextProg = progs.firstOrNull { it.startMs > (currentProg?.startMs ?: nowMs) }
    val (abbr, badgeColor) = remember(channel.name) { badgeStyle(channel.name) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount == 0) {
                    when (ev.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                            currentIndex = (currentIndex - 1 + channels.size) % channels.size
                            showOsd = true
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                            currentIndex = (currentIndex + 1) % channels.size
                            showOsd = true
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (errorMsg != null) {
                                autoRetryCount = 0
                                pendingAutoRetry = false
                                retryTrigger++
                            } else {
                                showOsd = !showOsd
                            }
                            true
                        }
                        else -> false
                    }
                } else false
            }
    ) {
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

        if (showOsd || errorMsg != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 44.dp, vertical = 32.dp)
                    .background(Color(0xE61F1D1A), RoundedCornerShape(16.dp))
                    .padding(horizontal = 24.dp, vertical = 18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ChannelLogoBadge(
                            logoUrl = channel.logoUrl,
                            abbr = abbr,
                            badgeColor = badgeColor,
                            size = 34.dp
                        )
                        Text(
                            text = "${channel.group.uppercase()} • ${channel.name}",
                            color = Color(0xFFFDE68A),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (videoHeight > 0) {
                            Text(
                                text = "${videoHeight}p",
                                color = Color(0xFFFDE68A),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .background(Color(0x33FFFFFF), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "● LIVE",
                            color = Color(0xFFF87171),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = currentProg?.title ?: channel.name,
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (currentProg != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Sedang Tayang: ${currentProg.timeRangeWib()}",
                        color = Color(0xFFD6C7B2),
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { currentProg.progress(nowMs) },
                        color = Color(0xFFF59E0B),
                        trackColor = Color(0xFF44403C),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                    )
                }

                if (nextProg != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Berikutnya: ${nextProg.title} (${nextProg.timeRangeWib()})",
                        color = Color(0xFFFDE68A),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (errorMsg != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = errorMsg!!, color = Color(0xFFFCA5A5), fontSize = 14.sp)
                }
            }
        }
    }
}
