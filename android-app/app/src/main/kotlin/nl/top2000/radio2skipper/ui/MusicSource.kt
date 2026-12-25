package nl.top2000.radio2skipper.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.top2000.radio2skipper.model.AppSettings
import nl.top2000.radio2skipper.model.MusicService
import nl.top2000.radio2skipper.model.OutputMode
import nl.top2000.radio2skipper.model.PlaylistLinkStatus
import nl.top2000.radio2skipper.model.RadioUiState
import nl.top2000.radio2skipper.playback.MusicSessionBridge
import nl.top2000.radio2skipper.service.Radio2Engine
import nl.top2000.radio2skipper.ui.theme.TextMuted
import nl.top2000.radio2skipper.ui.theme.TopGold
import nl.top2000.radio2skipper.ui.theme.TopGoldLight
import nl.top2000.radio2skipper.ui.theme.WarnAmber
import nl.top2000.radio2skipper.ui.theme.brand

/** Bottom sheet to choose what plays during commercials, reachable with one tap from the player. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicSourceSheet(
    uiState: RadioUiState,
    engine: Radio2Engine,
    onDismiss: () -> Unit,
    onOpenPlaylistSettings: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF121A23),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
    ) {
        MusicSourceSheetContent(uiState, engine, onOpenPlaylistSettings)
    }
}

@Composable
fun MusicSourceSheetContent(
    uiState: RadioUiState,
    engine: Radio2Engine,
    onOpenPlaylistSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Muziek tijdens reclame", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        MusicServicePicker(uiState, engine::selectMusicService)
        if (uiState.settings.outputMode == OutputMode.PHONE_BLUETOOTH) {
            PhonePlaylistSection(uiState, engine)
        } else {
            Text(
                "Lijst: ${uiState.settings.activePlaylistName.ifBlank { "nog niet gekozen" }}",
                color = Color.White,
                fontSize = 14.sp,
            )
            OutlinedButton(onClick = onOpenPlaylistSettings, modifier = Modifier.fillMaxWidth()) {
                Text("Andere lijst kiezen", color = Color.White)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Two large cards; keeps the choice visible instead of hiding it in a menu. */
@Composable
fun MusicServicePicker(uiState: RadioUiState, onSelect: (MusicService) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MusicService.entries.forEach { service ->
            val selected = uiState.settings.musicService == service
            val brand = service.brand
            val subtitle = when (service) {
                MusicService.SPOTIFY ->
                    if (uiState.settings.outputMode == OutputMode.PHONE_BLUETOOTH) {
                        if (uiState.spotifyInstalled) "Via je eigen Spotify-app, zonder inloggen" else "App niet gevonden op dit toestel"
                    } else {
                        "Werkt op alle speakers"
                    }
                MusicService.YOUTUBE_MUSIC -> when {
                    uiState.ytmApps.isEmpty() -> "App niet gevonden op dit toestel"
                    else -> "Via telefoon, Bluetooth of Sonos"
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) brand.accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f))
                    .border(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) brand.accent.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.11f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(service) })
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MusicServiceIcon(service, Modifier.size(30.dp))
                Column(Modifier.weight(1f)) {
                    Text(service.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    Text(subtitle, color = TextMuted, fontSize = 12.5.sp)
                }
                if (selected) {
                    Icon(Icons.Rounded.CheckCircle, "Gekozen", tint = brand.accent, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** Playlist, app variant and permission for playback on this phone. Works for both services. */
@Composable
fun PhonePlaylistSection(uiState: RadioUiState, engine: Radio2Engine) {
    val context = LocalContext.current
    val cfg = uiState.settings
    val service = cfg.musicService
    val brand = service.brand
    val isDefault = when (service) {
        MusicService.SPOTIFY -> cfg.phoneSpotifyPlaylistUrl.contains(AppSettings.DEFAULT_PLAYLIST_ID)
        MusicService.YOUTUBE_MUSIC -> cfg.ytmPlaylistId == AppSettings.DEFAULT_YTM_PLAYLIST_ID
    }
    val appMissing = when (service) {
        MusicService.SPOTIFY -> !uiState.spotifyInstalled
        MusicService.YOUTUBE_MUSIC -> uiState.ytmApps.isEmpty()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Text(
                if (isDefault) "Standaardlijst" else "Jouw lijst",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Text(
                cfg.activePlaylistName,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (appMissing) {
            NoticeCard("${service.label} staat niet op dit toestel. Installeer de app en kom hier terug; hij wordt dan vanzelf herkend.")
        }

        Button(
            onClick = { engine.beginMusicWakeFlow(context, startRadioOnReturn = false) },
            enabled = !appMissing,
            colors = ButtonDefaults.buttonColors(containerColor = brand.accent, contentColor = brand.onAccent),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Icon(
                if (uiState.musicAppPrimed) Icons.Rounded.CheckCircle else Icons.AutoMirrored.Rounded.OpenInNew,
                null,
                Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (uiState.musicAppPrimed) "Staat klaar (opnieuw openen)" else "Zet lijst klaar in ${brand.shortLabel}",
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Text(
            "De lijst start in ${service.label}. Zet daar 🔀 Shuffle aan en ga terug naar deze app. Wij pauzeren de muziek vanzelf.",
            color = TextMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
        )

        PlaylistLinkField(uiState, engine)
        if (!isDefault) {
            TextButton(onClick = { engine.restoreDefaultPlaylist() }) {
                Text("Standaardlijst terugzetten", color = TopGoldLight)
            }
        }

        if (service == MusicService.YOUTUBE_MUSIC && uiState.ytmApps.size > 1) {
            YouTubeMusicAppPicker(uiState, engine)
        }
        MediaAccessCard(uiState)
    }
}

@Composable
private fun PlaylistLinkField(uiState: RadioUiState, engine: Radio2Engine) {
    val clipboard = LocalClipboardManager.current
    var draft by rememberSaveable(uiState.settings.musicService) { mutableStateOf("") }
    val feedback = uiState.playlistLink

    fun submit(text: String) {
        draft = text
        engine.applyPlaylistLink(text) { if (it.status == PlaylistLinkStatus.OK) draft = "" }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("Eigen lijst: plak de link") },
            singleLine = true,
            isError = feedback.status == PlaylistLinkStatus.INVALID,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (draft.isNotBlank()) submit(draft) }),
            trailingIcon = {
                if (draft.isBlank()) {
                    IconButton(onClick = {
                        clipboard.getText()?.text?.takeIf { it.isNotBlank() }?.let { submit(it) }
                    }) { Icon(Icons.Rounded.ContentPaste, "Plak link", tint = Color.White) }
                } else {
                    TextButton(onClick = { submit(draft) }) {
                        Text("Gebruik", color = TopGoldLight, fontWeight = FontWeight.Bold)
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        val color = when (feedback.status) {
            PlaylistLinkStatus.INVALID -> Color(0xFFFF9AA1)
            PlaylistLinkStatus.UNVERIFIED -> WarnAmber
            PlaylistLinkStatus.OK -> Color(0xFF9DF5BC)
            else -> TextMuted
        }
        Text(
            text = feedback.message.ifBlank {
                "Of kies in je muziek-app bij een afspeellijst: Delen → Top 2000 Non-Stop."
            },
            color = color,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
        )
    }
}

@Composable
private fun YouTubeMusicAppPicker(uiState: RadioUiState, engine: Radio2Engine) {
    val active = uiState.settings.ytmPackage
        .takeIf { pkg -> uiState.ytmApps.any { it.packageName == pkg } }
        ?: uiState.ytmApps.first().packageName
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Welke app gebruik je?", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        uiState.ytmApps.forEach { app ->
            val selected = app.packageName == active
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = if (selected) 0.14f else 0.05f))
                    .selectable(selected, role = Role.RadioButton) { engine.selectYouTubeMusicApp(app.packageName) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(app.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(app.packageName, color = TextMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (selected) Icon(Icons.Rounded.CheckCircle, "Gekozen", tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Explains and requests notification access, which Android requires for direct media control. */
@Composable
fun MediaAccessCard(uiState: RadioUiState) {
    val context = LocalContext.current
    val label = uiState.settings.musicService.label
    if (uiState.mediaAccessGranted) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF9DF5BC), modifier = Modifier.size(18.dp))
            Text("Directe bediening van $label staat aan", color = Color.White, fontSize = 13.sp)
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(TopGold.copy(alpha = 0.10f))
            .border(1.dp, TopGold.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Directe bediening aanzetten (aanbevolen)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(
            "Dan start altijd $label en niet per ongeluk een andere app. Je ziet ook titel, albumhoes en Top 2000-notering. " +
                "Android noemt dit 'toegang tot meldingen'. Deze app leest je meldingen niet.",
            color = Color.White.copy(alpha = 0.82f),
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Text(
                "Is de schakelaar grijs? Ga naar App-info van Top 2000 Non-Stop → ⋮ → Beperkte instellingen toestaan, en probeer het opnieuw.",
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
        OutlinedButton(
            onClick = { MusicSessionBridge.openAccessSettings(context) },
            border = BorderStroke(1.dp, TopGoldLight.copy(alpha = 0.7f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Toegang geven", color = TopGoldLight, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun NoticeCard(text: String) {
    Text(
        text = text,
        color = Color.White,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(WarnAmber.copy(alpha = 0.18f))
            .padding(12.dp),
    )
}

@Composable
fun MusicServiceIcon(service: MusicService, modifier: Modifier = Modifier) {
    when (service) {
        MusicService.SPOTIFY -> SpotifyWavesIcon(
            tint = service.brand.accent,
            waveColor = Color(0xFF0E141B),
            modifier = modifier,
        )
        MusicService.YOUTUBE_MUSIC -> YouTubeMusicIcon(modifier)
    }
}

@Composable
private fun YouTubeMusicIcon(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val unit = size.minDimension
        drawCircle(Color(0xFFFF0033), unit * 0.48f, c)
        drawCircle(Color.White, unit * 0.27f, c, style = Stroke(unit * 0.05f))
        val triangle = Path().apply {
            moveTo(c.x - unit * 0.08f, c.y - unit * 0.14f)
            lineTo(c.x + unit * 0.16f, c.y)
            lineTo(c.x - unit * 0.08f, c.y + unit * 0.14f)
            close()
        }
        drawPath(triangle, Color.White)
    }
}
