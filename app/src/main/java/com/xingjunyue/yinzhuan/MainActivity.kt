package com.xingjunyue.yinzhuan

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

class MainActivity : ComponentActivity() {
    private val vm: ConvertViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        if (savedInstanceState == null) handle(intent)
        setContent { App(vm) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> stream(intent)?.let { uris += it }
            Intent.ACTION_SEND_MULTIPLE -> streams(intent)?.let { uris += it }
            Intent.ACTION_VIEW -> intent.data?.let { uris += it }
        }
        if (uris.isNotEmpty()) vm.add(uris)
    }

    @Suppress("DEPRECATION")
    private fun stream(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun streams(i: Intent): List<Uri>? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
}

private val Blue = Color(0xFF1F6FEB)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: ConvertViewModel) {
    val scheme = lightColorScheme(primary = Blue)
    MaterialTheme(colorScheme = scheme) {
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) vm.add(uris)
        }
        Surface(Modifier.fillMaxSize(), color = Color(0xFFF6F7F9)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(28.dp))
                Text("音转", fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("转成 320kbps MP3，支持网易云 NCM，保留封面和歌曲信息，MP3 不超过 45 MiB",
                    fontSize = 14.sp, color = Color(0xFF666A70), modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { pick.launch(arrayOf("audio/*", "application/octet-stream")) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = MaterialTheme.shapes.large
                ) { Text("选择音频", fontSize = 17.sp) }
                Text("也可以在文件管理或网盘里「分享」给音转。输出到 音乐/音转 文件夹。",
                    fontSize = 12.sp, color = Color(0xFF8A8F96), modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(14.dp))
                Text("网易云 NCM 转成", fontSize = 14.sp, color = Color(0xFF444A50))
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = vm.mode == OutMode.MP3, onClick = { vm.changeMode(OutMode.MP3) }, label = { Text("MP3 320k") })
                    FilterChip(selected = vm.mode == OutMode.LOSSLESS, onClick = { vm.changeMode(OutMode.LOSSLESS) }, label = { Text("FLAC 无损") })
                }
                Text(if (vm.mode == OutMode.LOSSLESS) "NCM 里是 FLAC 就原样解出 FLAC；里面本来是 MP3 的只能出 MP3。" else "NCM 里是 FLAC 就转 320k MP3；里面是 MP3 的直接解出，不重新压缩。",
                    fontSize = 12.sp, color = Color(0xFF8A8F96), modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(16.dp))
                if (vm.jobs.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val done = vm.jobs.count { it.state == JobState.Done }
                        Text("$done / ${vm.jobs.size} 完成", fontSize = 14.sp, color = Color(0xFF444A50), modifier = Modifier.weight(1f))
                        if (vm.jobs.none { it.state == JobState.Working || it.state == JobState.Waiting }) {
                            TextButton(onClick = { vm.clear() }) { Text("清空") }
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(vm.jobs, key = { it.id }) { JobRow(it) }
                }
            }
        }
    }
}

@Composable
private fun JobRow(j: Job) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(j.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            when (j.state) {
                JobState.Waiting -> Text("排队中", fontSize = 13.sp, color = Color(0xFF8A8F96))
                JobState.Working -> {
                    LinearProgressIndicator(progress = j.progress, modifier = Modifier.fillMaxWidth())
                    Text("转换中 ${(j.progress * 100).toInt()}%", fontSize = 13.sp, color = Color(0xFF8A8F96), modifier = Modifier.padding(top = 4.dp))
                }
                JobState.Done -> Text(j.detail, fontSize = 13.sp, color = Color(0xFF1A7F37))
                JobState.Failed -> Text(j.detail, fontSize = 13.sp, color = Color(0xFFCF222E))
            }
        }
    }
}
