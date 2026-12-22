
package com.example.iptvpro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { IPTVApp() }
    }
}

data class Channel(val name: String, val category: String)

@Composable
fun IPTVApp() {
    val channels = remember {
        listOf(
            Channel("TRT 1", "Ulusal"),
            Channel("ATV", "Ulusal"),
            Channel("Kanal D", "Ulusal"),
            Channel("Show TV", "Ulusal"),
            Channel("Star TV", "Ulusal"),
            Channel("TV8", "Ulusal"),
            Channel("TRT Spor", "Spor"),
            Channel("TRT Haber", "Haber")
        )
    }

    var selected by remember { mutableStateOf("Tümü") }
    var search by remember { mutableStateOf("") }
    var current by remember { mutableStateOf("Kanal seçilmedi") }

    val filtered = channels.filter {
        (selected == "Tümü" || it.category == selected) &&
        it.name.contains(search, ignoreCase = true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF10131C))
            .padding(16.dp)
    ) {
        Text("IPTV PRO", color = Color.White, fontSize = 28.sp)
        Text("Akıllı televizyon deneyimi", color = Color.Gray)

        Spacer(Modifier.height(18.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .background(Color(0xFF20283A), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("▶", color = Color(0xFF35D6A0), fontSize = 42.sp)
                Text(current, color = Color.White, fontSize = 20.sp)
                Text("Oynatıcı alanı", color = Color.Gray)
            }
        }

        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            label = { Text("Kanal ara") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Tümü", "Ulusal", "Spor", "Haber").forEach { category ->
                Button(
                    onClick = { selected = category },
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor =
                            if (selected == category) Color(0xFF168C70)
                            else Color(0xFF30394B)
                    )
                ) {
                    Text(category, color = Color.White)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Text("KANALLAR", color = Color.White, fontSize = 20.sp)

        LazyColumn {
            items(filtered) { channel ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .background(Color(0xFF20283A), RoundedCornerShape(10.dp))
                        .clickable { current = channel.name }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("📺", fontSize = 22.sp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(channel.name, color = Color.White)
                        Text(channel.category, color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
