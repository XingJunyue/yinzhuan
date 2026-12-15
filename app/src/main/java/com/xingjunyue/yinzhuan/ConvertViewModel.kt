package com.xingjunyue.yinzhuan

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class JobState { Waiting, Working, Done, Failed }

class Job(val id: Long, val uri: Uri, val name: String) {
    var state by mutableStateOf(JobState.Waiting)
    var progress by mutableStateOf(0f)
    var detail by mutableStateOf("")
}

class ConvertViewModel(app: Application) : AndroidViewModel(app) {
    val jobs = mutableStateListOf<Job>()
    private val queue = Channel<Job>(Channel.UNLIMITED)
    private var nextId = 0L
    private val prefs = app.getSharedPreferences("yz", android.content.Context.MODE_PRIVATE)
    var mode by mutableStateOf(runCatching { OutMode.valueOf(prefs.getString("ncm_mode", "MP3")!!) }.getOrDefault(OutMode.MP3))
        private set

    fun changeMode(m: OutMode) { mode = m; prefs.edit().putString("ncm_mode", m.name).apply() }

    init {
        viewModelScope.launch {
            for (j in queue) run(j)
        }
    }

    fun add(uris: List<Uri>) {
        val ctx = getApplication<Application>()
        for (u in uris) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val j = Job(nextId++, u, Converter.displayName(ctx, u))
            jobs.add(j)
            queue.trySend(j)
        }
    }

    fun clear() { jobs.removeAll { it.state == JobState.Done || it.state == JobState.Failed } }

    private suspend fun run(j: Job) {
        val ctx = getApplication<Application>()
        j.state = JobState.Working
        val tmp = File(ctx.cacheDir, "out")
        try {
            val r = withContext(Dispatchers.Default) {
                Converter.convertAny(ctx, j.uri, tmp, mode) { p -> viewModelScope.launch(Dispatchers.Main) { j.progress = p } }
            }
            withContext(Dispatchers.IO) {
                try { Converter.publish(ctx, r.file, Converter.baseName(j.name), r.ext) } finally { r.file.delete() }
            }
            val mib = String.format(Locale.US, "%.1f", r.bytes / 1048576.0)
            val sec = r.durationUs / 1_000_000
            val len = "${sec / 60}:${String.format(Locale.US, "%02d", sec % 60)}"
            val what = when (r.kind) {
                "lossless" -> "FLAC 无损"
                "copied" -> "MP3" + (if (r.kbps > 0) " ${r.kbps}kbps" else "") + "（NCM 里原本就是 MP3，未重新编码）"
                else -> "MP3 ${r.kbps}kbps"
            }
            j.detail = "完成 · $what · $mib MiB · $len" +
                (if (r.hasCover) " · 有封面" else " · 无封面") +
                (if (r.kind == "encoded" && r.kbps < 320) " · 为不超过 45 MiB 已降码率" else "")
            j.state = JobState.Done
        } catch (e: Throwable) {
            j.detail = "失败：" + (e.message ?: e.javaClass.simpleName)
            j.state = JobState.Failed
        }
    }
}
