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
        androidx.work.WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(\n            "adult_m3u_daily_refresh",\n            androidx.work.ExistingPeriodicWorkPolicy.KEEP,\n            androidx.work.PeriodicWorkRequestBuilder<AdultPlaylistDiscoveryWorker>(24, java.util.concurrent.TimeUnit.HOURS).build()\n        )\n        setContent { IptvProApp() }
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
    val adultPlaylistUrls = listOf("https://gist.githubusercontent.com/639936/ee108ef4fc3eadcc23c41408fa0d107e/raw/gistfile1.m3u", "https://iptvmate.net/files/xxx.m3u", "https://iptvmate.net/files/adult.m3u") + context.getSharedPreferences("iptv_sources", Context.MODE_PRIVATE).getStringSet("adultm3u_discovered", emptySet()).orEmpty().toList()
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
                        runCatching { downloadM3u(publicDomainMoviesUrl.trim()).map { it.copy(category = "Ücretsiz Klasik Filmler") } }.getOrDefault(emptyList())
                    } else emptyList()
                    val adultStreams = adultPlaylistUrls.flatMapIndexed { index, address ->
                        runCatching {
                            downloadM3u(address).mapNotNull { item ->
                                if (index == 0 && item.category != "+18") null else item.copy(category = "+18")
                            }
                        }.getOrDefault(emptyList())
                    }.distinctBy { it.url }
                    combined.filter { isSelectedTurkishChannel(it.name) } + movieChannels + publicDomainMovies + adultStreams
                }
                channels = result
                selectedCategory = "Tümü"
                showFavorites = false
                val adultCount = result.count { it.category == "+18" }
                message = if (result.isEmpty()) "Yayın bulunamadı. Kaynakları veya bağlantıyı kontrol et." else "${result.size} yayın yüklendi. Üç +18 kaynağından $adultCount kayıt alındı. Yenileme: 6 saatte bir."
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
        if (showAdultPinDialog) {
            AlertDialog(onDismissRequest = { showAdultPinDialog = false }, title = { Text("+18 Kategorisi") },
                text = { Column { Text("PIN girin"); OutlinedTextField(value = adultPin, onValueChange = { adultPin = it.take(8) }, label = { Text("PIN") }); if(adultPinError.isNotBlank()) Text(adultPinError, color=Color.Red) } },
                confirmButton = { TextButton(onClick = { if(adultPin=="1234"){adultUnlocked=true;selectedCategory="+18";showAdultPinDialog=false}else adultPinError="Şifre yanlış" }) { Text("AÇ") } })
        }
        Column(Modifier.fillMaxSize().background(Color(0xFF080D18))) {
            Row(Modifier.fillMaxWidth().background(Color(0xFF111B2D)).padding(14.dp), verticalAlignment=Alignment.CenterVertically) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.iptv_eagle), "Kartal", Modifier.size(52.dp))
                Spacer(Modifier.width(10.dp)); Column { Text("IPTV PRO", color=Color.White, fontSize=24.sp); Text("CANLI TV • FİLM • DİZİ", color=Color(0xFFFFC84A), fontSize=10.sp) }
                Spacer(Modifier.weight(1f)); TextButton(onClick={startAppUpdate(context,{message=it},{updating=it})}) { Text(if(updating) "İNDİRİLİYOR" else "GÜNCELLE", color=Color(0xFF43D9A0)) }
            }
            Column(Modifier.weight(1f).padding(14.dp)) {
                Box(Modifier.fillMaxWidth().height(125.dp).background(Color(0xFF1B3150),RoundedCornerShape(16.dp)).padding(16.dp)) {
                    Column(Modifier.align(Alignment.CenterStart)) { Text("EĞLENCEYE HOŞ GELDİN",color=Color(0xFFFFC84A),fontSize=11.sp); Text("İzlemenin keyfi\ntek ekranda",color=Color.White,fontSize=25.sp); Text(message,color=Color(0xFFB8C5D9),fontSize=10.sp,maxLines=1) }
                    Text("▶",Modifier.align(Alignment.CenterEnd),color=Color(0xFF43D9A0),fontSize=48.sp)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value=search,onValueChange={search=it},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("Kanal / içerik ara")})
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    items(listOf("ANA SAYFA","CANLI TV","FİLMLER","DİZİLER","FAVORİLER","+18")) { tab ->
                        FilterChip(tab, when(tab){"CANLI TV"->selectedCategory=="Tümü";"FAVORİLER"->showFavorites;"+18"->selectedCategory=="+18";"FİLMLER"->selectedCategory.contains("Film");"DİZİLER"->selectedCategory.contains("Dizi");else->false},Color(0xFFFFC84A)) {
                            when(tab) {
                                "ANA SAYFA","CANLI TV"->{selectedCategory="Tümü";showFavorites=false}
                                "FİLMLER"->{selectedCategory=categories.firstOrNull{it.contains("Film")} ?: "Film Kanalları";showFavorites=false}
                                "DİZİLER"->{selectedCategory=categories.firstOrNull{it.contains("Dizi")} ?: "Dizi Kanalları";showFavorites=false}
                                "FAVORİLER"->showFavorites=!showFavorites
                                "+18"->{adultPin="";adultPinError="";showAdultPinDialog=true}
                            }
                        }
                    }
                    items(categories) { cat -> FilterChip(cat,selectedCategory==cat,Color(0xFF43D9A0)){selectedCategory=cat;showFavorites=false} }
                }
                Spacer(Modifier.height(12.dp))
                Text(if(selectedCategory=="Tümü") "ÖNE ÇIKAN YAYINLAR" else selectedCategory.uppercase(),color=Color.White,fontSize=15.sp)
                Spacer(Modifier.height(8.dp))
                LazyRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    items(filtered,key={it.url}) { ch ->
                        Column(Modifier.width(140.dp).fillMaxHeight().background(Color(0xFF17243A),RoundedCornerShape(12.dp)).clickable{play(ch)}.padding(8.dp)) {
                            Box(Modifier.fillMaxWidth().weight(1f).background(Color(0xFF263B59),RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center) {
                                if(!ch.logo.isNullOrBlank()) coil.compose.AsyncImage(model=ch.logo,contentDescription=ch.name,modifier=Modifier.fillMaxSize())
                                else Text(if(ch.category.contains("Film")) "🎬" else "▶",fontSize=36.sp,color=Color(0xFFFFC84A))
                            }
                            Spacer(Modifier.height(7.dp)); Text(ch.name,color=Color.White,fontSize=12.sp,maxLines=2); Text(ch.category,color=Color(0xFF9EACC5),fontSize=10.sp)
                            Row { Text("İZLE",color=Color(0xFF43D9A0),fontSize=11.sp); Spacer(Modifier.weight(1f)); Text(if(favorites.contains(ch.url)) "★" else "☆",color=Color(0xFFFFC84A),modifier=Modifier.clickable{favorites=if(favorites.contains(ch.url))favorites-ch.url else favorites+ch.url}) }
                        }
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically) { Text("OYNATILIYOR: $currentChannel",color=Color.White,fontSize=11.sp,modifier=Modifier.weight(1f)); TextButton(onClick={loadPlaylist()},enabled=!loading){Text("YENİLE")} }
                AndroidView(factory={ctx->PlayerView(ctx).also { view -> view.player = player; view.useController = true }},modifier=Modifier.height(1.dp).fillMaxWidth())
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
