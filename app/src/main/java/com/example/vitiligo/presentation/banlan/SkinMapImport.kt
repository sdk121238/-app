package com.example.vitiligo.presentation.banlan

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.algorithms.*
import java.io.File
import java.nio.FloatBuffer
import java.nio.file.Files
import kotlinx.coroutines.*

/** 只保留所需波段的只读缓冲区，关闭查看器后不写入足迹或采集记录。 */
internal class ImportedSpectrum private constructor(
    override val width: Int, override val height: Int, override val wavelengthsNm: List<Double?>,
    private val planes: Map<Int, FloatBuffer>,
) : SkinSpectrum {
    override fun rawBand(index: Int): FloatBuffer = planes.getValue(index).asReadOnlyBuffer()

    companion object {
        fun read(folder: File, algorithm: SkinMapAlgorithm): ImportedSpectrum {
            val data = SpectralCube.open(folder)
            require(data.width.toLong() * data.height <= 1048576) { "图片超过 1048576 像素，请先裁剪。" }
            val indices = SkinMetric.entries.flatMap { algorithm.bands(data, it) }.map { it.index }.distinct()
            require(indices.isNotEmpty()) { "缺少可分析的红光或近红外波段，请检查波长和单位。" }
            return ImportedSpectrum(data.width, data.height, data.wavelengthsNm, indices.associateWith(data::rawBand))
        }
    }
}

/** 文档选择器只读取用户选中的一对文件，临时文件名固定，不拼接外部路径。 */
private fun Context.importPair(uris: List<Uri>, algorithm: SkinMapAlgorithm): ImportedSpectrum {
    require(uris.size == 2) { "请同时选择同名的 HDR 和 BSQ 两个文件。" }
    val files = uris.map { uri ->
        val key = OpenableColumns.DISPLAY_NAME
        val name = contentResolver.query(uri, arrayOf(key), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: error("无法读取文件名")
        name to uri
    }
    require(files.map { it.first.substringBeforeLast('.').lowercase() }.distinct().size == 1 &&
        files.map { it.first.substringAfterLast('.').lowercase() }.toSet() == setOf("hdr","bsq")) {
        "请选同一次采集的同名文件，例如 skin.hdr 和 skin.bsq。"
    }
    val dir = Files.createTempDirectory(cacheDir.toPath(), "map-").toFile()
    try {
        for ((name, uri) in files) {
            val ext = name.substringAfterLast('.').lowercase()
            val limit = if (ext == "hdr") 131072 else 128 * 1024 * 1024
            requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                File(dir, "map.$ext").outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= limit) { "文件过大。HDR 最大 128 KB，BSQ 最大 128 MB。" }
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
        return ImportedSpectrum.read(dir, algorithm)
    } finally { dir.deleteRecursively() }
}

@Composable
internal fun SpectrumImportEntry(row: @Composable (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val algorithm = (context.applicationContext as VitiligoApplication).algorithms.skinMaps
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<ImportedSpectrum?>(null) }
    var busy by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            error = ""
            try {
                data = withContext(Dispatchers.IO) { context.importPair(uris, algorithm) }
                prompt = false
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = (e as? IllegalArgumentException)?.message ?: "读取失败，请检查文件权限与格式。" }
            finally { busy = false }
        }
    }
    row { error = ""; prompt = true }
    if (prompt) AlertDialog(onDismissRequest = { if (!busy) prompt = false },
        title = { Text("导入光谱看热力图") },
        text = { Text(error.ifBlank { "长按多选同名的 .hdr 和 .bsq 文件。支持含波长和单位的 ENVI 32 位浮点 BSQ。水分分析需要同一画面中约 850 和 970 nm 的波段。仅临时查看，不会写入足迹。" }) },
        confirmButton = { TextButton({ picker.launch(arrayOf("*/*")) }, enabled = !busy) {
            Text(if (busy) "正在读取…" else "选择两个文件")
        } }, dismissButton = { TextButton({ prompt = false }, enabled = !busy) { Text("取消") } })
    data?.let { HeatmapDialog(it, null, imported = true) { data = null } }
}
