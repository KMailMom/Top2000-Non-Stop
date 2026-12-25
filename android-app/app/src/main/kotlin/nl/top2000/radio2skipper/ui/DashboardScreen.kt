package nl.top2000.radio2skipper.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import android.content.res.Configuration
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.saveable.rememberSaveable
import nl.top2000.radio2skipper.ui.theme.brand
import nl.top2000.radio2skipper.model.MusicService
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.top2000.radio2skipper.R
import nl.top2000.radio2skipper.data.NowPlayingFetcher
import nl.top2000.radio2skipper.audio.WaveformJingleDetector
import nl.top2000.radio2skipper.model.AppSettings
import nl.top2000.radio2skipper.model.DetectionMethod
import nl.top2000.radio2skipper.model.NewsStage
import nl.top2000.radio2skipper.model.NowPlayingInfo
import nl.top2000.radio2skipper.model.OutputMode
import nl.top2000.radio2skipper.model.PlaybackMode
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.model.StreamStatus
import nl.top2000.radio2skipper.service.Radio2Engine
import nl.top2000.radio2skipper.service.Radio2ForegroundService
import nl.top2000.radio2skipper.ui.theme.BgBurgundyGlow
import nl.top2000.radio2skipper.ui.theme.BgDark
import nl.top2000.radio2skipper.ui.theme.BgTealGlow
import nl.top2000.radio2skipper.ui.theme.BorderDark
import nl.top2000.radio2skipper.ui.theme.BorderGold
import nl.top2000.radio2skipper.ui.theme.RadioRed
import nl.top2000.radio2skipper.ui.theme.RadioRedBright
import nl.top2000.radio2skipper.ui.theme.SpotifyGreen
import nl.top2000.radio2skipper.ui.theme.SurfaceDark
import nl.top2000.radio2skipper.ui.theme.SurfaceDark2
import nl.top2000.radio2skipper.ui.theme.TextMuted
import nl.top2000.radio2skipper.ui.theme.TextPrimary
import nl.top2000.radio2skipper.ui.theme.TopGold
import nl.top2000.radio2skipper.ui.theme.TopGoldLight
import nl.top2000.radio2skipper.ui.theme.WarnAmber
import java.net.URL
import kotlin.math.roundToInt

private enum class DashboardView {
    PLAYER,
    OPTIONS,
    TOP2000_LIST,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    uiState: RadioUiState,
    engine: Radio2Engine,
    onOpenSetup: () -> Unit,
) {
    var currentView by rememberSaveable { mutableStateOf(DashboardView.PLAYER) }

    var optionsStartPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }

    BackHandler(enabled = currentView != DashboardView.PLAYER) {
        currentView = DashboardView.PLAYER
    }

    when (currentView) {
        DashboardView.OPTIONS -> {
            OptionsScreen(
                uiState = uiState,
                engine = engine,
                startPage = optionsStartPage,
                onBack = { currentView = DashboardView.PLAYER },
                onOpenSetup = {
                    currentView = DashboardView.PLAYER
                    onOpenSetup()
                },
            )
        }
        DashboardView.TOP2000_LIST -> {
            Top2000ListScreen(
                radioNowPlaying = uiState.radioNowPlaying,
                onBack = { currentView = DashboardView.PLAYER },
            )
        }
        DashboardView.PLAYER -> {
            PlayerHomeScreen(
                uiState = uiState,
                engine = engine,
                onOpenOptions = {
                    optionsStartPage = null
                    currentView = DashboardView.OPTIONS
                },
                onOpenPlaylist = {
                    optionsStartPage = SettingsSubPage.PLAYLIST
                    currentView = DashboardView.OPTIONS
                },
                onOpenTop2000List = { currentView = DashboardView.TOP2000_LIST },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerHomeScreen(
    uiState: RadioUiState,
    engine: Radio2Engine,
    onOpenOptions: () -> Unit,
    onOpenPlaylist: () -> Unit,
    onOpenTop2000List: () -> Unit,
) {
    val context = LocalContext.current
    val isRadioMode = uiState.playbackMode == PlaybackMode.RADIO
    val service = uiState.settings.musicService
    val brand = service.brand
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var showMusicSheet by remember { mutableStateOf(false) }
    var showSpeakerSheet by remember { mutableStateOf(false) }
    var showPreListenWakeDialog by remember { mutableStateOf(false) }

    val activeNowPlaying = if (isRadioMode) {
        uiState.radioNowPlaying
    } else {
        if (uiState.musicNowPlaying.title.isNotBlank()) {
            uiState.musicNowPlaying
        } else {
            val onPhone = uiState.settings.outputMode == OutputMode.PHONE_BLUETOOTH
            val fallbackTitle = uiState.settings.activePlaylistName.ifBlank { "Jouw muziek" }
            val fallbackArtist = if (onPhone) "Speelt via ${service.label}" else "Nummer ophalen..."
            NowPlayingInfo(
                source = service.label,
                title = fallbackTitle,
                artist = fallbackArtist,
            )
        }
    }

    // Load album artwork + dynamically extract warm ambient background glow from the cover art
    var rawBitmap by remember(activeNowPlaying.artworkUrl, activeNowPlaying.artworkBitmap) {
        mutableStateOf(activeNowPlaying.artworkBitmap)
    }
    var artworkImage by remember(activeNowPlaying.artworkUrl, activeNowPlaying.artworkBitmap) {
        mutableStateOf(activeNowPlaying.artworkBitmap?.asImageBitmap())
    }
    val defaultGlow = if (isRadioMode) Color(0xFFB8111C) else brand.glow
    var extractedColor by remember(isRadioMode, service) { mutableStateOf(defaultGlow) }

    LaunchedEffect(activeNowPlaying.artworkUrl, activeNowPlaying.artworkBitmap, isRadioMode) {
        val direct = activeNowPlaying.artworkBitmap
        if (direct != null) {
            rawBitmap = direct
            artworkImage = direct.asImageBitmap()
            extractedColor = withContext(Dispatchers.Default) { extractAmbientColor(direct, defaultGlow) }
            return@LaunchedEffect
        }
        rawBitmap = null
        artworkImage = null
        extractedColor = defaultGlow
        if (activeNowPlaying.artworkUrl.isNotBlank() && activeNowPlaying.artworkUrl.startsWith("http")) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    URL(activeNowPlaying.artworkUrl).openStream().use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
            }
            if (loaded != null) {
                rawBitmap = loaded
                artworkImage = loaded.asImageBitmap()
                extractedColor = withContext(Dispatchers.Default) { extractAmbientColor(loaded, defaultGlow) }
            }
        }
    }

    val sourceAccent = if (isRadioMode) RadioRed else brand.glow
    val animatedGlow by animateColorAsState(
        targetValue = lerp(extractedColor, sourceAccent, 0.25f),
        animationSpec = tween(durationMillis = 700),
        label = "ambientGlow",
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to animatedGlow.copy(alpha = 0.54f),
                        0.42f to animatedGlow.copy(alpha = 0.18f),
                        0.72f to BgDark,
                        1.0f to Color(0xFF070B0F),
                    )
                )
            )
    ) {
        // The cover takes whatever height remains, so all controls fit on screen without scrolling
        val coverSize = if (isLandscape) {
            (maxHeight - 290.dp).coerceIn(110.dp, 220.dp)
        } else {
            (maxHeight - 640.dp).coerceIn(140.dp, 300.dp)
        }

        val nowPlayingPane: @Composable ColumnScope.() -> Unit = {
            // 1. OPTIE 1 — CLICKABLE RADIO 2 / SPOTIFY SOURCE SWITCHER + CLEAR SUBTITLE
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SourceSegmentedSwitcher(
                    isRadioMode = isRadioMode,
                    service = service,
                    isPlaying = uiState.isRunning && uiState.streamStatus != StreamStatus.STOPPED,
                    onSelectRadio = { if (!isRadioMode) engine.toggleManualMode() },
                    onSelectMusic = {
                        // Nothing to switch while stopped: Play always starts the radio, so offer the playlist instead
                        if (!uiState.isRunning) showMusicSheet = true
                        else if (isRadioMode) engine.toggleManualMode()
                    },
                )
                Spacer(Modifier.height(8.dp))
                val subtitleText = when {
                    !uiState.isRunning -> "Druk op Play om te starten"
                    isRadioMode -> when (uiState.streamStatus) {
                        StreamStatus.CONNECTING -> "Verbinden met NPO Radio 2..."
                        StreamStatus.RECONNECTING -> "Herverbinden met NPO Radio 2..."
                        StreamStatus.ERROR -> "Verbinding onderbroken, opnieuw verbinden..."
                        else -> "Schakelt bij reclame naar ${service.label}"
                    }
                    else -> breakStatusText(uiState)
                }
                val subtitleColor = when {
                    !uiState.isRunning -> Color.White.copy(alpha = 0.78f)
                    !isRadioMode -> brand.highlight
                    uiState.streamStatus == StreamStatus.ERROR || uiState.streamStatus == StreamStatus.RECONNECTING -> WarnAmber
                    else -> Color.White.copy(alpha = 0.78f)
                }
                Text(
                    text = subtitleText,
                    color = subtitleColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(18.dp))

            // 2. AIRY, CENTERED HD ALBUM ARTWORK (SHARP PROPORTIONS + GENEROUS BREATHING ROOM)
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .shadow(22.dp, RoundedCornerShape(22.dp), ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(RoundedCornerShape(22.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                    .background(
                        Brush.linearGradient(
                            if (isRadioMode) listOf(RadioRed, Color(0xFF0E474C))
                            else listOf(brand.glow, BgDark)
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = artworkImage
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = "Albumhoes",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (!isRadioMode && service == MusicService.SPOTIFY) {
                    Image(
                        painter = painterResource(R.drawable.default_playlist_cover),
                        contentDescription = "Verdwenen uit de Top 2000",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (!isRadioMode) {
                    MusicServiceIcon(service, Modifier.fillMaxSize(0.42f))
                } else {
                    Image(
                        painter = painterResource(R.drawable.app_logo),
                        contentDescription = "Top 2000 Non-Stop",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // 3. CENTERED TITLE & ARTIST (FIXED-HEIGHT SLOT FOR ZERO LAYOUT SHIFT)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp)
                    .padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = activeNowPlaying.title.ifBlank { "NPO Radio 2 Live" },
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 21.sp,
                    lineHeight = 25.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = activeNowPlaying.artist.ifBlank { " " },
                    color = Color.White.copy(alpha = if (activeNowPlaying.artist.isNotBlank()) 0.70f else 0f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(12.dp))

            // 4. COMPACT TOP 2000 STATS (FIXED-HEIGHT SLOT — OPTICALLY CENTERED, ZERO SHIFT)
            val peak = activeNowPlaying.top2000Peak
            val showPhoneTip = !isRadioMode &&
                uiState.settings.outputMode == OutputMode.PHONE_BLUETOOTH &&
                uiState.musicNowPlaying.title.isBlank() &&
                !uiState.mediaAccessGranted
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (peak != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(13.dp))
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Top2000MiniCol(
                            label = "HOOGSTE",
                            value = "#${peak.bestPosition}",
                            valueColor = TopGoldLight,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .padding(vertical = 4.dp)
                                .background(Color.White.copy(alpha = 0.12f))
                        )
                        Top2000MiniCol(
                            label = "PIEKJAAR",
                            value = peak.bestYear.toString(),
                            valueColor = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .padding(vertical = 4.dp)
                                .background(Color.White.copy(alpha = 0.12f))
                        )
                        val col3Label = if (peak.lastYear < 2026) "LAATST IN" else "NOTERINGEN"
                        val col3Value = if (peak.lastYear < 2026) peak.lastYear.toString() else "${peak.appearances}×"
                        Top2000MiniCol(
                            label = col3Label,
                            value = col3Value,
                            valueColor = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else if (showPhoneTip) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color.White.copy(alpha = 0.07f))
                            .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(13.dp))
                            .clickable { showMusicSheet = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Titel, hoes en notering zien? Tik hier en zet directe bediening aan.",
                            color = Color.White.copy(alpha = 0.84f),
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

        }

        val controlsPane: @Composable ColumnScope.() -> Unit = {
            // 5. LOCKED TRANSPORT ROW (PREV & NEXT ALWAYS ALLOCATED, SMOOTHLY FADE IN ON SPOTIFY)
            val skipAlpha by animateFloatAsState(
                targetValue = if (!isRadioMode) 1f else 0f,
                animationSpec = tween(durationMillis = 220),
                label = "skipButtonsAlpha",
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .alpha(skipAlpha)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                        .clickable(enabled = !isRadioMode) { engine.previousMusicTrack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Vorige nummer",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp),
                    )
                }

                Spacer(Modifier.width(24.dp))

                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .shadow(16.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable {
                            if (uiState.isRunning) {
                                Radio2ForegroundService.pause(context)
                            } else if (
                                uiState.settings.outputMode == OutputMode.PHONE_BLUETOOTH &&
                                !uiState.musicAppPrimed &&
                                !uiState.musicAppWakeSkipped
                            ) {
                                showPreListenWakeDialog = true
                            } else {
                                Radio2ForegroundService.start(context)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (uiState.isRunning) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (uiState.isRunning) "Pauzeer" else "Speel af",
                        tint = Color(0xFF0C1319),
                        modifier = Modifier.size(36.dp),
                    )
                }

                Spacer(Modifier.width(24.dp))

                // Right slot: SkipNext on Spotify, or sleek TOP 2000 list button on Radio 2 (pixel-locked!)
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // Only compose the button that is in use: an invisible button on top still swallows taps
                    if (!isRadioMode) Box(
                        modifier = Modifier
                            .size(48.dp)
                            .alpha(skipAlpha)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                            .clickable(enabled = !isRadioMode) { engine.nextMusicTrack() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "Volgende nummer",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }

                    // Radio 2: Top 2000 (2026) List button
                    val top2000BtnAlpha = 1f - skipAlpha
                    val noPad = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    if (isRadioMode) Column(
                        modifier = Modifier
                            .size(48.dp)
                            .alpha(top2000BtnAlpha)
                            .clip(CircleShape)
                            .background(RadioRed.copy(alpha = 0.22f))
                            .border(1.dp, RadioRed.copy(alpha = 0.62f), CircleShape)
                            .clickable(enabled = isRadioMode, onClick = onOpenTop2000List),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "TOP",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.6.sp,
                            style = noPad,
                        )
                        Text(
                            text = "2000",
                            color = TopGoldLight,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Black,
                            style = noPad,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 6. SLIM VOLUME SLIDER
            val (volValue, volText, onVolChange) = when (uiState.settings.outputMode) {
                OutputMode.SONOS -> Triple(
                    uiState.sonosVolume / 100f,
                    "${uiState.sonosVolume}%",
                    { v: Float -> engine.setSonosVolume((v * 100f).roundToInt()) },
                )
                OutputMode.DLNA_SPOTIFY_CONNECT -> Triple(
                    uiState.spotifyConnectVolume / 100f,
                    "${uiState.spotifyConnectVolume}%",
                    { v: Float -> engine.setSpotifyConnectVolume((v * 100f).roundToInt()) },
                )
                OutputMode.CHROMECAST -> Triple(
                    uiState.chromecastVolume / 100f,
                    "${uiState.chromecastVolume}%",
                    { v: Float -> engine.setChromecastVolume((v * 100f).roundToInt()) },
                )
                OutputMode.PHONE_BLUETOOTH -> Triple(
                    uiState.settings.phoneRadioVolume,
                    "${(uiState.settings.phoneRadioVolume * 100f).roundToInt()}%",
                    { v: Float -> engine.setPhoneRadioVolume(v) },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = "Volume",
                    tint = Color.White.copy(alpha = 0.60f),
                    modifier = Modifier.size(18.dp),
                )
                Slider(
                    value = volValue.coerceIn(0f, 1f),
                    onValueChange = onVolChange,
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.18f),
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = volText,
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.height(10.dp))

            // Update available banner (checked once at startup via GitHub Releases API)
            val availUpd = uiState.availableUpdate
            if (availUpd != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF282112))
                        .border(1.dp, TopGold.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Update beschikbaar: v${availUpd.latestVersion}",
                            color = TopGoldLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Download de nieuwste APK via GitHub",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(TopGold)
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            android.net.Uri.parse(availUpd.downloadUrl),
                                        )
                                    )
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "Download",
                            color = Color(0xFF1A1204),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    IconButton(onClick = { engine.dismissUpdateBanner() }) {
                        Icon(Icons.Rounded.Close, "Sluiten", tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            // Smart mid-commercial start suggestion (daytime :57-:07 only)
            if (uiState.isRunning && isRadioMode && uiState.showCommercialStartSuggestion) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(brand.accent.copy(alpha = 0.12f))
                        .border(1.dp, brand.accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hoor je nu reclame?",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Schakel nu over. Na de reclame gaat hij vanzelf terug.",
                            color = brand.highlight,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(brand.accent)
                            .clickable(role = Role.Button) { engine.acceptCommercialSuggestion() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            text = brand.shortLabel,
                            color = brand.onAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    IconButton(onClick = { engine.dismissCommercialSuggestion() }) {
                        Icon(Icons.Rounded.Close, "Sluiten", tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            // Visible switch error banner (e.g. Chromecast / Spotify Connect feedback)
            if (uiState.lastSwitchError.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF33151B))
                        .border(1.dp, RadioRed.copy(alpha = 0.72f), RoundedCornerShape(14.dp))
                        .clickable { engine.clearSwitchError() }
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = uiState.lastSwitchError,
                        color = Color(0xFFFFD2D5),
                        fontSize = 11.5.sp,
                        lineHeight = 15.5.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "✕",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(10.dp))
            }

            // What plays during commercials: source, playlist and readiness in one place
            MusicSourceCard(
                uiState = uiState,
                onOpen = { showMusicSheet = true },
                onPrepare = { engine.beginMusicWakeFlow(context, startRadioOnReturn = !uiState.isRunning) },
            )
            Spacer(Modifier.height(10.dp))

            // 7. SPOTIFY CONNECT-STYLE OUTPUT BAR (OPENS QUICK SPEAKER PICKER) + OPTIES BUTTON
            val activeOutputName = when (uiState.settings.outputMode) {
                OutputMode.SONOS -> {
                    val room = uiState.settings.sonosSpeakerName
                    if (room.isNotBlank()) "Sonos • $room" else "Sonos"
                }
                OutputMode.DLNA_SPOTIFY_CONNECT -> {
                    val spk = uiState.settings.dlnaDeviceName
                    if (spk.isNotBlank()) "WiFi • $spk" else "WiFi-speaker"
                }
                OutputMode.CHROMECAST -> {
                    val cast = uiState.settings.chromecastName
                    if (cast.isNotBlank()) "Cast • $cast" else "Chromecast"
                }
                OutputMode.PHONE_BLUETOOTH -> "Telefoon / Bluetooth"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(RadioRed.copy(alpha = 0.16f))
                        .border(1.dp, RadioRed.copy(alpha = 0.48f), RoundedCornerShape(18.dp))
                        .clickable {
                            showSpeakerSheet = true
                            if (uiState.sonosSpeakers.isEmpty() && !uiState.isScanningSonos) {
                                engine.scanSonos()
                            }
                            if (uiState.dlnaDevices.isEmpty() && !uiState.isScanningDlna) {
                                engine.scanDlnaDevices()
                            }
                            if (uiState.chromecastDevices.isEmpty() && !uiState.isScanningChromecast) {
                                engine.scanChromecastDevices()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        ConnectSpeakerIcon(
                            tint = Color(0xFFFF5C66),
                            modifier = Modifier.size(20.dp),
                        )
                        if (uiState.isRunning) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFFF4D57)),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (uiState.isRunning) "SPEELT AF OP" else "GELUIDSOUTPUT",
                            color = Color(0xFFFFA3A9),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.7.sp,
                            maxLines = 1,
                        )
                        Text(
                            text = activeOutputName,
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = "Kies speaker",
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(20.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = 0.13f), RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenOptions),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Opties",
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            // Fixed-height bottom secondary Radio 2 line (always reserved so nothing above shifts!)
            Spacer(Modifier.height(8.dp))
            val showSecondaryRadio = !isRadioMode && uiState.radioNowPlaying.title.isNotBlank()
            val secondaryRadioAlpha by animateFloatAsState(
                targetValue = if (showSecondaryRadio) 1f else 0f,
                animationSpec = tween(durationMillis = 220),
                label = "secondaryRadioAlpha",
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (uiState.radioNowPlaying.title.isNotBlank()) {
                        "Nu op Radio 2: ${uiState.radioNowPlaying.artist} – ${uiState.radioNowPlaying.title}"
                    } else " ",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(secondaryRadioAlpha),
                )
            }

            Spacer(Modifier.height(4.dp))
        }

        if (isLandscape) {
            Row(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
                for (pane in listOf(nowPlayingPane, controlsPane)) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        content = pane,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                nowPlayingPane()
                Spacer(Modifier.height(16.dp))
                controlsPane()
            }
        }
    }

    if (showMusicSheet) {
        MusicSourceSheet(
            uiState = uiState,
            engine = engine,
            onDismiss = { showMusicSheet = false },
            onOpenPlaylistSettings = {
                showMusicSheet = false
                onOpenPlaylist()
            },
        )
    }

    if (showSpeakerSheet) {
        SpeakerPickerBottomSheet(
            uiState = uiState,
            engine = engine,
            onDismiss = { showSpeakerSheet = false },
            onOpenFullOptions = {
                showSpeakerSheet = false
                onOpenOptions()
            },
        )
    }

    if (showPreListenWakeDialog) {
        AlertDialog(
            onDismissRequest = { showPreListenWakeDialog = false },
            containerColor = Color(0xFF141D27),
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.88f),
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "Zet eerst ${service.label} klaar",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                )
            },
            text = {
                Text(
                    text = "Dan neemt je lijst het bij het eerste reclameblok zeker over:\n\n" +
                        "1. Tik op 'Zet klaar'. Je lijst start in ${service.label}\n" +
                        "2. Zet daar 🔀 Shuffle aan\n" +
                        "3. Ga terug naar deze app. Wij pauzeren de muziek en starten Radio 2",
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPreListenWakeDialog = false
                        engine.beginMusicWakeFlow(context, startRadioOnReturn = true)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = brand.accent,
                        contentColor = brand.onAccent,
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Zet klaar", fontWeight = FontWeight.ExtraBold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showPreListenWakeDialog = false
                        engine.skipMusicAppWakePrompt()
                        Radio2ForegroundService.start(context)
                    },
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Direct naar Radio 2", color = Color.White)
                }
            },
        )
    }

    if (uiState.musicAppSleepingWarning) {
        AlertDialog(
            onDismissRequest = { engine.dismissMusicAppSleepingWarning() },
            containerColor = Color(0xFF141D27),
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.86f),
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "${service.label} speelt niet",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                )
            },
            text = {
                Text(
                    text = if (uiState.mediaAccessGranted) {
                        "Start je lijst opnieuw. Na de reclame gaat de app vanzelf terug naar Radio 2."
                    } else {
                        "Start je lijst opnieuw. Na de reclame gaat de app vanzelf terug naar Radio 2.\n\nGebeurt dit vaker? Zet dan 'Directe bediening' aan bij Muziek tijdens reclame."
                    },
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        engine.beginMusicWakeFlow(context, startRadioOnReturn = false)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = brand.accent,
                        contentColor = brand.onAccent,
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Start ${service.brand.shortLabel}", fontWeight = FontWeight.ExtraBold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { engine.dismissMusicAppSleepingWarning() },
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Sluiten", color = Color.White)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeakerPickerBottomSheet(
    uiState: RadioUiState,
    engine: Radio2Engine,
    onDismiss: () -> Unit,
    onOpenFullOptions: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cfg = uiState.settings

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121A23),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Kies geluidsoutput",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "Schakel direct naar een andere speaker",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .clickable {
                            engine.scanSonos()
                            engine.scanDlnaDevices()
                            engine.scanChromecastDevices()
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Zoek speakers",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = if (uiState.isScanningSonos || uiState.isScanningDlna || uiState.isScanningChromecast) "Zoeken..." else "Ververs",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            // 1. Sonos speakers (discovered list, or saved speaker fallback)
            if (uiState.sonosSpeakers.isNotEmpty()) {
                uiState.sonosSpeakers.forEach { spk ->
                    val isActive = cfg.outputMode == OutputMode.SONOS && cfg.sonosSpeakerIp == spk.ip
                    SpeakerPickerRow(
                        title = "Sonos • ${spk.groupLabel}",
                        subtitle = if (isActive) "Verbonden via WiFi" else "Sonos speaker (${spk.ip})",
                        isActive = isActive,
                        onClick = {
                            engine.switchOutputQuick(OutputMode.SONOS, sonosSpeaker = spk)
                            onDismiss()
                        },
                    )
                }
            } else if (cfg.sonosSpeakerIp.isNotBlank()) {
                val isActive = cfg.outputMode == OutputMode.SONOS
                SpeakerPickerRow(
                    title = "Sonos • ${cfg.sonosSpeakerName.ifBlank { cfg.sonosSpeakerIp }}",
                    subtitle = if (uiState.isScanningSonos) "Andere Sonos-kamers zoeken..." else "Opgeslagen Sonos speaker",
                    isActive = isActive,
                    onClick = {
                        engine.switchOutputQuick(OutputMode.SONOS)
                        onDismiss()
                    },
                )
            }

            val castSupported = cfg.musicService.supports(OutputMode.CHROMECAST)
            if (!castSupported) {
                Text(
                    "Chromecast en WiFi-speakers werken alleen met Spotify. Google biedt voor YouTube Music geen bediening aan andere apps. " +
                        "Tip: cast via Google Home het geluid van je hele telefoon en kies hier 'Telefoon / Bluetooth'.",
                    color = TextMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                )
            }

            // 2. WiFi / DLNA speakers
            if (!castSupported) {
                // explained above
            } else if (uiState.dlnaDevices.isNotEmpty()) {
                uiState.dlnaDevices.forEach { dev ->
                    val isActive = cfg.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT && cfg.dlnaDeviceIp == dev.ip
                    SpeakerPickerRow(
                        title = "WiFi • ${dev.name}",
                        subtitle = dev.manufacturer.ifBlank { "WiFi-speaker (${dev.ip})" },
                        isActive = isActive,
                        onClick = {
                            engine.switchOutputQuick(OutputMode.DLNA_SPOTIFY_CONNECT, dlnaDevice = dev)
                            onDismiss()
                        },
                    )
                }
            } else if (cfg.dlnaAvTransportUrl.isNotBlank()) {
                val isActive = cfg.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT
                SpeakerPickerRow(
                    title = "WiFi • ${cfg.dlnaDeviceName.ifBlank { "WiFi-speaker" }}",
                    subtitle = "Opgeslagen WiFi-speaker",
                    isActive = isActive,
                    onClick = {
                        engine.switchOutputQuick(OutputMode.DLNA_SPOTIFY_CONNECT)
                        onDismiss()
                    },
                )
            }

            // 3. Chromecast devices
            if (!castSupported) {
                // explained above
            } else if (uiState.chromecastDevices.isNotEmpty()) {
                uiState.chromecastDevices.forEach { dev ->
                    val isActive = cfg.outputMode == OutputMode.CHROMECAST && cfg.chromecastIp == dev.ip && cfg.chromecastPort == dev.port
                    SpeakerPickerRow(
                        title = "Cast • ${dev.name}",
                        subtitle = "${dev.model} (${dev.ip})",
                        isActive = isActive,
                        onClick = {
                            engine.switchOutputQuick(OutputMode.CHROMECAST, chromecastDevice = dev)
                            onDismiss()
                        },
                    )
                }
            } else if (cfg.chromecastIp.isNotBlank()) {
                val isActive = cfg.outputMode == OutputMode.CHROMECAST
                SpeakerPickerRow(
                    title = "Cast • ${cfg.chromecastName.ifBlank { cfg.chromecastIp }}",
                    subtitle = "Opgeslagen Chromecast",
                    isActive = isActive,
                    onClick = {
                        engine.switchOutputQuick(OutputMode.CHROMECAST)
                        onDismiss()
                    },
                )
            }

            // 4. Always offer Telefoon / Bluetooth
            val isPhoneActive = cfg.outputMode == OutputMode.PHONE_BLUETOOTH
            SpeakerPickerRow(
                title = "Telefoon / Bluetooth",
                subtitle = "Speelt via dit toestel of gekoppelde Bluetooth-speaker",
                isActive = isPhoneActive,
                onClick = {
                    engine.switchOutputQuick(OutputMode.PHONE_BLUETOOTH)
                    onDismiss()
                },
            )

            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenFullOptions)
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Afspeellijst, gevoeligheid & alle opties",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "Open →",
                    color = TopGoldLight,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun SpeakerPickerRow(
    title: String,
    subtitle: String,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isActive) RadioRed.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.05f))
            .border(
                width = 1.dp,
                color = if (isActive) RadioRed.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f),
                shape = RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (isActive) RadioRed else Color.White.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            ConnectSpeakerIcon(
                tint = if (isActive) Color.White else Color.White.copy(alpha = 0.75f),
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = if (isActive) Color(0xFFFFB2B7) else TextMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isActive) {
            Text(
                text = "Actief",
                color = Color(0xFFFF6B74),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

@Composable
private fun ConnectSpeakerIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = size.minDimension * 0.10f, cap = StrokeCap.Round)
        val bodyW = w * 0.66f
        val bodyH = h * 0.86f
        val left = (w - bodyW) / 2f
        val top = (h - bodyH) / 2f
        drawRoundRect(
            color = tint,
            topLeft = Offset(left, top),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
            style = stroke,
        )
        // Top tweeter dot
        drawCircle(
            color = tint,
            radius = size.minDimension * 0.065f,
            center = Offset(w / 2f, top + bodyH * 0.25f),
        )
        // Bottom woofer ring
        drawCircle(
            color = tint,
            radius = bodyW * 0.27f,
            center = Offset(w / 2f, top + bodyH * 0.66f),
            style = stroke,
        )
    }
}

@Composable
private fun SourceSegmentedSwitcher(
    isRadioMode: Boolean,
    service: MusicService,
    isPlaying: Boolean,
    onSelectRadio: () -> Unit,
    onSelectMusic: () -> Unit,
) {
    val brand = service.brand
    val radioBg by animateColorAsState(
        targetValue = if (isRadioMode) RadioRed else Color.Transparent,
        animationSpec = tween(durationMillis = 280),
        label = "radioSegmentBg",
    )
    val musicBg by animateColorAsState(
        targetValue = if (!isRadioMode) brand.accent else Color.Transparent,
        animationSpec = tween(durationMillis = 280),
        label = "musicSegmentBg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(99.dp))
            .background(Color.Black.copy(alpha = 0.44f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(99.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: NPO Radio 2
        Row(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (isRadioMode) Modifier.shadow(10.dp, RoundedCornerShape(99.dp), ambientColor = RadioRed, spotColor = RadioRed)
                    else Modifier
                )
                .clip(RoundedCornerShape(99.dp))
                .background(radioBg)
                .selectable(isRadioMode, role = Role.Tab, onClick = onSelectRadio)
                .padding(vertical = 13.dp, horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            val contentTint = if (isRadioMode) Color.White else Color.White.copy(alpha = 0.70f)
            RadioWavesIcon(tint = contentTint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                text = "Radio 2",
                color = contentTint,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                maxLines = 1,
            )
            Spacer(Modifier.width(7.dp))
            MiniEqualizer(
                color = Color.White,
                active = isRadioMode && isPlaying,
                modifier = Modifier.alpha(if (isRadioMode) 1f else 0f),
            )
        }

        // Right: music during commercials
        Row(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (!isRadioMode) Modifier.shadow(10.dp, RoundedCornerShape(99.dp), ambientColor = brand.accent, spotColor = brand.accent)
                    else Modifier
                )
                .clip(RoundedCornerShape(99.dp))
                .background(musicBg)
                .selectable(!isRadioMode, role = Role.Tab, onClick = onSelectMusic)
                .padding(vertical = 13.dp, horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            val contentTint = if (!isRadioMode) brand.onAccent else Color.White.copy(alpha = 0.70f)
            if (service == MusicService.SPOTIFY) {
                val waveCutout = if (!isRadioMode) brand.accent else Color(0xFF0E141B)
                SpotifyWavesIcon(tint = contentTint, waveColor = waveCutout, modifier = Modifier.size(16.dp))
            } else {
                MusicServiceIcon(service, Modifier.size(18.dp).alpha(if (isRadioMode) 0.75f else 1f))
            }
            Spacer(Modifier.width(7.dp))
            Text(
                text = brand.shortLabel,
                color = contentTint,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                maxLines = 1,
            )
            Spacer(Modifier.width(7.dp))
            MiniEqualizer(
                color = brand.onAccent,
                active = !isRadioMode && isPlaying,
                modifier = Modifier.alpha(if (!isRadioMode) 1f else 0f),
            )
        }
    }
}

/** Explains during a break what the app is waiting for, and when it returns at the latest. */
internal fun breakStatusText(uiState: RadioUiState): String {
    if (uiState.playbackMode == PlaybackMode.MANUAL_MUSIC) return "Na het volgende reclameblok terug naar Radio 2"
    val phase = when (uiState.newsStage) {
        NewsStage.NEWS_TRAFFIC -> "Nieuws en verkeer overslaan"
        NewsStage.SECOND_BLOCK -> "Reclameblok 2 overslaan"
        NewsStage.NONE -> "Reclame overslaan"
    }
    val left = uiState.safetyRemainingSeconds ?: return phase
    return "$phase • nog max. ${left / 60}:${(left % 60).toString().padStart(2, '0')}"
}

@Composable
private fun MusicSourceCard(uiState: RadioUiState, onOpen: () -> Unit, onPrepare: () -> Unit) {
    val cfg = uiState.settings
    val brand = cfg.musicService.brand
    val onPhone = cfg.outputMode == OutputMode.PHONE_BLUETOOTH
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.13f), RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClickLabel = "Muziek kiezen", onClick = onOpen)
            .padding(start = 14.dp, end = 8.dp)
            .heightIn(min = 58.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MusicServiceIcon(cfg.musicService, Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                text = "TIJDENS RECLAME",
                color = brand.highlight,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.7.sp,
                maxLines = 1,
            )
            Text(
                text = cfg.activePlaylistName.ifBlank { "Kies een afspeellijst" },
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            onPhone && !uiState.musicAppPrimed -> Button(
                onClick = onPrepare,
                colors = ButtonDefaults.buttonColors(containerColor = brand.accent, contentColor = brand.onAccent),
                shape = RoundedCornerShape(12.dp),
            ) { Text("Zet klaar", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) }
            onPhone -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(end = 6.dp),
            ) {
                Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF9DF5BC), modifier = Modifier.size(18.dp))
                Text("Klaar", color = Color(0xFF9DF5BC), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            else -> Icon(
                Icons.Rounded.ChevronRight,
                null,
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.padding(end = 6.dp).size(20.dp),
            )
        }
    }
}

@Composable
private fun RadioWavesIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val stroke = Stroke(width = size.minDimension * 0.11f, cap = StrokeCap.Round)

        // Center broadcast dot
        drawCircle(color = tint, radius = size.minDimension * 0.12f, center = Offset(cx, cy))

        // Inner left & right waves
        val rInner = size.minDimension * 0.27f
        val innerTopLeft = Offset(cx - rInner, cy - rInner)
        val innerSize = Size(rInner * 2f, rInner * 2f)
        drawArc(color = tint, startAngle = 138f, sweepAngle = 84f, useCenter = false, topLeft = innerTopLeft, size = innerSize, style = stroke)
        drawArc(color = tint, startAngle = -42f, sweepAngle = 84f, useCenter = false, topLeft = innerTopLeft, size = innerSize, style = stroke)

        // Outer left & right waves
        val rOuter = size.minDimension * 0.44f
        val outerTopLeft = Offset(cx - rOuter, cy - rOuter)
        val outerSize = Size(rOuter * 2f, rOuter * 2f)
        drawArc(color = tint, startAngle = 136f, sweepAngle = 88f, useCenter = false, topLeft = outerTopLeft, size = outerSize, style = stroke)
        drawArc(color = tint, startAngle = -44f, sweepAngle = 88f, useCenter = false, topLeft = outerTopLeft, size = outerSize, style = stroke)
    }
}

@Composable
internal fun SpotifyWavesIcon(tint: Color, waveColor: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val radius = size.minDimension * 0.48f
        drawCircle(color = tint, radius = radius, center = Offset(w / 2f, h / 2f))

        fun drawWave(yFrac: Float, xInsetFrac: Float, archFrac: Float, strokeFrac: Float) {
            val path = Path().apply {
                moveTo(w * xInsetFrac, h * (yFrac + archFrac * 0.25f))
                quadraticTo(
                    w * 0.52f,
                    h * (yFrac - archFrac),
                    w * (1f - xInsetFrac + 0.03f),
                    h * (yFrac + archFrac * 0.55f),
                )
            }
            drawPath(
                path = path,
                color = waveColor,
                style = Stroke(width = size.minDimension * strokeFrac, cap = StrokeCap.Round),
            )
        }

        drawWave(yFrac = 0.37f, xInsetFrac = 0.22f, archFrac = 0.09f, strokeFrac = 0.095f)
        drawWave(yFrac = 0.53f, xInsetFrac = 0.26f, archFrac = 0.08f, strokeFrac = 0.082f)
        drawWave(yFrac = 0.68f, xInsetFrac = 0.30f, archFrac = 0.07f, strokeFrac = 0.072f)
    }
}

@Composable
private fun MiniEqualizer(color: Color, active: Boolean, modifier: Modifier = Modifier) {
    // No infinite animation while nothing plays: that would redraw the screen 60x per second for nothing
    if (active) AnimatedEqualizer(color, modifier) else EqualizerBars(color, listOf(0.38f, 0.62f, 0.42f), modifier)
}

@Composable
private fun AnimatedEqualizer(color: Color, modifier: Modifier) {
    val transition = rememberInfiniteTransition(label = "eqTransition")
    val bar1 by transition.animateFloat(
        initialValue = 0.32f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(460), RepeatMode.Reverse),
        label = "eq1",
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 0.28f,
        animationSpec = infiniteRepeatable(tween(580), RepeatMode.Reverse),
        label = "eq2",
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(400), RepeatMode.Reverse),
        label = "eq3",
    )
    EqualizerBars(color, listOf(bar1, bar2, bar3), modifier)
}

@Composable
private fun EqualizerBars(color: Color, heights: List<Float>, modifier: Modifier) {
    Canvas(modifier = modifier.size(width = 13.dp, height = 13.dp)) {
        val barWidth = size.width * 0.22f
        val gap = (size.width - barWidth * 3f) / 2f
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        heights.forEachIndexed { i, frac ->
            val bh = (size.height * frac).coerceAtLeast(barWidth)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barWidth + gap), size.height - bh),
                size = Size(barWidth, bh),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun Top2000MiniCol(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val noPadStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 10.5.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.7.sp,
            maxLines = 1,
            style = noPadStyle,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 15.5.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            style = noPadStyle,
        )
    }
}

/**
 * Extracts a pleasing, saturated ambient glow color from album artwork for the Full-Bleed background.
 */
private fun extractAmbientColor(bitmap: Bitmap, fallback: Color): Color {
    return runCatching {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return fallback
        val steps = 12
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var weightSum = 0.0
        val hsv = FloatArray(3)
        for (ix in 1 until steps) {
            for (iy in 1 until steps) {
                val px = bitmap.getPixel((w * ix) / steps, (h * iy) / steps)
                val r = android.graphics.Color.red(px)
                val g = android.graphics.Color.green(px)
                val b = android.graphics.Color.blue(px)
                android.graphics.Color.RGBToHSV(r, g, b, hsv)
                val sat = hsv[1]
                val v = hsv[2]
                // Prefer colorful mid-bright pixels over pure black/white
                if (v < 0.14f || v > 0.96f) continue
                val weight = 0.2 + sat * sat * 2.5
                rSum += r * weight
                gSum += g * weight
                bSum += b * weight
                weightSum += weight
            }
        }
        if (weightSum < 1.0) return fallback
        Color(
            red = ((rSum / weightSum) / 255.0).toFloat().coerceIn(0.08f, 0.92f),
            green = ((gSum / weightSum) / 255.0).toFloat().coerceIn(0.08f, 0.92f),
            blue = ((bSum / weightSum) / 255.0).toFloat().coerceIn(0.08f, 0.92f),
            alpha = 1f,
        )
    }.getOrDefault(fallback)
}

internal enum class SettingsSubPage {
    PLAYLIST,
    SPEAKER,
    TIMING,
    DETECTOR,
    LOGBOOK,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OptionsScreen(
    uiState: RadioUiState,
    engine: Radio2Engine,
    startPage: SettingsSubPage? = null,
    onBack: () -> Unit,
    onOpenSetup: () -> Unit,
) {
    val context = LocalContext.current
    val service = uiState.settings.musicService
    var activeSubPage by rememberSaveable { mutableStateOf(startPage) }
    var pendingImportKind by remember { mutableStateOf("intro") }
    BackHandler(enabled = activeSubPage != null) {
        activeSubPage = null
    }

    val jinglePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            var name = "custom_${System.currentTimeMillis()}.mp4"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    name = cursor.getString(idx) ?: name
                }
            }
            Toast.makeText(context, "Jingle verwerken...", Toast.LENGTH_SHORT).show()
            engine.importCustomJingle(pendingImportKind, uri, name) { res ->
                val msg = res.fold(
                    onSuccess = { "Jingle toegevoegd: $it" },
                    onFailure = { "Fout: ${it.message}" },
                )
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val activePlaylistLabel = uiState.settings.activePlaylistName.ifBlank { "Kies een afspeellijst" }
    val activeSpeakerLabel = when (uiState.settings.outputMode) {
        OutputMode.SONOS -> {
            val room = uiState.settings.sonosSpeakerName
            if (room.isNotBlank()) "Sonos • $room" else "Sonos"
        }
        OutputMode.DLNA_SPOTIFY_CONNECT -> {
            val spk = uiState.settings.dlnaDeviceName
            if (spk.isNotBlank()) "WiFi • $spk" else "WiFi-speaker"
        }
        OutputMode.CHROMECAST -> {
            val cast = uiState.settings.chromecastName
            if (cast.isNotBlank()) "Cast • $cast" else "Chromecast"
        }
        OutputMode.PHONE_BLUETOOTH -> "Telefoon / Bluetooth"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to RadioRed.copy(alpha = 0.24f),
                        0.32f to BgDark,
                        1.0f to Color(0xFF060A0E),
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            val pageTitle = when (activeSubPage) {
                null -> "Instellingen"
                SettingsSubPage.PLAYLIST -> "Muziek tijdens reclame"
                SettingsSubPage.SPEAKER -> "Speaker & koppeling"
                SettingsSubPage.TIMING -> "Terugschakelen & timing"
                SettingsSubPage.DETECTOR -> "Herkenning & gevoeligheid"
                SettingsSubPage.LOGBOOK -> "Logboek & statistieken"
            }
            val pageSubtitle = when (activeSubPage) {
                null -> "Top 2000 Non-Stop"
                SettingsSubPage.PLAYLIST -> "Spotify of YouTube Music, met je eigen lijst"
                SettingsSubPage.SPEAKER -> "Geluidsoutput en speaker-instellingen"
                SettingsSubPage.TIMING -> "Noodrem per blok, buffer en crossfade"
                SettingsSubPage.DETECTOR -> "Live jingle-herkenning en drempelwaarden"
                SettingsSubPage.LOGBOOK -> "Overgeslagen reclame en gebeurtenissen"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable {
                            if (activeSubPage != null) activeSubPage = null else onBack()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Terug",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(pageTitle, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                    Text(pageSubtitle, color = TextMuted, fontSize = 12.sp)
                }
            }

            when (activeSubPage) {
                null -> {
                    // GROUP 1: AFSPELEN
                    SettingsGroupSection("AFSPELEN") {
                        SettingsNavRow(
                            title = "Muziek tijdens reclame",
                            subtitle = "${service.label} • $activePlaylistLabel",
                            subtitleColor = TopGoldLight,
                            onClick = { activeSubPage = SettingsSubPage.PLAYLIST },
                        )
                        SettingsRowDivider()
                        SettingsNavRow(
                            title = "Speaker & koppeling",
                            subtitle = activeSpeakerLabel,
                            onClick = { activeSubPage = SettingsSubPage.SPEAKER },
                        )
                    }

                    // GROUP 2: RECLAME-SKIP
                    SettingsGroupSection("RECLAME-SKIP") {
                        SettingsSwitchRow(
                            title = "Nieuws & verkeer overslaan",
                            subtitle = "Je muziek speelt rond het hele uur door tot na het 2e blok",
                            checked = uiState.settings.skipNewsAndTraffic,
                            onCheckedChange = { v -> engine.updateSettings { it.copy(skipNewsAndTraffic = v) } },
                        )
                        SettingsRowDivider()
                        SettingsSwitchRow(
                            title = "Nummer hervatten",
                            subtitle = "Ga bij het volgende blok verder waar je was gebleven",
                            checked = uiState.settings.resumeTrackEachBreak,
                            onCheckedChange = { v -> engine.updateSettings { it.copy(resumeTrackEachBreak = v) } },
                        )
                        SettingsRowDivider()
                        val minStr = "${"%.0f".format(uiState.settings.safetyTimeoutMinutes)} min/blok"
                        SettingsNavRow(
                            title = "Automatisch terugschakelen & timing",
                            subtitle = "Noodrem $minStr • ${"%.0f".format(uiState.settings.delaySeconds)}s buffer",
                            onClick = { activeSubPage = SettingsSubPage.TIMING },
                        )
                    }

                    // GROUP 3: GEAVANCEERD
                    SettingsGroupSection("GEAVANCEERD") {
                        SettingsNavRow(
                            title = "Herkenningsmeter & gevoeligheid",
                            subtitle = if (uiState.settings.detectionMethod == DetectionMethod.WAVEFORM) {
                                "Geluidsgolf (nieuw)"
                            } else {
                                "Klankpatroon • Intro ${(uiState.settings.introThreshold * 100).roundToInt()}% • Outro ${(uiState.settings.outroThreshold * 100).roundToInt()}%"
                            },
                            onClick = { activeSubPage = SettingsSubPage.DETECTOR },
                        )
                        SettingsRowDivider()
                        val m = uiState.totalCommercialSeconds / 60
                        SettingsNavRow(
                            title = "Logboek & statistieken",
                            subtitle = "${uiState.blocksSkipped} blokken • ${m} min reclame overgeslagen",
                            onClick = { activeSubPage = SettingsSubPage.LOGBOOK },
                        )
                        SettingsRowDivider()
                        SettingsNavRow(
                            title = "Setup-wizard opnieuw doorlopen",
                            subtitle = "Kies opnieuw output en doorloop de instelhulp",
                            titleColor = Color(0xFFFF8B92),
                            onClick = onOpenSetup,
                        )
                    }
                }

                SettingsSubPage.PLAYLIST -> {
                    MusicServicePicker(uiState, engine::selectMusicService)
                    SettingsGroupSection("AFSPEELLIJST") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (uiState.settings.outputMode == OutputMode.SONOS) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("Sonos Favorieten", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    if (uiState.settings.sonosSpeakerIp.isNotBlank()) {
                                        Text(
                                            "↻ Vernieuwen",
                                            color = TopGoldLight,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable { engine.loadSonosFavorites(uiState.settings.sonosSpeakerIp) },
                                        )
                                    }
                                }
                                if (uiState.sonosFavorites.isNotEmpty()) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        uiState.sonosFavorites.forEach { fav ->
                                            FilterChip(
                                                selected = uiState.settings.activeSonosFavorite == fav.title,
                                                onClick = { engine.selectSonosFavorite(fav.title) },
                                                label = { Text(if (fav.isSpotify) "🎵 ${fav.title}" else fav.title) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = SpotifyGreen.copy(alpha = 0.25f),
                                                    selectedLabelColor = Color(0xFF7CF5A4),
                                                ),
                                            )
                                        }
                                    }
                                } else {
                                    Text("Tik op Vernieuwen om je Sonos Favorieten op te halen.", color = TextMuted, fontSize = 12.5.sp)
                                }
                                Text(
                                    "Staat je lijst er niet bij? Koppel ${service.label} in de Sonos-app, voeg de lijst toe aan Sonos Favorieten en tik op Vernieuwen.",
                                    color = TextMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            } else if (uiState.settings.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT) {
                                DlnaSpotifyConnectSetupSection(uiState = uiState, engine = engine, isChromecast = false)
                            } else if (uiState.settings.outputMode == OutputMode.CHROMECAST) {
                                DlnaSpotifyConnectSetupSection(uiState = uiState, engine = engine, isChromecast = true)
                            } else {
                                PhonePlaylistSection(uiState, engine)
                                if (service == MusicService.SPOTIFY && !uiState.mediaAccessGranted) {
                                    SpotifyBroadcastInstructionCard()
                                }
                            }
                        }
                    }
                }

                SettingsSubPage.SPEAKER -> {
                    SettingsGroupSection("GELUIDSOUTPUT") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = uiState.settings.outputMode == OutputMode.SONOS,
                                    onClick = {
                                        engine.switchOutputQuick(OutputMode.SONOS)
                                        if (uiState.sonosSpeakers.isEmpty()) engine.scanSonos()
                                    },
                                    label = { Text("🔊 Sonos", fontWeight = FontWeight.SemiBold) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = RadioRed,
                                        selectedLabelColor = Color.White,
                                    ),
                                )
                                FilterChip(
                                    enabled = service.supports(OutputMode.DLNA_SPOTIFY_CONNECT),
                                    selected = uiState.settings.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT,
                                    onClick = {
                                        engine.switchOutputQuick(OutputMode.DLNA_SPOTIFY_CONNECT)
                                        if (uiState.dlnaDevices.isEmpty()) engine.scanDlnaDevices()
                                        if (uiState.spotifyLoggedIn && uiState.spotifyDevices.isEmpty()) engine.refreshSpotifyConnectData()
                                    },
                                    label = { Text("📡 WiFi-speaker", fontWeight = FontWeight.SemiBold) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = RadioRed,
                                        selectedLabelColor = Color.White,
                                    ),
                                )
                                FilterChip(
                                    enabled = service.supports(OutputMode.CHROMECAST),
                                    selected = uiState.settings.outputMode == OutputMode.CHROMECAST,
                                    onClick = {
                                        engine.switchOutputQuick(OutputMode.CHROMECAST)
                                        if (uiState.chromecastDevices.isEmpty()) engine.scanChromecastDevices()
                                        if (uiState.spotifyLoggedIn && uiState.spotifyDevices.isEmpty()) engine.refreshSpotifyConnectData()
                                    },
                                    label = { Text("📺 Chromecast", fontWeight = FontWeight.SemiBold) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = RadioRed,
                                        selectedLabelColor = Color.White,
                                    ),
                                )
                                FilterChip(
                                    selected = uiState.settings.outputMode == OutputMode.PHONE_BLUETOOTH,
                                    onClick = { engine.switchOutputQuick(OutputMode.PHONE_BLUETOOTH) },
                                    label = { Text("🎧 Telefoon / BT", fontWeight = FontWeight.SemiBold) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = RadioRed,
                                        selectedLabelColor = Color.White,
                                    ),
                                )
                            }

                            if (uiState.settings.outputMode == OutputMode.SONOS) {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("Sonos-kamers", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    OutlinedButton(onClick = { engine.scanSonos() }, enabled = !uiState.isScanningSonos) {
                                        Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(if (uiState.isScanningSonos) "Zoeken..." else "Ververs", fontSize = 12.sp)
                                    }
                                }
                                if (uiState.sonosSpeakers.isNotEmpty()) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        uiState.sonosSpeakers.forEach { spk ->
                                            FilterChip(
                                                selected = uiState.settings.sonosSpeakerIp == spk.ip,
                                                onClick = { engine.switchOutputQuick(OutputMode.SONOS, sonosSpeaker = spk) },
                                                label = { Text(spk.groupLabel) },
                                            )
                                        }
                                    }
                                }
                            } else if (uiState.settings.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT) {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                DlnaSpotifyConnectSetupSection(uiState = uiState, engine = engine, isChromecast = false)
                            } else if (uiState.settings.outputMode == OutputMode.CHROMECAST) {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                DlnaSpotifyConnectSetupSection(uiState = uiState, engine = engine, isChromecast = true)
                            } else {
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                Text(
                                    "Geluid speelt rechtstreeks via je telefoon, oortjes, auto of Bluetooth-speaker. Je kunt op het hoofdscherm ook altijd direct op de onderste speaker-balk tikken om te wisselen.",
                                    color = TextMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                )
                            }
                        }
                    }
                }

                SettingsSubPage.TIMING -> {
                    SettingsGroupSection("AUTOMATISCH TERUGSCHAKELEN (NOODREM PER BLOK)") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Maximale tijd per reclameblok", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("${"%.1f".format(uiState.settings.safetyTimeoutMinutes)} min", color = TopGoldLight, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Slider(
                                value = uiState.settings.safetyTimeoutMinutes,
                                onValueChange = { v -> engine.updateSettings { it.copy(safetyTimeoutMinutes = (v * 2).roundToInt() / 2f) } },
                                valueRange = 2f..15f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = RadioRed,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                                ),
                            )
                            FailSafeExplanationCard(
                                safetyMinutes = uiState.settings.safetyTimeoutMinutes,
                                initiallyExpanded = true,
                            )
                        }
                    }

                    SettingsGroupSection("BUFFER & CROSSFADE") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (uiState.settings.outputMode == OutputMode.SONOS ||
                                uiState.settings.outputMode == OutputMode.DLNA_SPOTIFY_CONNECT ||
                                uiState.settings.outputMode == OutputMode.CHROMECAST
                            ) {
                                SettingsSwitchRow(
                                    title = "Vooruit luisteren op speaker",
                                    subtitle = "Knipt reclame vóór het eerste woord weg via de lokale buffer",
                                    checked = uiState.settings.sonosUseDelayedStream,
                                    onCheckedChange = { v -> engine.updateSettings { it.copy(sonosUseDelayedStream = v) } },
                                    compactPadding = true,
                                )
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            }

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Vooruit-luisterbuffer", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text("${"%.1f".format(uiState.settings.delaySeconds)} sec", color = TopGoldLight, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = uiState.settings.delaySeconds,
                                onValueChange = { v -> engine.updateSettings { it.copy(delaySeconds = (v * 2).roundToInt() / 2f) } },
                                valueRange = 0f..10f,
                            )

                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Crossfade duur", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text("${"%.1f".format(uiState.settings.crossfadeSeconds)} sec", color = TopGoldLight, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(
                                value = uiState.settings.crossfadeSeconds,
                                onValueChange = { v -> engine.updateSettings { it.copy(crossfadeSeconds = (v * 5).roundToInt() / 5f) } },
                                valueRange = 0.4f..4.0f,
                            )
                        }
                    }
                }

                SettingsSubPage.DETECTOR -> {
                    val useWaveform = uiState.settings.detectionMethod == DetectionMethod.WAVEFORM
                    SettingsGroupSection("HERKENNINGSMETHODE") {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            DetectionMethodOption(
                                title = "Geluidsgolf",
                                badge = "nieuw • aanbevolen",
                                explanation = "Vergelijkt de radio rechtstreeks met de jingle-opname. Herkent ook jingles waar doorheen gepraat wordt, en het geluidje vóór het eerste reclameblok. Je hoeft niets in te stellen.",
                                selected = useWaveform,
                                onClick = { engine.updateSettings { it.copy(detectionMethod = DetectionMethod.WAVEFORM) } },
                            )
                            DetectionMethodOption(
                                title = "Klankpatroon",
                                badge = "oud",
                                explanation = "Vergelijkt hoe de jingle ongeveer klinkt. Minder nauwkeurig, maar de gevoeligheid is zelf in te stellen. Handig als Radio 2 een andere jingle gaat gebruiken.",
                                selected = !useWaveform,
                                onClick = { engine.updateSettings { it.copy(detectionMethod = DetectionMethod.CLASSIC) } },
                            )
                        }
                    }

                    SettingsGroupSection("LIVE HERKENNINGSMETER") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Overgang direct testen", color = TextMuted, fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { engine.simulateIntro() }) { Text("Test Intro", fontSize = 12.sp) }
                                    OutlinedButton(onClick = { engine.simulateOutro() }) { Text("Test Outro", fontSize = 12.sp) }
                                }
                            }

                            ScoreGaugeRow(
                                label = "Intro-jingle (start reclame)",
                                score = uiState.introScore,
                                threshold = if (useWaveform) WaveformJingleDetector.JINGLE_THRESHOLD else uiState.settings.introThreshold,
                                barColor = RadioRedBright,
                            )
                            ScoreGaugeRow(
                                label = "Outro-jingle (einde reclame)",
                                score = uiState.outroScore,
                                threshold = if (useWaveform) WaveformJingleDetector.JINGLE_THRESHOLD else uiState.settings.outroThreshold,
                                barColor = SpotifyGreen,
                            )

                            ScoreHistoryChart(
                                uiState = uiState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black.copy(alpha = 0.35f)),
                            )
                        }
                    }

                    SettingsGroupSection(if (useWaveform) "JINGLES" else "GEVOELIGHEID & JINGLES") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!useWaveform) {
                                Text(
                                    "Lager = pakt jingles sneller op; hoger = voorkomt onterecht wisselen.",
                                    color = TextMuted,
                                    fontSize = 12.sp,
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Gevoeligheid Intro", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${(uiState.settings.introThreshold * 100).roundToInt()}%", color = TopGoldLight, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                }
                                Slider(
                                    value = uiState.settings.introThreshold,
                                    onValueChange = { v -> engine.updateSettings { it.copy(introThreshold = v) } },
                                    valueRange = 0.20f..0.90f,
                                )

                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Gevoeligheid Outro", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${(uiState.settings.outroThreshold * 100).roundToInt()}%", color = TopGoldLight, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                }
                                Slider(
                                    value = uiState.settings.outroThreshold,
                                    onValueChange = { v -> engine.updateSettings { it.copy(outroThreshold = v) } },
                                    valueRange = 0.20f..0.90f,
                                )
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                            }
                            Text("Geladen jingles", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                uiState.jingles.joinToString(" • ") { "${it.kind}: ${it.name} (${"%.1f".format(it.durationSeconds)}s)" },
                                color = TextMuted,
                                fontSize = 11.5.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        pendingImportKind = "intro"
                                        jinglePicker.launch(arrayOf("audio/*", "video/*"))
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                                    Text("Intro jingle", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        pendingImportKind = "outro"
                                        jinglePicker.launch(arrayOf("audio/*", "video/*"))
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                                    Text("Outro jingle", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                SettingsSubPage.LOGBOOK -> {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatPill("Reclameblokken", uiState.blocksSkipped.toString(), Modifier.weight(1f))
                        val m = uiState.totalCommercialSeconds / 60
                        val s = uiState.totalCommercialSeconds % 60
                        StatPill("Bespaarde tijd", "${m}m ${s.toString().padStart(2, '0')}s", Modifier.weight(1f))
                    }

                    SettingsGroupSection("MELDINGEN (${uiState.events.size})") {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (uiState.events.isEmpty()) {
                                Text("Nog geen meldingen in deze sessie.", color = TextMuted, fontSize = 12.5.sp, modifier = Modifier.padding(6.dp))
                            }
                            uiState.events.take(40).forEach { ev ->
                                val accent = when (ev.type) {
                                    "intro" -> RadioRedBright
                                    "outro" -> SpotifyGreen
                                    "safety" -> WarnAmber
                                    "manual" -> TopGold
                                    "error" -> Color(0xFFEF4444)
                                    else -> Color(0xFF60A5FA)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.04f))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(width = 3.dp, height = 16.dp).clip(RoundedCornerShape(99.dp)).background(accent))
                                    Text(ev.time, color = TextMuted, fontSize = 11.sp)
                                    Text(ev.message, color = Color.White.copy(alpha = 0.90f), fontSize = 12.sp, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsGroupSection(
    header: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(
            text = header,
            color = Color.White.copy(alpha = 0.70f),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.9.sp,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White.copy(alpha = 0.055f))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp)),
        ) {
            content()
        }
    }
}

@Composable
private fun SettingsRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = Color.White.copy(alpha = 0.08f),
    )
}

@Composable
private fun SettingsNavRow(
    title: String,
    subtitle: String,
    titleColor: Color = Color.White,
    subtitleColor: Color = TextMuted,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = subtitleColor,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.42f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    compactPadding: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(
                horizontal = if (compactPadding) 0.dp else 16.dp,
                vertical = if (compactPadding) 4.dp else 12.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = TextMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = SpotifyGreen,
                uncheckedThumbColor = Color.White.copy(alpha = 0.8f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.16f),
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
fun SpotifyBroadcastInstructionCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark2),
        border = BorderStroke(1.dp, BorderGold.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Live Spotify-titel & Top 2000-notering tonen (optioneel)",
                color = TopGoldLight,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            Text(
                "Muziek werkt altijd zonder deze stap. Wil je op het hoofdscherm óók de albumhoes, titel en Top 2000-notering van Spotify zien?",
                color = TextPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            Text(
                "1. Open Spotify en tik linksboven op je profielfoto\n" +
                    "2. Ga naar Instellingen en privacy → Afspelen\n" +
                    "3. Zet 'Apparaatuitzendstatus' (Device Broadcast Status) aan",
                color = TopGoldLight,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
            )
            Text(
                "Staat dit schuifje er niet bij in jouw Spotify-versie? Dan heeft Spotify het in die versie verborgen — afspelen en reclame overslaan werken gewoon zonder.",
                color = TextMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
        border = BorderStroke(1.dp, BorderDark),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            content()
        }
    }
}

@Composable
private fun DetectionMethodOption(
    title: String,
    badge: String,
    explanation: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) TopGold.copy(alpha = 0.10f) else Color.Transparent)
            .border(1.dp, if (selected) TopGold else Color.White.copy(alpha = 0.12f), shape)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (selected) "●" else "○", color = if (selected) TopGold else TextMuted, fontSize = 14.sp)
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(badge, color = TopGoldLight, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(explanation, color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun ScoreGaugeRow(
    label: String,
    score: Float,
    threshold: Float,
    barColor: Color,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = TextMuted, fontSize = 12.sp)
            Text("${(score * 100).roundToInt()}%", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(SurfaceDark2),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(score.coerceIn(0f, 1f))
                    .height(10.dp)
                    .background(barColor),
            )
            Canvas(Modifier.fillMaxSize()) {
                val x = size.width * threshold.coerceIn(0f, 1f)
                drawLine(TopGold, Offset(x, 0f), Offset(x, size.height), strokeWidth = 4f)
            }
        }
    }
}

@Composable
private fun ScoreHistoryChart(uiState: RadioUiState, modifier: Modifier) {
    Canvas(modifier = modifier.padding(6.dp)) {
        val w = size.width
        val h = size.height
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))

        val useWaveform = uiState.settings.detectionMethod == DetectionMethod.WAVEFORM
        val introThreshold = if (useWaveform) WaveformJingleDetector.JINGLE_THRESHOLD else uiState.settings.introThreshold
        val outroThreshold = if (useWaveform) WaveformJingleDetector.JINGLE_THRESHOLD else uiState.settings.outroThreshold
        val introY = h * (1f - introThreshold.coerceIn(0f, 1f))
        val outroY = h * (1f - outroThreshold.coerceIn(0f, 1f))
        drawLine(RadioRedBright.copy(alpha = 0.55f), Offset(0f, introY), Offset(w, introY), strokeWidth = 2f, pathEffect = dash)
        drawLine(SpotifyGreen.copy(alpha = 0.55f), Offset(0f, outroY), Offset(w, outroY), strokeWidth = 2f, pathEffect = dash)

        val hist = uiState.scoreHistory
        if (hist.size < 2) return@Canvas
        val maxPts = 120
        val stepX = w / (maxPts - 1)
        val startX = w - (hist.size - 1) * stepX

        val introPath = Path()
        val outroPath = Path()
        hist.forEachIndexed { idx, pt ->
            val x = startX + idx * stepX
            val iy = h * (1f - pt.intro.coerceIn(0f, 1f))
            val oy = h * (1f - pt.outro.coerceIn(0f, 1f))
            if (idx == 0) {
                introPath.moveTo(x, iy)
                outroPath.moveTo(x, oy)
            } else {
                introPath.lineTo(x, iy)
                outroPath.lineTo(x, oy)
            }
        }
        drawPath(introPath, RadioRedBright, style = Stroke(width = 3f))
        drawPath(outroPath, SpotifyGreen, style = Stroke(width = 3f))
    }
}

@Composable
private fun StatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceDark2)
            .padding(12.dp),
    ) {
        Text(label, color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(2.dp))
        Text(value, color = TopGold, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
    }
}
