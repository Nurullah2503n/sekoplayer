@file:OptIn(
    androidx.media3.common.util.UnstableApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.seko.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
const val ALL = "Tümü"
const val FAV = "★ Favoriler"
const val MAX_RETRY = 6
const val DEFAULT_LIST = "https://tv-list.serlanhocamtekno2023.workers.dev/"

data class Channel(
    val name: String,
    val url: String,
    val group: String = "",
    val fav: Boolean = false,
    val logo: String = "",
    val source: String = ""
)

/** Kanalları ve ayarları cihazda saklar. */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("seko", Context.MODE_PRIVATE)

    fun load(c: Context): List<Channel> = try {
        val arr = JSONArray(prefs(c).getString("channels", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Channel(
                o.getString("name"), o.getString("url"), o.optString("group"),
                o.optBoolean("fav"), o.optString("logo"), o.optString("source")
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun save(c: Context, list: List<Channel>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("name", it.name).put("url", it.url).put("group", it.group)
                    .put("fav", it.fav).put("logo", it.logo).put("source", it.source)
            )
        }
        prefs(c).edit().putString("channels", arr.toString()).apply()
    }

    fun sources(c: Context): List<String> = try {
        val a = JSONArray(prefs(c).getString("sources", "[]"))
        (0 until a.length()).map { a.getString(it) }
    } catch (e: Exception) {
        emptyList()
    }

    fun setSources(c: Context, l: List<String>) {
        prefs(c).edit().putString("sources", JSONArray(l).toString()).apply()
    }

    fun seeded(c: Context): Boolean = prefs(c).getBoolean("seeded", false)
    fun setSeeded(c: Context) {
        prefs(c).edit().putBoolean("seeded", true).apply()
    }

    fun last(c: Context): String = prefs(c).getString("last", "") ?: ""
    fun setLast(c: Context, u: String) {
        prefs(c).edit().putString("last", u).apply()
    }
}

/** M3U (kanal listesi) ayrıştırıcı. */
object M3u {
    private val groupRe = Regex("group-title=\"([^\"]*)\"")
    private val logoRe = Regex("tvg-logo=\"([^\"]*)\"")

    /** Tek bir HLS yayınının kendisi mi (kanal listesi değil)? */
    fun isHls(text: String) =
        text.contains("#EXT-X-STREAM-INF") || text.contains("#EXT-X-TARGETDURATION")

    private fun titleOf(line: String): String {
        var inQuote = false
        for (i in line.indices) {
            val ch = line[i]
            if (ch == '"') inQuote = !inQuote
            else if (ch == ',' && !inQuote) return line.substring(i + 1).trim()
        }
        return ""
    }

    fun parse(text: String, source: String = ""): List<Channel> {
        val out = mutableListOf<Channel>()
        var name: String? = null
        var group = ""
        var logo = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXTINF")) {
                name = titleOf(line)
                group = groupRe.find(line)?.groupValues?.get(1) ?: ""
                logo = logoRe.find(line)?.groupValues?.get(1) ?: ""
            } else if (line.startsWith("#EXTGRP:")) {
                if (group.isBlank()) group = line.substringAfter(":").trim()
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                if (line.startsWith("http") || line.startsWith("rtsp")) {
                    val n = name?.takeIf { it.isNotBlank() }
                        ?: line.substringAfterLast('/').substringBefore('?')
                    out += Channel(n, line, group.trim(), false, logo, source)
                }
                name = null
                group = ""
                logo = ""
            }
        }
        return out
    }
}

suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 15000
    c.readTimeout = 20000
    c.instanceFollowRedirects = true
    c.setRequestProperty("User-Agent", UA)
    try {
        c.inputStream.bufferedReader().use { r ->
            val buf = CharArray(8192)
            val sb = StringBuilder()
            while (sb.length < 12_000_000) {
                val n = r.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
            }
            sb.toString()
        }
    } finally {
        c.disconnect()
    }
}

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incoming = intent?.dataString
        setContent {
            val scheme = darkColorScheme(
                primary = Color(0xFFFF4B4B),
                onPrimary = Color(0xFF2A0404),
                primaryContainer = Color(0xFF6A1214),
                onPrimaryContainer = Color.White,
                background = Color(0xFF0B0B0C),
                surface = Color(0xFF121214),
                surfaceVariant = Color(0xFF1E1E21)
            )
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SekoApp(incoming) { incoming = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming = intent.dataString
    }
}

@Composable
fun SekoApp(incoming: String?, onConsumed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val channels = remember { mutableStateListOf<Channel>().also { it.addAll(Store.load(ctx)) } }
    var session by remember { mutableStateOf<Pair<List<Channel>, Int>?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var screen by remember { mutableStateOf("home") }
    var selected by remember { mutableStateOf(ALL) }
    var catsOpen by remember { mutableStateOf(true) }
    var sidebar by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Channel?>(null) }
    val collapsed = remember { mutableStateListOf<String>() }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    var last by remember { mutableStateOf(Store.last(ctx)) }
    var sourceCount by remember { mutableStateOf(Store.sources(ctx).size) }

    fun persist() = Store.save(ctx, channels.toList())
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    // Kullanıcı kendi listesini ekleyince otomatik eklenen varsayılan liste gizlenir
    val all by remember {
        derivedStateOf {
            val hideDefault = channels.any { it.source != DEFAULT_LIST }
            if (hideDefault) channels.filter { it.source != DEFAULT_LIST } else channels.toList()
        }
    }
    val base by remember {
        derivedStateOf {
            when (screen) {
                "movies" -> all.filter { kindOf(it) == 1 }
                "series" -> all.filter { kindOf(it) == 2 }
                "favs" -> all.filter { it.fav }
                else -> all.filter { kindOf(it) == 0 }
            }
        }
    }
    val sections by remember {
        derivedStateOf {
            val q = query
            orderedSections(
                base.filter { q.isBlank() || it.name.contains(q, true) || it.group.contains(q, true) },
                screen == "movies" || screen == "series"
            )
        }
    }
    val favs by remember { derivedStateOf { base.filter { it.fav } } }
    val shown by remember {
        derivedStateOf {
            when (selected) {
                ALL -> sections
                FAV -> if (favs.isEmpty()) emptyList<Pair<String, List<Channel>>>() else listOf("FAVORİLER" to favs)
                else -> sections.filter { it.first == selected }.ifEmpty { sections }
            }
        }
    }
    val flat by remember { derivedStateOf { shown.flatMap { it.second } } }

    LaunchedEffect(incoming) {
        incoming?.let {
            val n = it.substringAfterLast('/').substringBefore('?').ifBlank { "Bağlantı" }
            session = listOf(Channel(n, it)) to 0
            onConsumed()
        }
    }

    fun play(ch: Channel) {
        val lst = if (flat.any { it.url == ch.url }) flat else listOf(ch)
        session = lst to lst.indexOfFirst { it.url == ch.url }.coerceAtLeast(0)
    }

    fun submit(name: String, rawUrl: String) {
        val u = rawUrl.trim()
        if (!(u.startsWith("http://") || u.startsWith("https://") || u.startsWith("rtsp://"))) {
            toast("Geçerli bir http(s):// bağlantısı girin")
            return
        }
        scope.launch {
            busy = true
            val defaultName = u.substringAfterLast('/').substringBefore('?').ifBlank { u }
            val existing = channels.map { it.url }.toHashSet()
            var isList = false
            val toAdd = withContext(Dispatchers.Default) {
                var found: List<Channel>? = null
                val directMedia = Regex("\\.(ts|mp4|mkv|mpd|mp3|aac)(\\?.*)?$", RegexOption.IGNORE_CASE)
                    .containsMatchIn(u)
                if (u.startsWith("http") && !directMedia) {
                    try {
                        val text = fetchText(u)
                        if (text.contains("#EXTINF") && !M3u.isHls(text)) {
                            val l = M3u.parse(text, u)
                            if (l.isNotEmpty()) found = l
                        }
                    } catch (_: Exception) {
                    }
                }
                isList = found != null
                val all = found ?: listOf(Channel(name.trim().ifBlank { defaultName }, u))
                all.distinctBy { it.url }.filter { it.url !in existing }
            }
            if (isList) {
                if (u == DEFAULT_LIST) Store.setSeeded(ctx)
                Store.setSources(ctx, (Store.sources(ctx) + u).distinct())
                sourceCount = Store.sources(ctx).size
            }
            if (toAdd.isNotEmpty()) {
                channels.addAll(toAdd)
                val snapshot = channels.toList()
                withContext(Dispatchers.IO) { Store.save(ctx, snapshot) }
            }
            toast(if (toAdd.isNotEmpty()) "${toAdd.size} kanal eklendi" else "Zaten ekli")
            busy = false
            showAdd = false
        }
    }

    fun refresh(only: String? = null) {
        val srcs = if (only != null) listOf(only) else Store.sources(ctx)
        if (srcs.isEmpty()) {
            toast("Yenilenecek kayıtlı liste yok")
            return
        }
        scope.launch {
            refreshing = true
            var ok = 0
            var fail = 0
            var added = 0
            for (s in srcs) {
                try {
                    val text = fetchText(s)
                    val parsed = withContext(Dispatchers.Default) { M3u.parse(text, s) }
                    if (parsed.isEmpty()) {
                        fail++
                    } else {
                        val old = channels.filter { it.source == s }
                        val favs = old.filter { it.fav }.map { it.url }.toHashSet()
                        val oldUrls = old.map { it.url }.toHashSet()
                        val merged = parsed.distinctBy { it.url }
                            .map { if (it.url in favs) it.copy(fav = true) else it }
                        added += merged.count { it.url !in oldUrls }
                        val rest = channels.filter { it.source != s }
                        val restUrls = rest.map { it.url }.toHashSet()
                        val newList = rest + merged.filter { it.url !in restUrls }
                        channels.clear()
                        channels.addAll(newList)
                        ok++
                    }
                } catch (e: Exception) {
                    fail++
                }
            }
            val snapshot = channels.toList()
            withContext(Dispatchers.IO) { Store.save(ctx, snapshot) }
            toast("$ok liste yenilendi, $added yeni kanal" + if (fail > 0) ", $fail başarısız" else "")
            refreshing = false
        }
    }

    fun goHome() {
        screen = "home"
        selected = ALL
        query = ""
        sidebar = false
    }

    fun deleteSource(u: String) {
        channels.removeAll { it.source == u }
        persist()
        Store.setSources(ctx, Store.sources(ctx) - u)
        sourceCount = Store.sources(ctx).size
        if (u == DEFAULT_LIST) Store.setSeeded(ctx)
    }

    // İlk açılışta varsayılan listeyi otomatik ekle (başarılı olana kadar her açılışta dener)
    LaunchedEffect(Unit) {
        if (!Store.seeded(ctx) && channels.isEmpty()) submit("", DEFAULT_LIST)
    }

    val s = session
    if (s != null) {
        PlayerScreen(
            list = s.first,
            startIndex = s.second,
            onBack = { session = null },
            onPlayed = { Store.setLast(ctx, it.url); last = it.url }
        )
    } else {
        fun toggleFav(ch: Channel) {
            val i = channels.indexOfFirst { it.url == ch.url }
            if (i >= 0) {
                channels[i] = ch.copy(fav = !ch.fav)
                persist()
            }
        }

        val lastCh = all.firstOrNull { it.url == last }
        BackHandler(enabled = screen != "home") { goHome() }
        BackHandler(enabled = !wide && sidebar) { sidebar = false }

        val sidebarUi: @Composable () -> Unit = {
            Sidebar(
                sections = sections,
                favCount = favs.size,
                total = base.size,
                selected = selected,
                catsOpen = catsOpen,
                lastName = lastCh?.name,
                canRefresh = sourceCount > 0,
                refreshing = refreshing,
                onSelect = { selected = it; if (!wide) sidebar = false },
                onToggleCats = { catsOpen = !catsOpen },
                onPlayLast = { lastCh?.let { play(it) }; if (!wide) sidebar = false },
                onAdd = { showAdd = true; if (!wide) sidebar = false },
                onRefresh = { refresh(); if (!wide) sidebar = false },
                onClear = { confirmClear = true; if (!wide) sidebar = false }
            )
        }

        if (screen == "home") {
            val cnt = remember(all) {
                intArrayOf(
                    all.count { kindOf(it) == 0 }, all.count { kindOf(it) == 1 },
                    all.count { kindOf(it) == 2 }, all.count { it.fav }
                )
            }
            HomeScreen(
                liveN = cnt[0], movieN = cnt[1], seriesN = cnt[2], favN = cnt[3],
                listN = sourceCount,
                lastName = lastCh?.name,
                onLast = { lastCh?.let { play(it) } },
                onOpen = { screen = it; selected = ALL; query = "" },
                onAdd = { showAdd = true }
            )
        } else if (screen == "playlists") {
            val srcs = remember(sourceCount) { Store.sources(ctx) }
            PlaylistsScreen(
                sources = srcs,
                counts = srcs.associateWith { sx -> channels.count { it.source == sx } },
                singleCount = channels.count { it.source.isBlank() },
                defaultHidden = channels.any { it.source != DEFAULT_LIST },
                refreshing = refreshing,
                onBack = { goHome() },
                onRefresh = { refresh(it) },
                onDelete = { deleteSource(it) },
                onAdd = { showAdd = true }
            )
        } else {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (screen) {
                                "movies" -> "Filmler"
                                "series" -> "Diziler"
                                "favs" -> "Favoriler"
                                else -> "Canlı TV"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    },
                    actions = { TextButton(onClick = { goHome() }) { Text("⌂ Ana sayfa") } },
                    navigationIcon = {
                        if (!wide) {
                            TextButton(onClick = { sidebar = !sidebar }) { Text("☰", fontSize = 22.sp) }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(onClick = { showAdd = true }) { Text("+ M3U8 Ekle") }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                Row(Modifier.fillMaxSize()) {
                    if (wide) sidebarUi()
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        if (base.isEmpty()) {
                            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    if (busy) "Kanal listesi yükleniyor…"
                                    else if (all.isNotEmpty()) "Bu bölümde içerik yok.\nListenizde bu türde içerik bulunmuyor."
                                    else "Henüz kanal yok.\n\"+ M3U8 Ekle\" ile bir yayın adresi ya da kanal listesi (.m3u / .m3u8) ekleyin.",
                                    color = Color.Gray
                                )
                            }
                        } else {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                label = { Text("Kanal ara") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                            if (refreshing) {
                                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                            }
                            if (shown.isEmpty()) {
                                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        if (selected == FAV) "Henüz favori kanal yok.\nBir kanala uzun basıp favorilere ekleyin."
                                        else "Sonuç bulunamadı.",
                                        color = Color.Gray
                                    )
                                }
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Adaptive(150.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    shown.forEach { (cat, list) ->
                                        val open = cat !in collapsed
                                        item(key = "h_$cat", span = { GridItemSpan(maxLineSpan) }) {
                                            SectionHeader(cat, list.size, open) {
                                                if (open) collapsed.add(cat) else collapsed.remove(cat)
                                            }
                                        }
                                        if (open) {
                                            gridItems(list, key = { it.url }) { ch ->
                                                ChannelTile(
                                                    ch = ch,
                                                    onClick = { play(ch) },
                                                    onLong = { menuFor = ch }
                                                )
                                            }
                                        }
                                    }
                                    item(key = "footer", span = { GridItemSpan(maxLineSpan) }) {
                                        Spacer(Modifier.height(88.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                if (!wide && sidebar) {
                    Row(Modifier.fillMaxSize()) {
                        sidebarUi()
                        Box(
                            Modifier.weight(1f).fillMaxHeight()
                                .background(Color(0x99000000))
                                .clickable { sidebar = false }
                        )
                    }
                }
            }
        }

        }

        menuFor?.let { ch ->
            AlertDialog(
                onDismissRequest = { menuFor = null },
                title = { Text(ch.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                text = {
                    Text(
                        if (ch.group.isNotBlank()) ch.group else ch.url,
                        color = Color.Gray, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                },
                confirmButton = {
                    TextButton(onClick = { toggleFav(ch); menuFor = null }) {
                        Text(if (ch.fav) "Favoriden çıkar" else "Favorilere ekle")
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            channels.removeAll { it.url == ch.url }
                            persist()
                            menuFor = null
                        }) { Text("Sil") }
                        TextButton(onClick = { menuFor = null }) { Text("Vazgeç") }
                    }
                }
            )
        }

        if (showAdd) {
            var name by remember { mutableStateOf("") }
            var url by remember { mutableStateOf("") }
            var xt by remember { mutableStateOf(false) }
            var server by remember { mutableStateOf("") }
            var user by remember { mutableStateOf("") }
            var pass by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { if (!busy) showAdd = false },
                title = { Text(if (xt) "Xtream girişi" else "Yayın / liste ekle") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (xt) {
                            OutlinedTextField(
                                value = server, onValueChange = { server = it },
                                label = { Text("Sunucu (http://alanadi:port)") },
                                singleLine = true, modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = user, onValueChange = { user = it },
                                label = { Text("Kullanıcı adı") },
                                singleLine = true, modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = pass, onValueChange = { pass = it },
                                label = { Text("Şifre") }, singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            OutlinedTextField(
                                value = url, onValueChange = { url = it },
                                label = { Text("M3U8 / M3U / yayın bağlantısı") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = name, onValueChange = { name = it },
                            label = { Text("Ad (isteğe bağlı)") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Çok kanallı liste girerseniz içindeki tüm içerik kategorilere ayrılarak eklenir ve adres \"Yenile\" için kaydedilir.",
                            style = MaterialTheme.typography.bodySmall, color = Color.Gray
                        )
                        TextButton(onClick = { xt = !xt }) {
                            Text(if (xt) "M3U adresi ile ekle" else "Xtream kodu ile ekle")
                        }
                    }
                },
                confirmButton = {
                    if (busy) CircularProgressIndicator(Modifier.padding(8.dp))
                    else TextButton(onClick = {
                        if (xt) {
                            if (server.isBlank() || user.isBlank() || pass.isBlank()) {
                                toast("Tüm alanları doldurun")
                            } else {
                                val sv = server.trim().trimEnd('/')
                                    .let { if (it.startsWith("http")) it else "http://$it" }
                                val q = "username=" + URLEncoder.encode(user.trim(), "UTF-8") +
                                    "&password=" + URLEncoder.encode(pass.trim(), "UTF-8") +
                                    "&type=m3u_plus&output=ts"
                                submit(name, "$sv/get.php?$q")
                            }
                        } else {
                            submit(name, url)
                        }
                    }) { Text("Ekle") }
                },
                dismissButton = {
                    TextButton(enabled = !busy, onClick = { showAdd = false }) { Text("Vazgeç") }
                }
            )
        }

        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                title = { Text("Tüm kanallar silinsin mi?") },
                confirmButton = {
                    TextButton(onClick = {
                        channels.clear()
                        persist()
                        Store.setSources(ctx, emptyList())
                        sourceCount = 0
                        Store.setSeeded(ctx)
                        selected = ALL
                        confirmClear = false
                    }) { Text("Sil") }
                },
                dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Vazgeç") } }
            )
        }
    }
}

/** Kanalları sabit kategori sırasına göre ULUSAL, HABER, BELGESEL, SİNEMA, SPOR, ÇOCUK... diye ayırır. */
object Categorizer {
    val FIXED = listOf("ULUSAL", "HABER", "BELGESEL", "SİNEMA", "SPOR", "ÇOCUK", "MÜZİK", "DİNİ", "YEREL")
    const val OTHER = "DİĞER"
    private val memo = HashMap<String, String>()
    private val tr = Locale.forLanguageTag("tr")

    private fun fold(s: String): String = s.lowercase(Locale.ROOT)
        .replace("i\u0307", "i").replace('ı', 'i').replace('ç', 'c')
        .replace('ş', 's').replace('ğ', 'g').replace('ü', 'u').replace('ö', 'o')

    private val rules = listOf(
        "SPOR" to Regex("spor|sport|eurosport|futbol|football|soccer|nba"),
        "HABER" to Regex("haber|news|cnn|ntv|sozcu|halk tv|tele ?1|ulke tv|bloomberg|24 tv|tgrt"),
        "ÇOCUK" to Regex("\\bkids?\\b|cocuk|child|animation|cartoon|minika|baby|disney|nickelodeon|nick jr|duck ?tv|cbeebies|junior"),
        "BELGESEL" to Regex("belgesel|documentar|docu|science|bilim|nature|history|tarih|education|egitim|culture|kultur|travel|discovery|nat geo|national geographic|animal planet"),
        "SİNEMA" to Regex("sinema|cinema|movie|film|dizi|series|yesilcam"),
        "MÜZİK" to Regex("muzik|music|mtv|kral|power ?turk|power tv|number ?1|dream|radyo|radio"),
        "DİNİ" to Regex("dini|religi|islam|diyanet|semerkand|mekke|medine|kuran|lalegul|hilal|ehlibeyt"),
        "YEREL" to Regex("yerel|local|regional|bolge")
    )
    private val general = Regex("ulusal|national|general|entertainment|eglence|lifestyle|yasam|comedy|family|aile|genel")
    private val nationalNames = Regex("\\b(trt ?1|atv|kanal d|show tv|star tv|tv ?8|now|fox|kanal ?7|teve ?2|beyaz tv|tv ?100)\\b")
    private val unknownGroups = setOf("", "undefined", "other", "diger", "none", "unknown")

    fun of(ch: Channel): String {
        val key = ch.url + "|" + ch.group + "|" + ch.name
        memo[key]?.let { return it }
        val r = compute(ch)
        memo[key] = r
        return r
    }

    private fun compute(ch: Channel): String {
        val g = fold(ch.group)
        val n = fold(ch.name)
        for (t in listOf(g, n)) {
            if (t.isBlank()) continue
            for ((cat, re) in rules) {
                if (re.containsMatchIn(t)) return cat
            }
        }
        if (general.containsMatchIn(g)) return "ULUSAL"
        if (nationalNames.containsMatchIn(n)) return "ULUSAL"
        if (g.trim() !in unknownGroups) return ch.group.trim().uppercase(tr)
        return OTHER
    }
}

/** 0 = canlı, 1 = film, 2 = dizi */
fun kindOf(ch: Channel): Int {
    val u = ch.url.lowercase(Locale.ROOT)
    if (u.contains("/series/")) return 2
    if (u.contains("/movie/")) return 1
    val path = u.substringBefore('?')
    val vodExt = path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".avi") || path.endsWith(".mov")
    if (vodExt) {
        val g = ch.group.lowercase(Locale.ROOT)
        if (g.contains("series") || g.contains("dizi")) return 2
        if (g.contains("movie") || g.contains("film") || g.contains("sinema")) return 1
    }
    return 0
}

fun orderedSections(list: List<Channel>, vod: Boolean = false): List<Pair<String, List<Channel>>> {
    if (vod) {
        val m = list.groupBy {
            it.group.trim().ifBlank { Categorizer.OTHER }.uppercase(Locale.forLanguageTag("tr"))
        }
        return m.keys.sorted().map { it to m.getValue(it) }
    }
    val map = list.groupBy { Categorizer.of(it) }
    val out = mutableListOf<Pair<String, List<Channel>>>()
    Categorizer.FIXED.forEach { c ->
        map[c]?.let { out += c to it.sortedByDescending { x -> x.fav } }
    }
    map.keys.filter { it !in Categorizer.FIXED && it != Categorizer.OTHER }.sorted().forEach { c ->
        out += c to map.getValue(c).sortedByDescending { x -> x.fav }
    }
    map[Categorizer.OTHER]?.let { out += Categorizer.OTHER to it.sortedByDescending { x -> x.fav } }
    return out
}

@Composable
fun SectionHeader(title: String, count: Int, open: Boolean, onToggle: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)
            .clip(shape)
            .border(
                if (focused) 2.dp else 0.dp,
                if (focused) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape
            )
            .onFocusChanged { focused = it.hasFocus }
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (open) "▾" else "▸", color = MaterialTheme.colorScheme.primary, fontSize = 20.sp)
        Spacer(Modifier.width(10.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
        Spacer(Modifier.width(8.dp))
        Text("$count", color = Color.Gray)
    }
}

@Composable
fun ChannelTile(ch: Channel, onClick: () -> Unit, onLong: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var ok by remember(ch.logo) { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.padding(6.dp).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                if (focused) 2.dp else 0.dp,
                if (focused) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape
            )
            .onFocusChanged { focused = it.hasFocus }
            .combinedClickable(onClick = onClick, onLongClick = onLong)
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 10f).background(Color(0xFF2A2A2E)),
            contentAlignment = Alignment.Center
        ) {
            if (!ok) {
                Text(
                    ch.name.trim().take(1).uppercase(),
                    fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White
                )
            }
            if (ch.logo.startsWith("http")) {
                AsyncImage(
                    model = ch.logo,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    onSuccess = { ok = true }
                )
            }
            if (ch.fav) {
                Text(
                    "★", color = Color(0xFFFFD54F),
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                )
            }
        }
        Text(
            ch.name, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
        )
    }
}

@Composable
fun NavItem(label: String, count: Int?, active: Boolean, bold: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(shape)
            .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .border(
                if (focused) 2.dp else 0.dp,
                if (focused) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape
            )
            .onFocusChanged { focused = it.hasFocus }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (active || bold) FontWeight.Bold else FontWeight.Normal,
            color = Color.White
        )
        if (count != null) Text("$count", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun Sidebar(
    sections: List<Pair<String, List<Channel>>>,
    favCount: Int,
    total: Int,
    selected: String,
    catsOpen: Boolean,
    lastName: String?,
    canRefresh: Boolean,
    refreshing: Boolean,
    onSelect: (String) -> Unit,
    onToggleCats: () -> Unit,
    onPlayLast: () -> Unit,
    onAdd: () -> Unit,
    onRefresh: () -> Unit,
    onClear: () -> Unit
) {
    LazyColumn(
        Modifier.fillMaxHeight().width(240.dp).background(Color(0xFF111113)).padding(vertical = 8.dp)
    ) {
        item {
            Text(
                "TURK IPTV PLAYER", color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Black, fontSize = 18.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )
        }
        item { NavItem("Tümü", total, selected == ALL) { onSelect(ALL) } }
        item { NavItem("★ Favoriler", favCount, selected == FAV) { onSelect(FAV) } }
        if (lastName != null) {
            item { NavItem("▶ $lastName", null, false, onClick = onPlayLast) }
        }
        item {
            NavItem(
                (if (catsOpen) "▾  " else "▸  ") + "KATEGORİLER", null, false,
                bold = true, onClick = onToggleCats
            )
        }
        if (catsOpen) {
            items(sections, key = { it.first }) { sec ->
                NavItem("      ${sec.first}", sec.second.size, selected == sec.first) { onSelect(sec.first) }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
        item { NavItem("+  Liste / yayın ekle", null, false, onClick = onAdd) }
        if (canRefresh) {
            item {
                NavItem(if (refreshing) "Yenileniyor…" else "⟳  Listeleri yenile", null, false, onClick = onRefresh)
            }
        }
        item { NavItem("Temizle", null, false, onClick = onClear) }
    }
}

@Composable
fun HomeTile(
    emoji: String, title: String, subtitle: String, c1: Color, c2: Color,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier.padding(6.dp).clip(shape)
            .background(Brush.linearGradient(listOf(c1, c2)))
            .border(
                if (focused) 3.dp else 0.dp,
                if (focused) Color.White else Color.Transparent,
                shape
            )
            .onFocusChanged { focused = it.hasFocus }
            .clickable(onClick = onClick)
            .padding(18.dp)
    ) {
        Column(Modifier.align(Alignment.CenterStart)) {
            Text(emoji, fontSize = 38.sp)
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Color.White)
            Text(subtitle, color = Color(0xCCFFFFFF), fontSize = 13.sp)
        }
    }
}

@Composable
fun HomeScreen(
    liveN: Int, movieN: Int, seriesN: Int, favN: Int, listN: Int,
    lastName: String?,
    onLast: () -> Unit,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit
) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15000)
        }
    }
    val tr = remember { Locale.forLanguageTag("tr") }
    val timeStr = remember(now / 60000) { SimpleDateFormat("HH:mm", tr).format(Date(now)) }
    val dateStr = remember(now / 3600000) { SimpleDateFormat("d MMMM yyyy, EEEE", tr).format(Date(now)) }

    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF241012), Color(0xFF080808))))
            .padding(16.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = null,
                modifier = Modifier.size(60.dp).clip(RoundedCornerShape(12.dp))
            )
            Spacer(Modifier.width(12.dp))
            Text(
                "TURK IPTV PLAYER", color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Black, fontSize = 22.sp
            )
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(timeStr, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 26.sp)
                Text(dateStr, color = Color.Gray, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(180.dp),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            if (lastName != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    var f by remember { mutableStateOf(false) }
                    val sh = RoundedCornerShape(16.dp)
                    Row(
                        Modifier.fillMaxWidth().padding(6.dp).clip(sh)
                            .background(Color(0xFF6A1214))
                            .border(
                                if (f) 3.dp else 0.dp,
                                if (f) Color.White else Color.Transparent, sh
                            )
                            .onFocusChanged { f = it.hasFocus }
                            .clickable(onClick = onLast)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("▶", fontSize = 26.sp, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Kaldığın yerden devam et", color = Color.LightGray, fontSize = 12.sp)
                            Text(
                                lastName, color = Color.White, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            item {
                HomeTile("📺", "CANLI TV", "$liveN kanal", Color(0xFFE53935), Color(0xFF7F0F10), Modifier.height(140.dp)) { onOpen("live") }
            }
            item {
                HomeTile("🎬", "FİLMLER", "$movieN film", Color(0xFFFB8C00), Color(0xFF8A4B00), Modifier.height(140.dp)) { onOpen("movies") }
            }
            item {
                HomeTile("🍿", "DİZİLER", "$seriesN bölüm", Color(0xFF8E24AA), Color(0xFF4A148C), Modifier.height(140.dp)) { onOpen("series") }
            }
            item {
                HomeTile("★", "FAVORİLER", "$favN favori", Color(0xFFFFB300), Color(0xFF8A6100), Modifier.height(140.dp)) { onOpen("favs") }
            }
            item {
                HomeTile("📋", "LİSTELERİM", "$listN liste", Color(0xFF1E88E5), Color(0xFF0D3C75), Modifier.height(140.dp)) { onOpen("playlists") }
            }
            item {
                HomeTile("➕", "LİSTE EKLE", "M3U / Xtream", Color(0xFF455A64), Color(0xFF263238), Modifier.height(140.dp)) { onAdd() }
            }
        }
    }
}

@Composable
fun PlaylistsScreen(
    sources: List<String>,
    counts: Map<String, Int>,
    singleCount: Int,
    defaultHidden: Boolean,
    refreshing: Boolean,
    onBack: () -> Unit,
    onRefresh: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdd: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Listelerim", fontWeight = FontWeight.Bold) },
                navigationIcon = { TextButton(onClick = onBack) { Text("←", fontSize = 22.sp) } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onAdd) { Text("+ Liste ekle") }
        }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 12.dp)) {
            if (sources.isEmpty() && singleCount == 0) {
                item {
                    Text(
                        "Henüz liste yok.\n\"+ Liste ekle\" ile M3U adresi ya da Xtream bilgilerinizi girin.",
                        color = Color.Gray, modifier = Modifier.padding(24.dp)
                    )
                }
            }
            items(sources, key = { it }) { src ->
                val isDefault = src == DEFAULT_LIST
                val host = try { URL(src).host } catch (e: Exception) { src }
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            if (isDefault) "Varsayılan liste (iptv-org · Türkiye)" else host,
                            fontWeight = FontWeight.Bold, color = Color.White,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            src.substringBefore('?'), color = Color.Gray, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${counts[src] ?: 0} içerik" +
                                if (isDefault && defaultHidden) " · gizli (kendi listeniz var)" else "",
                            color = MaterialTheme.colorScheme.primary, fontSize = 13.sp
                        )
                        Row {
                            TextButton(enabled = !refreshing, onClick = { onRefresh(src) }) {
                                Text(if (refreshing) "Yenileniyor…" else "⟳ Yenile")
                            }
                            TextButton(onClick = { onDelete(src) }) { Text("Sil") }
                        }
                    }
                }
            }
            if (singleCount > 0) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Tek tek eklenen yayınlar", fontWeight = FontWeight.Bold, color = Color.White)
                            Text(
                                "$singleCount yayın · silmek için kanala uzun basın",
                                color = MaterialTheme.colorScheme.primary, fontSize = 13.sp
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
}

fun digitOf(k: Key): Int = when (k) {
    Key.Zero, Key.NumPad0 -> 0
    Key.One, Key.NumPad1 -> 1
    Key.Two, Key.NumPad2 -> 2
    Key.Three, Key.NumPad3 -> 3
    Key.Four, Key.NumPad4 -> 4
    Key.Five, Key.NumPad5 -> 5
    Key.Six, Key.NumPad6 -> 6
    Key.Seven, Key.NumPad7 -> 7
    Key.Eight, Key.NumPad8 -> 8
    Key.Nine, Key.NumPad9 -> 9
    else -> -1
}

@Composable
fun PanelRow(num: Int, ch: Channel, current: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .onFocusChanged { focused = it.hasFocus },
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (current) MaterialTheme.colorScheme.primaryContainer else Color(0xFF1E1E21)
        ),
        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$num", color = Color.Gray, modifier = Modifier.width(44.dp))
            Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
        }
    }
}

@Composable
fun PlayerScreen(
    list: List<Channel>,
    startIndex: Int,
    onBack: () -> Unit,
    onPlayed: (Channel) -> Unit
) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val scope = rememberCoroutineScope()
    var index by remember { mutableStateOf(startIndex) }
    val idx = index.coerceIn(0, list.lastIndex)
    val channel = list[idx]
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(false) }
    var numBuf by remember { mutableStateOf("") }
    val pvRef = remember { arrayOfNulls<PlayerView>(1) }
    val boxFocused = remember { booleanArrayOf(false) }
    val errCount = remember { intArrayOf(0) }
    val currentUrl = rememberUpdatedState(channel.url)
    val focus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }

    val exo = remember {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ctx).setDataSourceFactory(http))
            .build()
    }

    fun load(forceHls: Boolean) {
        val b = MediaItem.Builder().setUri(currentUrl.value)
        if (forceHls) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        exo.setMediaItem(b.build())
        exo.prepare()
        exo.playWhenReady = true
    }

    fun step(d: Int) {
        if (list.size > 1) index = (idx + d + list.size) % list.size
    }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                errCount[0]++
                val n = errCount[0]
                if (n > MAX_RETRY) {
                    status = "Yayın açılamadı (${e.errorCodeName})"
                    failed = true
                    return
                }
                status = "Yeniden deneniyor ($n/$MAX_RETRY)…"
                val hls = n % 2 == 1
                if (n == 1) {
                    load(true)
                } else {
                    scope.launch {
                        delay(2500)
                        load(hls)
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    errCount[0] = 0
                    status = null
                    failed = false
                }
            }
        }
        exo.addListener(listener)
        onDispose {
            exo.removeListener(listener)
            exo.release()
        }
    }

    LaunchedEffect(channel.url) {
        errCount[0] = 0
        failed = false
        status = null
        load(false)
        onPlayed(channel)
        pvRef[0]?.showController()
    }

    // Kumandadan rakam girişi: son tuştan 1,8 sn sonra o numaralı kanala geç
    LaunchedEffect(numBuf) {
        if (numBuf.isNotEmpty()) {
            delay(1800)
            val n = numBuf.toIntOrNull()
            if (n != null && n in 1..list.size) index = n - 1
            numBuf = ""
        }
    }

    // Uygulama arka plana gidince yayını duraklat
    DisposableEffect(Unit) {
        val owner = ctx as? ComponentActivity
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_STOP) exo.pause()
            else if (ev == Lifecycle.Event.ON_START) exo.play()
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    DisposableEffect(Unit) {
        val w = activity?.window
        val c = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
        c?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            c?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Odak: panel açıkken panelde, kapalıyken oynatıcı kutusunda
    LaunchedEffect(panel, overlay) {
        if (panel) {
            pvRef[0]?.hideController()
            delay(120)
            try { panelFocus.requestFocus() } catch (_: Exception) { }
        } else {
            try { focus.requestFocus() } catch (_: Exception) { }
        }
    }

    BackHandler { if (panel) panel = false else onBack() }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (panel) return@onPreviewKeyEvent false
                val d = digitOf(ev.key)
                if (d >= 0) {
                    if (numBuf.length < 4) numBuf += d.toString()
                    return@onPreviewKeyEvent true
                }
                when (ev.key) {
                    Key.ChannelUp, Key.MediaNext, Key.PageUp -> { step(1); true }
                    Key.ChannelDown, Key.MediaPrevious, Key.PageDown -> { step(-1); true }
                    Key.Menu -> { panel = true; true }
                    Key.MediaPlayPause -> {
                        if (exo.isPlaying) exo.pause() else exo.play()
                        true
                    }
                    Key.MediaPlay -> { exo.play(); true }
                    Key.MediaPause -> { exo.pause(); true }
                    Key.DirectionUp -> if (boxFocused[0]) { step(1); true } else false
                    Key.DirectionDown -> if (boxFocused[0]) { step(-1); true } else false
                    Key.DirectionLeft -> if (boxFocused[0]) { panel = true; true } else false
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
                        if (boxFocused[0]) {
                            val pv = pvRef[0]
                            if (pv != null && pv.isControllerFullyVisible) pv.hideController()
                            else pv?.showController()
                            true
                        } else false
                    else -> false
                }
            }
            .onFocusChanged { boxFocused[0] = it.isFocused }
            .focusRequester(focus)
            .focusable()
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    player = exo
                    useController = true
                    keepScreenOn = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                    setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { v -> overlay = v == View.VISIBLE }
                    )
                    pvRef[0] = this
                }
            }
        )
        if (overlay && !panel) {
            Row(
                Modifier.fillMaxWidth().background(Color(0x99000000)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("←") }
                Column(Modifier.weight(1f)) {
                    Text(
                        channel.name, color = Color.White, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold
                    )
                    if (list.size > 1) {
                        Text(
                            "Kanal ${idx + 1} / ${list.size}", color = Color.LightGray,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (list.size > 1) {
                    TextButton(onClick = { panel = true }) { Text("☰") }
                    TextButton(onClick = { step(-1) }) { Text("⏮") }
                    TextButton(onClick = { step(1) }) { Text("⏭") }
                }
                TextButton(onClick = {
                    val land = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                    activity?.requestedOrientation =
                        if (land) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }) { Text("⟳") }
            }
        }
        if (numBuf.isNotEmpty()) {
            Text(
                numBuf, color = Color.White, fontSize = 48.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).padding(32.dp)
                    .background(Color(0xAA000000)).padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }
        status?.let {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(it, color = Color.White)
                if (failed) {
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        errCount[0] = 0
                        failed = false
                        status = null
                        load(false)
                    }) { Text("Tekrar dene") }
                }
            }
        }
        if (panel) {
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, idx - 2))
            Column(
                Modifier.align(Alignment.CenterStart).fillMaxHeight().width(340.dp)
                    .background(Color(0xE6111113))
            ) {
                Text(
                    "Kanallar", color = Color.White, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(16.dp)
                )
                LazyColumn(state = listState) {
                    itemsIndexed(list) { i, ch ->
                        PanelRow(
                            num = i + 1,
                            ch = ch,
                            current = i == idx,
                            modifier = if (i == idx) Modifier.focusRequester(panelFocus) else Modifier,
                            onClick = { index = i; panel = false }
                        )
                    }
                }
            }
        }
    }
}
