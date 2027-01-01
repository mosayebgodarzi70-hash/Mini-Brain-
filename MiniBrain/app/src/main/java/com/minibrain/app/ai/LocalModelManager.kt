package com.minibrain.app.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object LocalModelManager {
    const val FILE_NAME = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
    private const val MODEL_URL = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
    private const val MIN_EXPECTED_BYTES = 300L * 1024L * 1024L
    private const val MAX_EXPECTED_BYTES = 360L * 1024L * 1024L

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .callTimeout(30, TimeUnit.MINUTES)
        .build()

    fun modelFile(context: Context) = File(context.filesDir, FILE_NAME)
    fun isDownloaded(context: Context): Boolean {
        val file = modelFile(context)
        return file.exists() && file.length() in MIN_EXPECTED_BYTES..MAX_EXPECTED_BYTES
    }

    suspend fun download(context: Context, onProgress: suspend (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val target = modelFile(context)
        val partial = File(context.filesDir, "$FILE_NAME.part")
        val request = Request.Builder().url(MODEL_URL).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("دریافت مدل ناموفق بود: HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("سرور فایل مدل را برنگرداند.")
            val declared = body.contentLength()
            if (declared > 0 && declared !in MIN_EXPECTED_BYTES..MAX_EXPECTED_BYTES) {
                throw IllegalStateException("اندازه فایل با مدل مورد انتظار سازگار نیست: $declared بایت")
            }
            var copied = 0L
            var lastPercent = -1
            body.byteStream().use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(1024 * 128)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        val percent = if (declared > 0) ((copied * 100) / declared).toInt().coerceIn(0, 100) else -1
                        if (percent != lastPercent && percent >= 0) {
                            lastPercent = percent
                            withContext(Dispatchers.Main) { onProgress(percent) }
                        }
                    }
                    output.fd.sync()
                }
            }
            if (copied !in MIN_EXPECTED_BYTES..MAX_EXPECTED_BYTES || (declared > 0 && copied != declared)) {
                partial.delete()
                throw IllegalStateException("دانلود کامل یا معتبر نیست. حجم دریافت‌شده: $copied بایت")
            }
        }
        if (target.exists()) target.delete()
        if (!partial.renameTo(target)) {
            partial.copyTo(target, overwrite = true)
            partial.delete()
        }
        target
    }
}