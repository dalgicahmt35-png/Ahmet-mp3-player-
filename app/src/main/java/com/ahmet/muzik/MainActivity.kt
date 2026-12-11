package com.ahmet.muzik

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import java.net.HttpURLConnection
import java.net.URL
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors

data class Track(val title: String, val artist: String, val uri: String, val isOnline: Boolean = false)

class MainActivity : ComponentActivity() {
 private var controller by mutableStateOf<MediaController?>(null)
 private var tracks by mutableStateOf<List<Track>>(emptyList())
 private var selected by mutableStateOf<Track?>(null)
 private var playbackQueue by mutableStateOf<List<Track>>(emptyList())
 private var queueIndex by mutableIntStateOf(-1)
 private var playing by mutableStateOf(false)
 private var playerExpanded by mutableStateOf(false)
 private var favorites by mutableStateOf<Set<String>>(emptySet())
 private var onlineTracks by mutableStateOf<List<Track>>(emptyList())
 private var onlineLoading by mutableStateOf(false)
 private var onlineError by mutableStateOf<String?>(null)
 private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) loadTracks() }

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  favorites = getSharedPreferences("ahmet_music", Context.MODE_PRIVATE).getStringSet("favorites", emptySet())?.toSet() ?: emptySet()
  setContent {
   MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF1ED760), secondary = Color(0xFFB36BFF), background = Color(0xFF101018), surface = Color(0xFF1C1C29))) {
    MusicHome(tracks, selected, playing, playerExpanded, favorites, controller, onlineTracks, onlineLoading, onlineError, { requestAudioPermission() }, { playTrack(it) }, { searchOnline(it) }, { playOnlineQueue(it) }, {
     controller?.let { c -> if (c.isPlaying) c.pause() else c.play(); playing = c.isPlaying }
    }, { controller?.seekTo(it) }, { toggleFavorite(it) }, { playerExpanded = false }, { playerExpanded = true }, { stopPlayback() }, { skipPrevious() }, { skipNext() })
   }
  }
  // UI is rendered before permission prompts or the Media3 service connection starts.
  window.decorView.post {
   if (!isFinishing && !isDestroyed) {
    connectPlaybackController()
    requestAudioPermission()
   }
  }
 }


 private fun connectPlaybackController() {
  try {
   val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
   val future = MediaController.Builder(this, token).buildAsync()
   future.addListener({
    try {
     if (!isFinishing && !isDestroyed) controller = future.get()
    } catch (_: Exception) {
     controller = null
    }
   }, MoreExecutors.directExecutor())
  } catch (_: Exception) {
   controller = null
  }
 }

 private fun requestAudioPermission() {
  val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
  if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) loadTracks() else permissionLauncher.launch(p)
 }
 private fun loadTracks() {
  val result = mutableListOf<Track>()
  val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
  val projection = arrayOf(MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media._ID)
  contentResolver.query(collection, projection, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, "${MediaStore.Audio.Media.TITLE} ASC")?.use { c ->
   val t = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
   val a = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
   val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
   while (c.moveToNext()) {
    val uri = ContentUris.withAppendedId(collection, c.getLong(idCol)).toString()
    result.add(Track(c.getString(t) ?: "Bilinmeyen şarkı", c.getString(a) ?: "Bilinmeyen sanatçı", uri))
   }
  }
  tracks = result
 }
 private fun searchOnline(query: String) {
  if (query.isBlank()) return
  onlineLoading = true
  onlineError = null
  lifecycleScope.launch {
   try {
    val found = withContext(Dispatchers.IO) {
     val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
     val url = URL("https://api.audius.co/v1/tracks/search?query=" + encoded + "&limit=30&app_name=AhmetMP3Player")
     val connection = (url.openConnection() as HttpURLConnection).apply {
      requestMethod = "GET"
      connectTimeout = 15000
      readTimeout = 20000
     }
     try {
      val body = connection.inputStream.bufferedReader().use { it.readText() }
      val data = JSONObject(body).optJSONArray("data") ?: org.json.JSONArray()
      buildList {
       for (i in 0 until data.length()) {
        val item = data.optJSONObject(i) ?: continue
        if (!item.optBoolean("is_streamable", true)) continue
        val id = item.optString("id")
        if (id.isBlank() || id == "null") continue
        val user = item.optJSONObject("user")
        val title = item.optString("title", "Bilinmeyen şarkı")
        val artist = user?.optString("name", "Bilinmeyen sanatçı") ?: "Bilinmeyen sanatçı"
        val stream = "https://api.audius.co/v1/tracks/" + id + "/stream?app_name=AhmetMP3Player"
        add(Track(title, artist, stream, true))
       }
      }
     } finally { connection.disconnect() }
    }
    onlineTracks = found
    if (found.isEmpty()) onlineError = "Bu arama için çalınabilir parça bulunamadı."
   } catch (e: Exception) {
    onlineError = "İnternet araması başarısız. Bağlantını kontrol edip tekrar dene."
   } finally { onlineLoading = false }
  }
 }
 private fun playOnlineQueue(track: Track) {
  val c = controller ?: return
  val queue = onlineTracks.filter { it.isOnline }
  val index = queue.indexOfFirst { it.uri == track.uri }.coerceAtLeast(0)
  playbackQueue = queue
  queueIndex = index
  try {
   c.setMediaItems(queue.map { MediaItem.fromUri(it.uri) }, index, 0L)
   c.prepare()
   c.play()
   selected = track
   playing = true
  } catch (_: Exception) { playing = false }
 }
 private fun toggleFavorite(track: Track) {
  favorites = if (track.uri in favorites) favorites - track.uri else favorites + track.uri
  getSharedPreferences("ahmet_music", Context.MODE_PRIVATE).edit().putStringSet("favorites", favorites).apply()
 }
 private fun playTrack(track: Track) {
  selected = track
  val queue = tracks
  val index = queue.indexOfFirst { it.uri == track.uri }.coerceAtLeast(0)
  playbackQueue = queue
  queueIndex = index
  controller?.let {
   try {
    it.setMediaItems(queue.map { item -> MediaItem.fromUri(item.uri) }, index, 0L)
    it.prepare()
    it.play()
    playing = true
   } catch (_: Exception) {
    playing = false
   }
  }
 }
 private fun stopPlayback() {
  controller?.let { c -> c.stop(); c.clearMediaItems() }
  playing = false
  selected = null
  playerExpanded = false
  playbackQueue = emptyList()
  queueIndex = -1
 }
 private fun skipPrevious() {
  val c = controller ?: return
  if (queueIndex > 0) {
   queueIndex--
   selected = playbackQueue.getOrNull(queueIndex)
   c.seekToPreviousMediaItem()
  } else c.seekTo(0L)
  playing = c.isPlaying
 }
 private fun skipNext() {
  val c = controller ?: return
  if (queueIndex in 0 until playbackQueue.lastIndex) {
   queueIndex++
   selected = playbackQueue.getOrNull(queueIndex)
   c.seekToNextMediaItem()
   playing = c.isPlaying
  }
 }
 override fun onDestroy() { controller?.release(); super.onDestroy() }
}

@Composable
private fun MusicHome(tracks: List<Track>, selected: Track?, playing: Boolean, playerExpanded: Boolean, favorites: Set<String>,
 controller: MediaController?, onlineTracks: List<Track>, onlineLoading: Boolean, onlineError: String?,
 onRefresh: () -> Unit, onPlay: (Track) -> Unit, onSearchOnline: (String) -> Unit,
 onPlayOnlineQueue: (Track) -> Unit, onToggle: () -> Unit, onSeek: (Long) -> Unit, onFavorite: (Track) -> Unit, onClosePlayer: () -> Unit, onOpenPlayer: () -> Unit, onStopPlayback: () -> Unit, onPrevious: () -> Unit, onNext: () -> Unit) {
 var positionMs by remember { mutableLongStateOf(0L) }
 var durationMs by remember { mutableLongStateOf(0L) }
 var draggingPosition by remember { mutableStateOf<Float?>(null) }
 LaunchedEffect(controller, selected, playing) {
  while (selected != null) {
   val c = controller
   if (c != null) {
    val d = c.duration
    durationMs = if (d != C.TIME_UNSET && d > 0) d else 0L
    if (draggingPosition == null) positionMs = c.currentPosition.coerceAtLeast(0L)
   }
   delay(400)
  }
 }
 var query by remember { mutableStateOf("") }
 var tab by remember { mutableIntStateOf(0) }
 var showFullOnlineList by remember { mutableStateOf(false) }
 val source = if (tab == 1) tracks.filter { it.uri in favorites } else tracks
 val filtered = source.filter { it.title.contains(query, true) || it.artist.contains(query, true) }
 Scaffold(containerColor = Color(0xFF101018), bottomBar = {
  Column {
   selected?.let { track ->
    Row(Modifier.fillMaxWidth().background(Color(0xFF252536)).clickable { onOpenPlayer() }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
     Icon(Icons.Default.MusicNote, null, tint = Color(0xFF1ED760), modifier = Modifier.size(30.dp))
     Column(Modifier.weight(1f).padding(start = 9.dp)) {
      Text(track.title, color = Color.White, maxLines = 1, fontWeight = FontWeight.SemiBold)
      Text(track.artist, color = Color.LightGray, maxLines = 1, style = MaterialTheme.typography.labelSmall)
     }
     IconButton(onClick = onToggle) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Duraklat" else "Oynat", tint = Color(0xFF1ED760)) }
     IconButton(onClick = onStopPlayback) { Icon(Icons.Default.Stop, "Durdur", tint = Color.White) }
    }
   }
   NavigationBar(containerColor = Color(0xFF191925)) {
   NavigationBarItem(tab == 0, { tab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Ana sayfa") })
   NavigationBarItem(tab == 1, { tab = 1 }, icon = { Icon(Icons.Default.Favorite, null) }, label = { Text("Favoriler") })
   NavigationBarItem(tab == 2, { tab = 2 }, icon = { Icon(Icons.Default.LibraryMusic, null) }, label = { Text("Kitaplığım") })
   NavigationBarItem(tab == 3, { tab = 3 }, icon = { Icon(Icons.Default.Language, null) }, label = { Text("İnternet") })
   }
  }
 }) { padding ->
  Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp)) {
   Spacer(Modifier.height(18.dp))
   Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Box(Modifier.size(42.dp).background(Brush.linearGradient(listOf(Color(0xFFFFC857), Color(0xFFFF8A3D))), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
     Text("𝄞", color = Color(0xFF20142F), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }
    Column(Modifier.weight(1f).padding(start = 11.dp)) {
     Text("AHMET MP3 PLAYER", color = Color(0xFFFFD166), fontWeight = FontWeight.ExtraBold, letterSpacing = 1.3.sp)
     Text("MÜZİĞİNİN RİTMİNİ YAKALA", color = Color(0xFFAAA7C4), style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp)
    }
    Text("♫  ♪", color = Color(0xFFB36BFF), style = MaterialTheme.typography.titleLarge)
   }
   Spacer(Modifier.height(14.dp))
   if (tab == 3) {
    Box(
     Modifier.fillMaxWidth()
      .background(
       Brush.linearGradient(listOf(Color(0xFF32145F), Color(0xFF172C55), Color(0xFF0D554F))),
       RoundedCornerShape(24.dp)
      )
      .padding(20.dp)
    ) {
     Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
       Text("KENDİNE İNAN • DUA ET • VAZGEÇME", color = Color(0xFFFFD166), fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, style = MaterialTheme.typography.labelSmall)
       Spacer(Modifier.height(10.dp))
       Text("Ahmet, asla vazgeçme!", color = Color.White, fontWeight = FontWeight.Black, style = MaterialTheme.typography.headlineSmall)
       Spacer(Modifier.height(7.dp))
       Text("İnan ve dua et. Çabalayarak ve gayretle mutlaka hedefine ulaşacaksın.", color = Color(0xFFF1EAFB), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, lineHeight = 27.sp)
      }
      Spacer(Modifier.width(8.dp))
      Text("✦", color = Color(0xFFFFD166), style = MaterialTheme.typography.displayLarge)
     }
    }
   } else {
    Text(if (tab == 1) "Favori şarkıların" else "Müziğin, senin ritmin.", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold)
   }
   Spacer(Modifier.height(14.dp))
   Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF4D278A), Color(0xFF173E56), Color(0xFF126C5B))), RoundedCornerShape(24.dp)).padding(18.dp)) {
    Column {
     Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
       Text(if (tab == 3) "MÜZİK KEŞFET" else "KENDİ MÜZİĞİNİ DİNLE", color = Color.White, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
       Text(if (tab == 3) "Yıl, tür veya sanatçı ara; sırayla dinle." else "Telefonundaki şarkılar hep yanında.", color = Color.White.copy(alpha = .88f))
      }
      Text("𝄞", color = Color(0xFFFFD166), style = MaterialTheme.typography.displayLarge)
     }
     Spacer(Modifier.height(12.dp))
     Row(verticalAlignment = Alignment.CenterVertically) {
      Text("♫   ♪   ♬", color = Color(0xFFFFD166), style = MaterialTheme.typography.titleLarge)
      Spacer(Modifier.width(12.dp))
      Text("${if (tab == 3) onlineTracks.size else tracks.size} şarkı bulundu", color = Color.White.copy(alpha = .9f), style = MaterialTheme.typography.labelLarge)
     }
    }
   }
   Spacer(Modifier.height(14.dp))
   OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(if (tab == 3) "Örn. 2025 yerli hit" else "Şarkı veya sanatçı ara") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true)
   if (tab == 3) {
    Button(onClick = { onSearchOnline(query) }, enabled = query.isNotBlank() && !onlineLoading, modifier = Modifier.fillMaxWidth()) {
     if (onlineLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Search, null)
     Spacer(Modifier.width(8.dp)); Text("İnternette ara")
    }
    onlineError?.let { Text(it, color = Color(0xFFFF8A80), style = MaterialTheme.typography.bodySmall) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
     Text("Arama sonuçları", color = Color.White, fontWeight = FontWeight.Bold)
     Row(verticalAlignment = Alignment.CenterVertically) {
      if (onlineTracks.isNotEmpty()) {
       TextButton(onClick = { onPlayOnlineQueue(onlineTracks.first()) }) { Text("Tümünü sırayla çal") }
       IconButton(onClick = { showFullOnlineList = true }) {
        Icon(Icons.Default.Fullscreen, contentDescription = "Listeyi tam ekran aç", tint = Color(0xFFFFD166))
       }
      }
     }
    }
    LazyColumn(Modifier.weight(1f)) {
     items(onlineTracks, key = { it.uri }) { track ->
      Row(Modifier.fillMaxWidth().clickable { onPlayOnlineQueue(track) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
       Icon(Icons.Default.MusicNote, null, tint = Color(0xFF1ED760), modifier = Modifier.size(42.dp).padding(8.dp))
       Column(Modifier.weight(1f).padding(start = 8.dp)) {
        Text(track.title, color = Color.White, maxLines = 1)
        Text(track.artist, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
       }
       IconButton(onClick = { onPlayOnlineQueue(track) }) { Icon(Icons.Default.PlayArrow, null, tint = Color(0xFF1ED760)) }
      }
     }
    }
    if (showFullOnlineList) {
     Dialog(onDismissRequest = { showFullOnlineList = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
      Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF101018)) {
       Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
         Column(Modifier.weight(1f)) {
          Text("Tüm arama sonuçları", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
          Text("${onlineTracks.size} şarkı • Seçmek için dokun", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
         }
         IconButton(onClick = { showFullOnlineList = false }) {
          Icon(Icons.Default.Close, contentDescription = "Kapat", tint = Color.White)
         }
        }
        if (onlineTracks.isNotEmpty()) {
         Button(onClick = { onPlayOnlineQueue(onlineTracks.first()); showFullOnlineList = false }, modifier = Modifier.fillMaxWidth()) {
          Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Tümünü sırayla çal")
         }
        }
        LazyColumn(Modifier.weight(1f)) {
         items(onlineTracks, key = { it.uri }) { track ->
          Row(Modifier.fillMaxWidth().clickable { onPlayOnlineQueue(track); showFullOnlineList = false }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
           Icon(Icons.Default.MusicNote, null, tint = Color(0xFF1ED760), modifier = Modifier.size(42.dp).padding(8.dp))
           Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(track.title, color = Color.White, maxLines = 2)
            Text(track.artist, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
           }
           Icon(Icons.Default.PlayCircle, null, tint = Color(0xFF1ED760), modifier = Modifier.size(28.dp))
          }
          HorizontalDivider(color = Color.White.copy(alpha = .08f))
         }
        }
       }
      }
     }
    }
   } else {
   Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
    Text(if (tab == 1) "Favorilerim" else "Telefonumdaki MP3'ler", color = Color.White, fontWeight = FontWeight.Bold)
    TextButton(onClick = onRefresh) { Text("Yenile") }
   }
   if (filtered.isEmpty()) {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
     Text(if (tab == 1) "Henüz favorin yok. Şarkıların yanındaki kalbe dokun." else "MP3 bulunamadı. Telefona müzik ekleyip Yenile'ye dokun.", color = Color.LightGray)
    }
   } else {
    LazyColumn(Modifier.weight(1f)) {
     items(filtered, key = { it.uri }) { track ->
      Row(Modifier.fillMaxWidth().clickable { onPlay(track) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
       Box(Modifier.size(46.dp).background(Brush.linearGradient(listOf(Color(0xFF7A39B8), Color(0xFF1D9A78))), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Default.MusicNote, null, tint = Color.White) }
       Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Text(track.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(track.artist, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
       }
       IconButton(onClick = { onFavorite(track) }) {
        Icon(if (track.uri in favorites) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, tint = if (track.uri in favorites) Color(0xFFFF5C8A) else Color.LightGray)
       }
       IconButton(onClick = { onPlay(track) }) { Icon(Icons.Default.PlayArrow, null, tint = Color(0xFF1ED760)) }
      }
     }
    }
   }
   }
   if (playerExpanded) selected?.let { track ->
    Dialog(onDismissRequest = onClosePlayer, properties = DialogProperties(usePlatformDefaultWidth = false)) {
     Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF101018)) {
      Box(Modifier.fillMaxSize().padding(22.dp), contentAlignment = Alignment.Center) {
       Column(
        Modifier.fillMaxWidth().background(
         Brush.linearGradient(listOf(Color(0xFF34205C), Color(0xFF1D344A), Color(0xFF153E38))),
         RoundedCornerShape(30.dp)
        ).padding(horizontal = 24.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally
       ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
         IconButton(onClick = onClosePlayer) { Icon(Icons.Default.Close, contentDescription = "Çalma ekranını kapat", tint = Color.White) }
        }
        Box(Modifier.size(150.dp).background(Color.White.copy(alpha = .09f), RoundedCornerShape(32.dp)), contentAlignment = Alignment.Center) {
         Icon(Icons.Default.Album, null, tint = Color(0xFFFFD166), modifier = Modifier.size(92.dp))
        }
        Spacer(Modifier.height(28.dp))
        Text(track.title, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2)
        Spacer(Modifier.height(6.dp))
        Text(track.artist, color = Color.LightGray, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Spacer(Modifier.height(28.dp))
        if (durationMs > 0L) {
         Slider(
          value = (draggingPosition ?: positionMs.toFloat()).coerceIn(0f, durationMs.toFloat()),
          onValueChange = { draggingPosition = it },
          onValueChangeFinished = {
           draggingPosition?.let { onSeek(it.toLong()) }
           draggingPosition = null
          },
          valueRange = 0f..durationMs.toFloat(),
          colors = SliderDefaults.colors(thumbColor = Color(0xFFFFD166), activeTrackColor = Color(0xFFFFD166))
         )
         Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text(formatTime(draggingPosition?.toLong() ?: positionMs), color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
          Text("-" + formatTime((durationMs - (draggingPosition?.toLong() ?: positionMs)).coerceAtLeast(0L)), color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
         }
        } else {
         Text("Müzik süresi yükleniyor…", color = Color.LightGray)
        }
        Spacer(Modifier.height(24.dp))
        Row(
         Modifier.fillMaxWidth(),
         horizontalArrangement = Arrangement.Center,
         verticalAlignment = Alignment.CenterVertically
        ) {
         IconButton(onClick = onPrevious, modifier = Modifier.size(58.dp)) {
          Icon(Icons.Default.SkipPrevious, contentDescription = "Önceki parça", tint = Color.White, modifier = Modifier.size(38.dp))
         }
         Spacer(Modifier.width(18.dp))
         IconButton(onClick = onToggle, modifier = Modifier.size(76.dp).background(Color(0xFF1ED760), RoundedCornerShape(50))) {
          Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (playing) "Duraklat" else "Oynat", tint = Color(0xFF101018), modifier = Modifier.size(46.dp))
         }
         Spacer(Modifier.width(18.dp))
         IconButton(onClick = onNext, modifier = Modifier.size(58.dp)) {
          Icon(Icons.Default.SkipNext, contentDescription = "Sonraki parça", tint = Color.White, modifier = Modifier.size(38.dp))
         }
        }
       }
      }
     }
    }
   }
   Spacer(Modifier.height(8.dp))
  }
 }
}

 
private fun formatTime(milliseconds: Long): String {
 val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
 return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
