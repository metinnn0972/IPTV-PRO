package com.example.iptvpro

import android.os.Bundle
import java.io.File
import androidx.core.content.FileProvider
import android.provider.Settings
import android.os.Build
import android.net.Uri
import android.content.Intent
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.URL
import java.net.HttpURLConnection

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.work.WorkManager.getInstance(applicationContext).enqueueUniqueWork(
            "adult_m3u_initial_scan",
            androidx.work.ExistingWorkPolicy.KEEP,
            androidx.work.OneTimeWorkRequestBuilder<AdultPlaylistDiscoveryWorker>().build()
        )
        androidx.work.WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            "adult_m3u_daily_refresh",
            androidx.work.ExistingPeriodicWorkPolicy.KEEP,
            androidx.work.PeriodicWorkRequestBuilder<AdultPlaylistDiscoveryWorker>(24, java.util.concurrent.TimeUnit.HOURS).build()
        )
        setContent { IptvProApp() }
    }
}

private data class Channel(
    val name: String,
    val url: String,
    val category: String,
    val logo: String? = null
)

@Composable
private fun IptvProApp() {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    var playlistUrl by remember { mutableStateOf("https://iptv-org.github.io/iptv/countries/tr.m3u") }
    var turkishLanguagePlaylistUrl by remember { mutableStateOf("https://iptv-org.github.io/iptv/languages/tur.m3u") }
    var turkishAllPlaylistUrl by remember { mutableStateOf("https://onureroz.com/indirmeler/turk/all.m3u") }
    var personalPlaylistUrl by remember { mutableStateOf(loadPrivatePlaylistUrl(context)) }
    var sourceInput by remember { mutableStateOf("") }
    var showSourceDialog by remember { mutableStateOf(false) }
    var movieChannelsUrl by remember { mutableStateOf("https://iptv-org.github.io/iptv/categories/movies.m3u") }
    var sportsPlaylistUrl by remember { mutableStateOf("https://iptv-org.github.io/iptv/categories/sports.m3u") }
    var documentaryPlaylistUrl by remember { mutableStateOf("https://iptv-org.github.io/iptv/categories/documentary.m3u") }
    var publicDomainMoviesUrl by remember { mutableStateOf("https://raw.githubusercontent.com/onlinem3u/publicdomainm3u/main/movies.m3u") }
    var search by remember { mutableStateOf("") }
    var channels by remember { mutableStateOf(emptyList<Channel>()) }
    var selectedCategory by remember { mutableStateOf("Tümü") }
    var currentChannel by remember { mutableStateOf("IPTV PRO'ya hoş geldin") }
    var loading by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Türk kanalları, filmler ve yedek +18 listeleri otomatik güncelleniyor.") }
    var favorites by remember { mutableStateOf(setOf<String>()) }
    var showFavorites by remember { mutableStateOf(false) }
    var adultUnlocked by remember { mutableStateOf(false) }
    var showAdultPinDialog by remember { mutableStateOf(false) }
    var adultPin by remember { mutableStateOf("") }
    var adultPinError by remember { mutableStateOf("") }
    var isFullscreen by remember { mutableStateOf(false) }

    val activity = context as? ComponentActivity
    fun setFullscreen(enabled: Boolean) {
        isFullscreen = enabled
        activity?.requestedOrientation = if (enabled) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.window?.let { window ->
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            if (enabled) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    BackHandler(enabled = isFullscreen) { setFullscreen(false) }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    val categories = listOf("Tümü") + channels.map { it.category }.distinct().filter { it.isNotBlank() }.sorted()
    val filtered = channels.filter { channel ->
        (selectedCategory == "Tümü" || channel.category == selectedCategory) &&
            channel.name.contains(search, ignoreCase = true) &&
            (!showFavorites || favorites.contains(channel.url))
    }

    fun play(channel: Channel) {
        currentChannel = channel.name
        if (channel.url.startsWith("placeholder://")) {
            message = "${channel.name}: Lisanslı yayın bağlantısı henüz eklenmedi."
            return
        }
        player.setMediaItem(MediaItem.fromUri(channel.url))
        player.prepare()
        player.playWhenReady = true
    }

    fun loadPlaylist() {
        if (playlistUrl.isBlank() && personalPlaylistUrl.isBlank()) {
            message = "Ücretsiz kaynak veya kendi M3U bağlantın gerekli."
            return
        }
        loading = true
        message = "Kanal listesi yükleniyor..."
        (context as? ComponentActivity)?.lifecycleScope?.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val combined = mutableListOf<Channel>()
                    if (playlistUrl.isNotBlank()) combined.addAll(downloadM3u(playlistUrl.trim()))
                    if (turkishLanguagePlaylistUrl.isNotBlank()) {
                        runCatching { downloadM3u(turkishLanguagePlaylistUrl.trim()) }
                            .getOrDefault(emptyList()).forEach { item ->
                                combined.add(if (isSportsChannel(item)) item.copy(category = "Spor") else item)
                            }
                    }
                    if (turkishAllPlaylistUrl.isNotBlank()) {
                        runCatching { downloadM3u(turkishAllPlaylistUrl.trim()) }
                            .getOrDefault(emptyList()).forEach { item ->
                                combined.add(if (isSportsChannel(item)) item.copy(category = "Spor") else item)
                            }
                    }
                    if (personalPlaylistUrl.isNotBlank() && personalPlaylistUrl.trim() != playlistUrl.trim()) {
                        combined.addAll(downloadM3u(personalPlaylistUrl.trim()))
                    }
                    val movieChannels = if (movieChannelsUrl.isNotBlank()) {
                        downloadM3u(movieChannelsUrl.trim()).map { it.copy(category = "Film Kanalları") }
                    } else emptyList()
                    val sportsChannels = if (sportsPlaylistUrl.isNotBlank()) {
                        runCatching {
                            downloadM3u(sportsPlaylistUrl.trim()).map { it.copy(category = "Spor") }
                        }.getOrDefault(emptyList())
                    } else emptyList()
                    val documentaryChannels = if (documentaryPlaylistUrl.isNotBlank()) {
                        runCatching { downloadM3u(documentaryPlaylistUrl.trim()).map { it.copy(category = "Belgesel Kanalları") } }.getOrDefault(emptyList())
                    } else emptyList()
                    val beinPlaceholders = (
                        (1..10).map { "beIN SPORTS $it" } +
                        listOf("beIN SPORTS 11", "beIN SPORTS 12") +
                        (1..16).map { "beIN SPORTS FR $it" } +
                        (1..3).map { "beIN MOVIES $it" }
                    ).map { name ->
                        Channel(name, "placeholder://${name.replace(" ", "_")}", if (name.contains("MOVIES")) "Film Kanalları" else "Spor")
                    }
                    val publicDomainMovies = if (publicDomainMoviesUrl.isNotBlank()) {
                        runCatching { downloadM3u(publicDomainMoviesUrl.trim()).map { it.copy(category = "Ücretsiz Klasik Filmler") } }.getOrDefault(emptyList())
                    } else emptyList()
                    val adultPlaylistUrls = listOf("https://gist.githubusercontent.com/639936/ee108ef4fc3eadcc23c41408fa0d107e/raw/gistfile1.m3u", "https://iptvmate.net/files/xxx.m3u", "https://iptvmate.net/files/adult.m3u") +
                        context.getSharedPreferences("iptv_sources", Context.MODE_PRIVATE).getStringSet("adultm3u_discovered", emptySet()).orEmpty().toList()
                    val adultStreams = adultPlaylistUrls.flatMapIndexed { index, address ->
                        runCatching {
                            downloadM3u(address).mapNotNull { item ->
                                if (index == 0 && item.category != "+18") null else item.copy(category = "+18")
                            }
                        }.getOrDefault(emptyList())
                    }.distinctBy { it.url }
                    (combined + sportsChannels + movieChannels + documentaryChannels + publicDomainMovies + adultStreams + beinPlaceholders)
                    .distinctBy { it.url }
                    .map { item ->
                        val translatedCategory = when {
                            isSportsChannel(item) -> "Spor"
                            item.category.equals("News", true) -> "Haber"
                            item.category.equals("Entertainment", true) -> "Eğlence"
                            item.category.equals("General", true) || item.category.equals("Undefined", true) -> "Genel"
                            item.category.equals("Kids", true) || item.category.contains("Animation", true) -> "Çocuk"
                            item.category.equals("Music", true) -> "Müzik"
                            item.category.equals("Documentary", true) -> "Belgesel Kanalları"
                            item.category.equals("Education", true) -> "Eğitim"
                            item.category.equals("Religious", true) -> "Dini"
                            item.category.equals("Movies", true) -> "Film Kanalları"
                            item.category.equals("Series", true) -> "Dizi Kanalları"
                            else -> item.category
                        }
                        item.copy(category = translatedCategory)
                    }
                }
                channels = result
                selectedCategory = "Tümü"
                showFavorites = false
                val adultCount = result.count { it.category == "+18" }
                message = if (result.isEmpty()) "Yayın bulunamadı. Kaynakları veya bağlantıyı kontrol et." else "${result.size} yayın yüklendi. Türkiye ve Türkçe listeleri birleştirildi. $adultCount +18 kayıt bulundu. Yenileme: 6 saatte bir."
            } catch (e: Exception) {
                message = "Liste yüklenemedi: ${e.localizedMessage ?: "Bağlantıyı kontrol et."}"
            } finally {
                loading = false
            }
        } ?: run {
            loading = false
            message = "Yükleme başlatılamadı."
        }
    }

    LaunchedEffect(Unit) {
        loadPlaylist()
        while (true) {
            delay(6 * 60 * 60 * 1000L)
            loadPlaylist()
        }
    }

    MaterialTheme {
        if (isFullscreen) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    factory = { ctx -> PlayerView(ctx).also { view -> view.player = player; view.useController = true; view.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT } },
                    modifier = Modifier.fillMaxSize()
                )
                TextButton(onClick = { setFullscreen(false) }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                    Text("⛶ KÜÇÜLT", color = Color.White)
                }
            }
        } else {
        if (showSourceDialog) {
            AlertDialog(
                onDismissRequest = { showSourceDialog = false },
                title = { Text("Özel yayın kaynağı", color = Color.White) },
                text = {
                    Column {
                        Text("Abonelik adresi telefonda şifreli saklanır ve ekranda gizlenir.", color = Color.LightGray)
                        OutlinedTextField(
                            value = sourceInput,
                            onValueChange = { sourceInput = it },
                            label = { Text("M3U adresi") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val candidate = sourceInput.trim()
                        if (candidate.startsWith("https://", true)) {
                            savePrivatePlaylistUrl(context, candidate)
                            personalPlaylistUrl = candidate
                            sourceInput = ""
                            showSourceDialog = false
                            loadPlaylist()
                        } else {
                            message = "Güvenlik için özel abonelik adresi HTTPS olmalı."
                        }
                    }) { Text("ŞİFRELE VE KAYDET", color = Color(0xFFFFC928)) }
                },
                dismissButton = {
                    TextButton(onClick = { sourceInput = ""; showSourceDialog = false }) {
                        Text("İPTAL", color = Color.LightGray)
                    }
                },
                backgroundColor = Color(0xFF17243A)
            )
        }
        if (showAdultPinDialog) {
            AlertDialog(
                onDismissRequest = { showAdultPinDialog = false },
                title = { Text("+18 Kategorisi", color = Color.White) },
                text = {
                    Column {
                        Text("PIN girin", color = Color.White)
                        OutlinedTextField(value = adultPin, onValueChange = { adultPin = it.take(8) }, label = { Text("PIN") })
                        if (adultPinError.isNotBlank()) Text(adultPinError, color = Color.Red)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (adultPin == "1234") {
                            adultUnlocked = true
                            selectedCategory = "+18"
                            showAdultPinDialog = false
                        } else adultPinError = "Şifre yanlış"
                    }) { Text("AÇ", color = Color(0xFFFFC928)) }
                }
            )
        }
        Row(
            Modifier.fillMaxSize().navigationBarsPadding().background(
                Brush.verticalGradient(listOf(Color(0xFF080B13), Color(0xFF101A2B), Color(0xFF080B13)))
            )
        ) {
            Column(
                Modifier.width(76.dp).fillMaxHeight()
                    .background(Color(0xFF0C1422))
                    .verticalScroll(rememberScrollState())
                    .padding(top = 14.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(R.drawable.iptv_eagle),
                    "IPTV PRO Kartal", Modifier.size(54.dp)
                )
                Text("PRO", color = Color(0xFFFFC928), fontSize = 10.sp)
                Spacer(Modifier.height(8.dp))
                val navItems = listOf(
                    Triple("⌂", "ANA", "Tümü"),
                    Triple("▣", "CANLI", "Tümü"),
                    Triple("▶", "FİLM", "Film Kanalları"),
                    Triple("▤", "DİZİ", "Dizi Kanalları"),
                    Triple("⚽", "SPOR", "Spor"),
                    Triple("▧", "BELGESEL", "Belgesel Kanalları"),
                    Triple("★", "FAV", "FAVORİLER"),
                    Triple("🔞", "+18", "+18")
                )
                navItems.forEach { item ->
                    val active = when (item.third) {
                        "FAVORİLER" -> showFavorites
                        "+18" -> selectedCategory == "+18"
                        else -> selectedCategory == item.third && !showFavorites
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 5.dp)
                            .background(if (active) Color(0xFF263B55) else Color.Transparent, RoundedCornerShape(12.dp))
                            .clickable {
                                when (item.third) {
                                    "FAVORİLER" -> { showFavorites = !showFavorites; selectedCategory = "Tümü" }
                                    "+18" -> { adultPin = ""; adultPinError = ""; showAdultPinDialog = true }
                                    "Film Kanalları" -> { selectedCategory = categories.firstOrNull { it.contains("Film") } ?: "Film Kanalları"; showFavorites = false }
                                    "Belgesel Kanalları" -> { selectedCategory = categories.firstOrNull { it.contains("Belgesel") } ?: "Belgesel Kanalları"; showFavorites = false }
                                    "Dizi Kanalları" -> { selectedCategory = categories.firstOrNull { it.contains("Dizi") } ?: "Dizi Kanalları"; showFavorites = false }
                                    else -> { selectedCategory = item.third; showFavorites = false }
                                }
                            }
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(item.first, color = if (active) Color(0xFFFFC928) else Color(0xFFB8C5D9), fontSize = 19.sp)
                        Text(item.second, color = if (active) Color.White else Color(0xFF8D9BB1), fontSize = 8.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { startAppUpdate(context, { message = it }, { updating = it }) }) {
                    Text("⬆", color = Color(0xFF43D9A0), fontSize = 18.sp)
                }
            }
            Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("IPTV PRO", color = Color.White, fontSize = 23.sp)
                        Text("TELEVİZYONUN YENİ ADRESİ", color = Color(0xFFFFC928), fontSize = 9.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { sourceInput = ""; showSourceDialog = true }) {
                        Text("⚙ KAYNAK", color = Color(0xFFFFC928), fontSize = 10.sp)
                    }
                    Text(if (loading) "YÜKLENİYOR" else "● CANLI", color = Color(0xFF43D9A0), fontSize = 10.sp)
                }
                TextButton(
                    onClick = { startAppUpdate(context, { message = it }, { updating = it }) },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    enabled = !updating
                ) {
                    Text(
                        if (updating) "GÜNCELLEME İNDİRİLİYOR..." else "⬆  UYGULAMAYI GÜNCELLE",
                        color = Color(0xFF43D9A0),
                        fontSize = 13.sp
                    )
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        Box(
                            Modifier.fillMaxWidth().height(150.dp)
                                .background(
                                    Brush.linearGradient(listOf(Color(0xFF7A1F2B), Color(0xFF263B59), Color(0xFF123C36))),
                                    RoundedCornerShape(18.dp)
                                ).padding(17.dp)
                        ) {
                            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.78f)) {
                                Text("IPTV PRO • ÖZEL SEÇKİ", color = Color(0xFFFFD45C), fontSize = 10.sp)
                                Text("İzlemenin keyfi\ntek ekranda.", color = Color.White, fontSize = 25.sp, lineHeight = 28.sp)
                                Text(message, color = Color(0xFFD2D9E5), fontSize = 9.sp, maxLines = 2)
                            }
                            androidx.compose.foundation.Image(
                                androidx.compose.ui.res.painterResource(R.drawable.iptv_eagle),
                                "Kartal", Modifier.size(76.dp).align(Alignment.CenterEnd)
                            )
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true, label = { Text("⌕  Kanal veya içerik ara") }
                        )
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (showFavorites) "FAVORİLERİM" else if (selectedCategory == "Tümü") "ÖNE ÇIKAN YAYINLAR" else selectedCategory.uppercase(), color = Color.White, fontSize = 15.sp)
                            TextButton(onClick = { loadPlaylist() }, enabled = !loading) {
                                Text(if (loading) "BEKLE" else "↻ YENİLE", color = Color(0xFF43D9A0), fontSize = 11.sp)
                            }
                        }
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            items(listOf("Tümü", "Film Kanalları", "Ücretsiz Klasik Filmler", "Dizi Kanalları", "Belgesel Kanalları", "Spor")) { cat ->
                                FilterChip(cat, selectedCategory == cat, Color(0xFFFFC928)) {
                                    selectedCategory = cat
                                    showFavorites = false
                                }
                            }
                        }
                    }
                    item {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val wideLayout = maxWidth >= 600.dp
                            if (wideLayout) {
                                Row(Modifier.fillMaxWidth().height(300.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Column(Modifier.weight(0.66f).fillMaxHeight()) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text("ŞİMDİ OYNATILIYOR  •  $currentChannel", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                            TextButton(onClick = { setFullscreen(true) }) { Text("⛶ TAM EKRAN", color = Color(0xFFFFC928), fontSize = 10.sp) }
                                        }
                                        AndroidView(factory = { ctx -> PlayerView(ctx).also { it.player = player; it.useController = true } }, modifier = Modifier.fillMaxWidth().weight(1f))
                                    }
                                    Column(Modifier.weight(0.34f).fillMaxHeight().background(Color(0xFF101C2D), RoundedCornerShape(12.dp)).padding(8.dp)) {
                                        Text("KANAL LİSTESİ", color = Color(0xFFFFC928), fontSize = 11.sp)
                                        LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                            items(filtered, key = { it.url }) { ch ->
                                                Row(Modifier.fillMaxWidth().background(if (currentChannel == ch.name) Color(0xFF263B55) else Color(0xFF17243A), RoundedCornerShape(8.dp)).clickable { play(ch) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    Text(ch.name, color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 2)
                                                    Text(if (favorites.contains(ch.url)) "★" else "☆", color = Color(0xFFFFC928), modifier = Modifier.clickable { favorites = if (favorites.contains(ch.url)) favorites - ch.url else favorites + ch.url })
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text("ŞİMDİ OYNATILIYOR  •  $currentChannel", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                        TextButton(onClick = { setFullscreen(true) }) { Text("⛶ TAM EKRAN", color = Color(0xFFFFC928), fontSize = 10.sp) }
                                    }
                                    AndroidView(factory = { ctx -> PlayerView(ctx).also { it.player = player; it.useController = true } }, modifier = Modifier.fillMaxWidth().height(190.dp))
                                    Text("KANAL LİSTESİ", color = Color(0xFFFFC928), fontSize = 11.sp)
                                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 250.dp).background(Color(0xFF101C2D), RoundedCornerShape(12.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        items(filtered, key = { it.url }) { ch ->
                                            Row(Modifier.fillMaxWidth().background(if (currentChannel == ch.name) Color(0xFF263B55) else Color(0xFF17243A), RoundedCornerShape(8.dp)).clickable { play(ch) }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(ch.name, color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                                Text(if (favorites.contains(ch.url)) "★" else "☆", color = Color(0xFFFFC928), modifier = Modifier.clickable { favorites = if (favorites.contains(ch.url)) favorites - ch.url else favorites + ch.url })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Text("IPTV PRO", color = Color(0xFF71829D), fontSize = 10.sp, modifier = Modifier.padding(bottom = 16.dp))
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        colors = ButtonDefaults.buttonColors(
            backgroundColor = if (selected) accent else Color(0xFF253149),
            contentColor = if (selected) Color(0xFF07111B) else Color.White
        )
    ) {
        Text(label, fontSize = 12.sp)
    }
}

private fun startAppUpdate(context: Context, onStatus: (String) -> Unit, onUpdating: (Boolean) -> Unit) {
    val activity = context as? ComponentActivity ?: run {
        onStatus("Güncelleme bu ekranda başlatılamadı.")
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
        onStatus("Güncelleme için bu uygulamaya APK yükleme izni ver. İzin verdikten sonra butona tekrar bas.")
        activity.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
        )
        return
    }
    onUpdating(true)
    activity.lifecycleScope.launch {
        try {
            val apkFile = withContext(Dispatchers.IO) {
                val connection = (URL("https://github.com/metinnn0972/IPTV-PRO/releases/latest/download/IPTV-PRO.apk")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 60000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "IPTV-PRO-Updater")
                }
                try {
                    if (connection.responseCode !in 200..299) {
                        throw IllegalStateException("Yeni sürüm bulunamadı (HTTP ${connection.responseCode}).")
                    }
                    val target = File(activity.cacheDir, "iptv-pro-update.apk")
                    connection.inputStream.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    target
                } finally {
                    connection.disconnect()
                }
            }
            val apkUri = FileProvider.getUriForFile(
                activity, "${activity.packageName}.provider", apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(installIntent)
            onStatus("Güncelleme indirildi. Android kurulum ekranında Güncelle'ye dokun.")
        } catch (error: Exception) {
            onStatus("Güncelleme başarısız: ${error.localizedMessage ?: "Bağlantıyı kontrol et."}")
        } finally {
            onUpdating(false)
        }
    }
}

private fun normalizeChannelName(name: String): String =
    name.lowercase()
        .replace("ı", "i").replace("ğ", "g").replace("ü", "u")
        .replace("ş", "s").replace("ö", "o").replace("ç", "c")
        .filter { it.isLetterOrDigit() }

private fun isSportsChannel(channel: Channel): Boolean {
    val name = normalizeChannelName(channel.name)
    val group = normalizeChannelName(channel.category)
    val sportsNames = listOf(
        "trtspor", "trtsporyildiz", "aspor", "sports", "sport",
        "eurosport", "futbol", "basketbol", "spor"
    )
    return sportsNames.any { name.contains(it) || group.contains(it) }
}

private fun isSelectedTurkishChannel(name: String): Boolean {
    val normalized = normalizeChannelName(name)
    val selected = listOf(
        "trt1", "trthaber", "trtspor", "trtsporyildiz", "trtcocuk", "trtbelgesel",
        "atv", "kanald", "showtv", "startv", "now", "tv8",
        "kanal7", "beyaztv", "ahaber", "aspor", "ntv", "haberturk",
        "cnnturk", "tgrthaber", "360", "sozcutv", "halktv",
        "tele1", "bloomberght", "eurosport"
    )
    return selected.any { normalized == it || normalized.startsWith(it) }
}

private fun downloadM3u(address: String): List<Channel> {
    val connection = (URL(address).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 20000
        setRequestProperty("User-Agent", "IPTV-PRO/1.1")
    }
    try {
        val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val result = mutableListOf<Channel>()
        var name = ""
        var group = "Diğer"
        var logo: String? = null
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                name = line.substringAfterLast(',', "Kanal").trim().ifBlank { "Kanal" }
                group = Regex("group-title=\"([^\"]*)\"").find(line)?.groupValues?.get(1) ?: "Diğer"
                if (group.equals("Movies", true)) group = "Film Kanalları"
                if (group.equals("Series", true)) group = "Dizi Kanalları"
                if (group.contains("18") || group.contains("adult", true) || group.contains("xxx", true)) group = "+18"
                logo = Regex("tvg-logo=\"([^\"]*)\"").find(line)?.groupValues?.get(1)
            } else if (line.isNotBlank() && !line.startsWith("#") &&
                (line.startsWith("http://", true) || line.startsWith("https://", true))) {
                result.add(Channel(name.ifBlank { "Kanal ${result.size + 1}" }, line, group.ifBlank { "Diğer" }, logo))
                name = ""
                group = "Diğer"
                logo = null
            }
        }
        return result
    } finally {
        connection.disconnect()
    }
}

private fun privatePlaylistPreferences(context: Context): android.content.SharedPreferences {
    val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    return EncryptedSharedPreferences.create(
        context,
        "iptv_private_sources",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
}

private fun loadPrivatePlaylistUrl(context: Context): String =
    runCatching { privatePlaylistPreferences(context).getString("private_m3u_url", "").orEmpty() }
        .getOrDefault("")

private fun savePrivatePlaylistUrl(context: Context, address: String) {
    privatePlaylistPreferences(context).edit().putString("private_m3u_url", address).apply()
}
