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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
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
    var personalPlaylistUrl by remember { mutableStateOf("") }
    var movieChannelsUrl by remember { mutableStateOf("https://iptv-org.github.io/iptv/categories/movies.m3u") }
    var publicDomainMoviesUrl by remember { mutableStateOf("https://raw.githubusercontent.com/onlinem3u/publicdomainm3u/main/movies.m3u") }
    var search by remember { mutableStateOf("") }
    var channels by remember { mutableStateOf(emptyList<Channel>()) }
    var selectedCategory by remember { mutableStateOf("Tümü") }
    var currentChannel by remember { mutableStateOf("IPTV PRO'ya hoş geldin") }
    var loading by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Türk kanalları, film kanalları ve kamu malı klasik filmler ayrı kategorilerde yükleniyor.") }
    var favorites by remember { mutableStateOf(setOf<String>()) }
    var showFavorites by remember { mutableStateOf(false) }
    var adultUnlocked by remember { mutableStateOf(false) }
    var showAdultPinDialog by remember { mutableStateOf(false) }
    var adultPin by remember { mutableStateOf("") }
    var adultPinError by remember { mutableStateOf("") }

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
                    if (personalPlaylistUrl.isNotBlank() && personalPlaylistUrl.trim() != playlistUrl.trim()) {
                        combined.addAll(downloadM3u(personalPlaylistUrl.trim()).filter { isSelectedTurkishChannel(it.name) })
                    }
                    val movieChannels = if (movieChannelsUrl.isNotBlank()) {
                        downloadM3u(movieChannelsUrl.trim()).map { it.copy(category = "Film Kanalları") }
                    } else emptyList()
                    val publicDomainMovies = if (publicDomainMoviesUrl.isNotBlank()) {
                        downloadM3u(publicDomainMoviesUrl.trim()).map { it.copy(category = "Ücretsiz Klasik Filmler") }
                    } else emptyList()
                    combined.filter { isSelectedTurkishChannel(it.name) } + movieChannels + publicDomainMovies
                }
                channels = result
                selectedCategory = "Tümü"
                showFavorites = false
                message = if (result.isEmpty()) "Seçili Türk kanalları bulunamadı. Kaynağı veya bağlantıyı kontrol et." else "${result.size} yayın yüklendi. Türk kanalları, film kanalları ve klasik filmler kategorilere ayrıldı."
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
            delay(12 * 60 * 60 * 1000L)
            loadPlaylist()
        }
    }

    MaterialTheme {
        if (showAdultPinDialog) {
            AlertDialog(
                onDismissRequest = { showAdultPinDialog = false },
                title = { Text("+18 Kategorisi") },
                text = {
                    Column {
                        Text("Bu kategoriyi açmak için şifre girin.")
                        OutlinedTextField(value = adultPin, onValueChange = { adultPin = it.take(8); adultPinError = "" }, singleLine = true, label = { Text("Şifre") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                        if (adultPinError.isNotBlank()) Text(adultPinError, color = Color.Red)
                    }
                },
                confirmButton = { TextButton(onClick = {
                    if (adultPin == "1234") { adultUnlocked = true; selectedCategory = "+18"; showFavorites = false; showAdultPinDialog = false }
                    else adultPinError = "Şifre yanlış."
                }) { Text("AÇ") } },
                dismissButton = { TextButton(onClick = { showAdultPinDialog = false }) { Text("İPTAL") } }
            )
        }
        Column(
            Modifier.fillMaxSize().background(Color(0xFF0B1020)).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("IPTV", color = Color.White, fontSize = 28.sp)
                Text(" PRO", color = Color(0xFF38D6A5), fontSize = 28.sp)
                Spacer(Modifier.weight(1f))
                Text("LIVE PLAYER", color = Color(0xFF9AA8C2), fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))

            Box(
                Modifier.fillMaxWidth().height(205.dp)
                    .background(Color.Black, RoundedCornerShape(14.dp))
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            Text(currentChannel, color = Color.White, fontSize = 17.sp, modifier = Modifier.padding(top = 8.dp))

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = playlistUrl,
                onValueChange = { playlistUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Türk kanalları kaynağı") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = TextFieldDefaults.outlinedTextFieldColors(
                    textColor = Color.White,
                    focusedBorderColor = Color(0xFF38D6A5),
                    unfocusedBorderColor = Color(0xFF46516A),
                    focusedLabelColor = Color(0xFF38D6A5),
                    unfocusedLabelColor = Color(0xFF9AA8C2)
                )
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = personalPlaylistUrl,
                onValueChange = { personalPlaylistUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Kendi IPTV M3U / M3U8 bağlantın (isteğe bağlı)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = TextFieldDefaults.outlinedTextFieldColors(
                    textColor = Color.White,
                    focusedBorderColor = Color(0xFF38D6A5),
                    unfocusedBorderColor = Color(0xFF46516A),
                    focusedLabelColor = Color(0xFF38D6A5),
                    unfocusedLabelColor = Color(0xFF9AA8C2)
                )
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = movieChannelsUrl,
                onValueChange = { movieChannelsUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Film kanalları M3U kaynağı") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = TextFieldDefaults.outlinedTextFieldColors(textColor = Color.White, focusedBorderColor = Color(0xFF38D6A5), unfocusedBorderColor = Color(0xFF46516A), focusedLabelColor = Color(0xFF38D6A5), unfocusedLabelColor = Color(0xFF9AA8C2))
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = publicDomainMoviesUrl,
                onValueChange = { publicDomainMoviesUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Ücretsiz klasik filmler M3U kaynağı") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                colors = TextFieldDefaults.outlinedTextFieldColors(textColor = Color.White, focusedBorderColor = Color(0xFF38D6A5), unfocusedBorderColor = Color(0xFF46516A), focusedLabelColor = Color(0xFF38D6A5), unfocusedLabelColor = Color(0xFF9AA8C2))
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { loadPlaylist() },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF168C70), contentColor = Color.White)
            ) {
                Text(if (loading) "KANALLAR YÜKLENİYOR..." else "KANALLARI VE FİLMLERİ GÜNCELLE")
            }
            Text(message, color = Color(0xFF9AA8C2), fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            Button(
                onClick = { startAppUpdate(context, { message = it }, { updating = it }) },
                enabled = !updating,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF34496B), contentColor = Color.White)
            ) {
                Text(if (updating) "GÜNCELLEME İNDİRİLİYOR..." else "UYGULAMAYI GÜNCELLE")
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Kanal ara") },
                colors = TextFieldDefaults.outlinedTextFieldColors(
                    textColor = Color.White,
                    focusedBorderColor = Color(0xFF38D6A5),
                    unfocusedBorderColor = Color(0xFF46516A),
                    focusedLabelColor = Color(0xFF38D6A5),
                    unfocusedLabelColor = Color(0xFF9AA8C2)
                )
            )
            Spacer(Modifier.height(7.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                item {
                    FilterChip("Favoriler", showFavorites, Color(0xFFB58BFF)) { showFavorites = !showFavorites }
                }
                items(categories) { category ->
                    FilterChip(category, selectedCategory == category, if (category == "+18") Color(0xFFE05272) else Color(0xFF38D6A5)) {
                        if (category == "+18" && !adultUnlocked) {
                            adultPin = ""
                            adultPinError = ""
                            showAdultPinDialog = true
                        } else {
                            selectedCategory = category
                            showFavorites = false
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("KANALLAR  ·  ${filtered.size}", color = Color.White, fontSize = 16.sp)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filtered, key = { it.url }) { channel ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(Color(0xFF192238), RoundedCornerShape(10.dp))
                            .clickable { play(channel) }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("▶", color = Color(0xFF38D6A5), fontSize = 17.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(channel.name, color = Color.White, fontSize = 14.sp)
                            Text(channel.category, color = Color(0xFF9AA8C2), fontSize = 11.sp)
                        }
                        Text(
                            if (favorites.contains(channel.url)) "★" else "☆",
                            color = Color(0xFFFFD166),
                            fontSize = 23.sp,
                            modifier = Modifier.clickable {
                                favorites = if (favorites.contains(channel.url)) favorites - channel.url else favorites + channel.url
                            }.padding(horizontal = 8.dp)
                        )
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

private fun isSelectedTurkishChannel(name: String): Boolean {
    val normalized = name.lowercase()
        .replace("ı", "i").replace("ğ", "g").replace("ü", "u")
        .replace("ş", "s").replace("ö", "o").replace("ç", "c")
        .filter { it.isLetterOrDigit() }
    val selected = listOf(
        "trt1", "trthaber", "trtspor", "trtcocuk", "trtbelgesel",
        "atv", "kanald", "showtv", "startv", "now", "tv8",
        "kanal7", "beyaztv", "ahaber", "ntv", "haberturk",
        "cnnturk", "tgrthaber", "360", "sozcutv", "halktv",
        "tele1", "bloomberght"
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
