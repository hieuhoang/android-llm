package com.example.llm_text_app

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import android.util.Log
import android.view.WindowManager
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class MainActivity : FlutterActivity() {
    private val modelDescriptors = mutableMapOf<String, ParcelFileDescriptor>()
    private val verificationGeneration = AtomicInteger()
    private val preferences by lazy { getSharedPreferences("model_download", Context.MODE_PRIVATE) }
    private val downloads by lazy { getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "llm_text_app/build_info")
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "buildInfo" -> result.success(
                        mapOf(
                            "timestamp" to BuildConfig.BUILD_TIMESTAMP,
                            "buildType" to BuildConfig.BUILD_TYPE,
                        ),
                    )
                    "keepScreenOn" -> {
                        if (call.arguments == true) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                        result.success(null)
                    }
                    else -> result.notImplemented()
                }
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "llm_text_app/model_download")
            .setMethodCallHandler { call, result ->
                try {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        throw UnsupportedOperationException("Public model downloads require Android 10 or later.")
                    }
                    val key = call.argument<String>("key")
                    when (call.method) {
                        "start" -> result.success(startDownload(requireNotNull(key)))
                        "status" -> {
                            val name = requireNotNull(key)
                            thread(name = "model-download-status") {
                                try {
                                    val status = downloadStatus(name)
                                    runOnUiThread { result.success(status) }
                                } catch (error: Exception) {
                                    runOnUiThread {
                                        result.error("model_download", error.message, null)
                                    }
                                }
                            }
                        }
                        "open" -> {
                            val name = requireNotNull(key)
                            modelDescriptors.remove(name)?.close()
                            val uri = requireNotNull(modelUri(name)) {
                                "Model file is not available: $name"
                            }
                            val descriptor = requireNotNull(
                                contentResolver.openFileDescriptor(uri, "r"),
                            ) { "Could not open model file: $name" }
                            modelDescriptors[name] = descriptor
                            result.success(descriptor.fd)
                        }
                        "verify" -> {
                            val name = requireNotNull(key)
                            val expected = requireNotNull(call.argument<String>("checksum"))
                            val uri = requireNotNull(modelUri(name)) {
                                "Model file is not available: $name"
                            }
                            val descriptor = requireNotNull(modelDescriptors[name]) { "Model file is not open: $name" }
                            val path = "/proc/self/fd/${descriptor.fd}"
                            val generation = verificationGeneration.incrementAndGet()
                            thread(name = "model-checksum") {
                                try {
                                    val checksum = FileInputStream(path).use { input ->
                                        fun identity(): String {
                                            val stat = Os.fstat(input.fd)
                                            return "$uri:$expected:${stat.st_dev}:${stat.st_ino}:${stat.st_size}:" +
                                                "${stat.st_mtim.tv_sec}:${stat.st_mtim.tv_nsec}:" +
                                                "${stat.st_ctim.tv_sec}:${stat.st_ctim.tv_nsec}"
                                        }
                                        val cacheKey = "verified_$name"
                                        val verifiedDownload = "$uri:$expected"
                                        val pendingKey = pendingVerificationKey(name)
                                        var initialIdentity = identity()
                                        check(generation == verificationGeneration.get()) { "Model verification stopped." }
                                        val cached = preferences.getString(cacheKey, null)
                                        if (preferences.getString(pendingKey, null) != uri.toString()) {
                                            Log.i("ModelVerification", "Trusting existing model file: $name")
                                            expected
                                        } else if (cached == verifiedDownload) {
                                            check(preferences.edit().remove(pendingKey).commit()) {
                                                "Could not save model verification."
                                            }
                                            Log.i("ModelVerification", "Reusing verified download: $name")
                                            expected
                                        } else {
                                            check(preferences.edit().remove(cacheKey).commit()) { "Could not clear model verification." }
                                            Log.i("ModelVerification", "Verifying download: $name")
                                            for (attempt in 0..1) {
                                                val digest = MessageDigest.getInstance("SHA-256")
                                                val buffer = ByteArray(256 * 1024)
                                                while (true) {
                                                    check(generation == verificationGeneration.get()) { "Model verification stopped." }
                                                    val count = input.read(buffer)
                                                    if (count < 0) break
                                                    digest.update(buffer, 0, count)
                                                }
                                                check(generation == verificationGeneration.get()) { "Model verification stopped." }
                                                val finalIdentity = identity()
                                                if (finalIdentity != initialIdentity) {
                                                    check(attempt == 0) { "Model file changed during verification: $name." }
                                                    Log.i("ModelVerification", "File changed; retrying verification: $name")
                                                    initialIdentity = finalIdentity
                                                    input.channel.position(0)
                                                    continue
                                                }
                                                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                                                check(actual == expected) { "Checksum mismatch for $name." }
                                                check(
                                                    preferences.edit()
                                                        .putString(cacheKey, verifiedDownload)
                                                        .remove(pendingKey)
                                                        .commit(),
                                                ) {
                                                    "Could not save model verification."
                                                }
                                                Log.i("ModelVerification", "Verified download: $name")
                                                return@use actual
                                            }
                                            error("Model verification did not complete: $name.")
                                        }
                                    }
                                    runOnUiThread { result.success(checksum) }
                                } catch (error: Exception) {
                                    if (error.message?.startsWith("Checksum mismatch") == true) {
                                        contentResolver.delete(uri, null, null)
                                        preferences.edit()
                                            .remove(uriPreferenceKey(name))
                                            .remove(pendingVerificationKey(name))
                                            .remove("verified_$name")
                                            .apply()
                                    }
                                    runOnUiThread { result.error("model_verification", error.message, null) }
                                }
                            }
                        }
                        "cancelVerification" -> {
                            verificationGeneration.incrementAndGet()
                            result.success(null)
                        }
                        "cancel" -> {
                            val name = requireNotNull(key)
                            val id = preferences.getLong(preferenceKey(name), -1)
                            if (id != -1L &&
                                downloadRow(id)?.get("status") != DownloadManager.STATUS_SUCCESSFUL
                            ) {
                                downloads.remove(id)
                                preferences.edit().remove(preferenceKey(name)).apply()
                            }
                            result.success(null)
                        }
                        "close" -> {
                            closeDescriptors()
                            result.success(null)
                        }
                        else -> result.notImplemented()
                    }
                } catch (error: Exception) {
                    result.error("model_download", error.message, null)
                }
            }
    }

    private fun preferenceKey(key: String) = if (key == "qwen3") "id" else "id_$key"
    private fun uriPreferenceKey(key: String) = "uri_$key"
    private fun legacyUriPreferenceKey(key: String) = "legacy_uri_$key"
    private fun pendingVerificationKey(key: String) = "verify_pending_$key"

    private fun modelFilename(key: String): String = when (key) {
        "qwen3" -> "Qwen3-0.6B-Q8_0.gguf"
        "omni_q2" -> "Qwen2.5-Omni-3B-Q2_K.gguf"
        "omni" -> "Qwen2.5-Omni-3B-Q4_K_M.gguf"
        "omni_q8" -> "Qwen2.5-Omni-3B-Q8_0.gguf"
        "omni_projector" -> "mmproj-Qwen2.5-Omni-3B-Q8_0.gguf"
        else -> throw IllegalArgumentException("Unknown model file: $key")
    }

    private fun modelUri(key: String): Uri? {
        val filename = modelFilename(key)
        val uri = findPublicFile(filename, modelDirectory)
        if (uri != null) {
            preferences.edit().putString(uriPreferenceKey(key), uri.toString()).apply()
            return uri
        }
        preferences.edit().remove(uriPreferenceKey(key)).apply()
        return null
    }

    private val modelDirectory = "${Environment.DIRECTORY_DOWNLOADS}/AndroidLLM/"

    private fun findPublicFile(filename: String, relativePath: String): Uri? {
        val cursor = contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME} = ? AND " +
                "${MediaStore.Downloads.RELATIVE_PATH} = ? AND " +
                "${MediaStore.Downloads.IS_PENDING} = 0",
            arrayOf(filename, relativePath),
            "${MediaStore.Downloads.DATE_ADDED} ASC",
        ) ?: return null
        cursor.use {
            if (!it.moveToFirst()) return null
            return ContentUris.withAppendedId(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                it.getLong(it.getColumnIndexOrThrow(MediaStore.Downloads._ID)),
            )
        }
    }

    private fun startDownload(key: String): Long {
        val (repo, revision) = when (key) {
            "qwen3" -> "Qwen/Qwen3-0.6B-GGUF" to "23749fefcc72300e3a2ad315e1317431b06b590a"
            "omni_q2" -> "unsloth/Qwen2.5-Omni-3B-GGUF" to "9eb5b23b5222c0ec3b81ce932e35a7f21a9b75d3"
            "omni" -> "ggml-org/Qwen2.5-Omni-3B-GGUF" to "75f1b73b657a50f5092502799457ccb4a4a1f9df"
            "omni_q8" -> "ggml-org/Qwen2.5-Omni-3B-GGUF" to "75f1b73b657a50f5092502799457ccb4a4a1f9df"
            "omni_projector" -> "ggml-org/Qwen2.5-Omni-3B-GGUF" to "75f1b73b657a50f5092502799457ccb4a4a1f9df"
            else -> throw IllegalArgumentException("Unknown model file: $key")
        }
        val filename = modelFilename(key)
        val prefKey = preferenceKey(key)
        val publicFile = findPublicFile(filename, modelDirectory)
        if (publicFile != null) {
            val existingId = preferences.getLong(prefKey, -1)
            if (existingId != -1L) downloads.remove(existingId)
            preferences.edit()
                .putString(uriPreferenceKey(key), publicFile.toString())
                .remove(legacyUriPreferenceKey(key))
                .remove(prefKey)
                .apply()
            return 0L
        }
        preferences.edit().remove(uriPreferenceKey(key)).apply()
        val existing = preferences.getLong(prefKey, -1)
        if (existing != -1L) {
            val status = downloadRow(existing)
            if (status != null && status["status"] != DownloadManager.STATUS_FAILED) return existing
            if (status != null) downloads.remove(existing)
            preferences.edit().remove(prefKey).apply()
        }
        val legacyFile = findPublicFile(filename, "${Environment.DIRECTORY_DOWNLOADS}/")
        if (legacyFile != null) {
            preferences.edit()
                .putString(legacyUriPreferenceKey(key), legacyFile.toString())
                .apply()
            return 0L
        }
        val url = "https://huggingface.co/$repo/resolve/$revision/$filename"
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(filename)
            .setDescription("Downloading the on-device language model")
            .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, filename)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val id = downloads.enqueue(request)
        preferences.edit().putLong(prefKey, id).apply()
        return id
    }

    private fun downloadStatus(key: String): Map<String, Any>? {
        val filename = modelFilename(key)
        val publicFile = findPublicFile(filename, modelDirectory)
        if (publicFile != null) {
            preferences.edit().putString(uriPreferenceKey(key), publicFile.toString()).apply()
            val size = contentResolver.query(
                publicFile,
                arrayOf(MediaStore.Downloads.SIZE),
                null,
                null,
                null,
            )?.use {
                if (it.moveToFirst()) it.getLong(it.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)) else 0L
            } ?: 0L
            return completedStatus(size)
        }
        val legacyUri = preferences.getString(legacyUriPreferenceKey(key), null)?.let(Uri::parse)
            ?: findPublicFile(filename, "${Environment.DIRECTORY_DOWNLOADS}/")
        if (legacyUri != null) {
            copyToModelDirectory(key, filename, legacySource = legacyUri)
            val size = modelFileSize(requireNotNull(modelUri(key)))
            return completedStatus(size)
        }
        val id = preferences.getLong(preferenceKey(key), -1)
        if (id == -1L) return null
        val row = downloadRow(id) ?: run {
            preferences.edit().remove(preferenceKey(key)).apply()
            return null
        }
        if (row["status"] == DownloadManager.STATUS_SUCCESSFUL) {
            copyToModelDirectory(key, filename, downloadId = id)
            return completedStatus(modelFileSize(requireNotNull(modelUri(key))))
        }
        return row
    }

    private fun downloadRow(id: Long): Map<String, Any>? {
        val cursor = downloads.query(DownloadManager.Query().setFilterById(id))
        cursor.use {
            if (it == null || !it.moveToFirst()) return null
            fun value(column: String): Long = it.getLong(it.getColumnIndexOrThrow(column))
            return mapOf(
                "status" to value(DownloadManager.COLUMN_STATUS).toInt(),
                "reason" to value(DownloadManager.COLUMN_REASON),
                "received" to value(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                "total" to value(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
            )
        }
    }

    private fun completedStatus(size: Long) = mapOf(
        "status" to DownloadManager.STATUS_SUCCESSFUL,
        "reason" to 0L,
        "received" to size,
        "total" to size,
    )

    private fun modelFileSize(uri: Uri): Long {
        val cursor = contentResolver.query(
            uri,
            arrayOf(MediaStore.Downloads.SIZE),
            null,
            null,
            null,
        ) ?: error("Could not read model file size: $uri")
        cursor.use {
            check(it.moveToFirst()) { "Model file is unavailable: $uri" }
            return it.getLong(it.getColumnIndexOrThrow(MediaStore.Downloads.SIZE))
        }
    }

    private fun copyToModelDirectory(
        key: String,
        filename: String,
        downloadId: Long? = null,
        legacySource: Uri? = null,
    ) {
        findPublicFile(filename, modelDirectory)?.let { existing ->
            preferences.edit()
                .putString(uriPreferenceKey(key), existing.toString())
                .remove(legacyUriPreferenceKey(key))
                .apply()
            if (downloadId != null) {
                downloads.remove(downloadId)
                preferences.edit().remove(preferenceKey(key)).apply()
            }
            return
        }
        removePendingFiles(filename)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, filename)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, modelDirectory)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val destination = contentResolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            values,
        ) ?: error("Could not create public model file: $filename")
        try {
            val source: InputStream = if (downloadId != null) {
                ParcelFileDescriptor.AutoCloseInputStream(downloads.openDownloadedFile(downloadId))
            } else {
                requireNotNull(contentResolver.openInputStream(requireNotNull(legacySource))) {
                    "Could not open existing model file: $filename"
                }
            }
            source.use { input ->
                val output = requireNotNull(contentResolver.openOutputStream(destination, "w")) {
                    "Could not write public model file: $filename"
                }
                output.use { input.copyTo(it, 256 * 1024) }
            }
            check(
                preferences.edit()
                    .putString(uriPreferenceKey(key), destination.toString())
                    .putString(pendingVerificationKey(key), destination.toString())
                    .commit(),
            ) { "Could not save model file state." }
            val published = contentResolver.update(
                destination,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null,
            )
            check(published == 1) { "Could not publish model file: $filename" }
            if (downloadId != null) {
                downloads.remove(downloadId)
                check(preferences.edit().remove(preferenceKey(key)).commit()) {
                    "Could not clear completed download state."
                }
            }
            check(preferences.edit().remove(legacyUriPreferenceKey(key)).commit()) {
                "Could not clear migrated model state."
            }
        } catch (error: Exception) {
            contentResolver.delete(destination, null, null)
            throw error
        }
    }

    private fun removePendingFiles(filename: String) {
        val cursor = contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME} = ? AND " +
                "${MediaStore.Downloads.RELATIVE_PATH} = ? AND " +
                "${MediaStore.Downloads.IS_PENDING} = 1",
            arrayOf(filename, modelDirectory),
            null,
        ) ?: return
        val pendingUris = cursor.use {
            buildList {
                while (it.moveToNext()) {
                    add(
                        ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            it.getLong(it.getColumnIndexOrThrow(MediaStore.Downloads._ID)),
                        ),
                    )
                }
            }
        }
        pendingUris.forEach { contentResolver.delete(it, null, null) }
    }

    private fun closeDescriptors() {
        verificationGeneration.incrementAndGet()
        modelDescriptors.values.forEach { it.close() }
        modelDescriptors.clear()
    }

    override fun onDestroy() {
        closeDescriptors()
        super.onDestroy()
    }
}
