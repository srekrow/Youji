package com.mailhub.app.backup

import com.mailhub.app.core.AppError
import com.mailhub.app.core.AppResult
import com.mailhub.app.core.DiagLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

data class RemoteEntry(
    val name: String,
    val path: String,
    val size: Long,
    val lastModified: String?,
    val isDirectory: Boolean
)

/**
 * Minimal WebDAV client — only what a backup feature needs: MKCOL, PUT, GET, PROPFIND.
 * Works with Nextcloud, Synology, 坚果云 (Jianguoyun requires an app password), Alist, etc.
 */
class WebDavClient(
    private val baseUrl: String,
    private val userName: String,
    private val password: String,
    private val http: OkHttpClient
) {
    private val auth: String = Credentials.basic(userName, password)
    private val base = baseUrl.trim().trimEnd('/')

    private val propfindBody = """
        <?xml version="1.0" encoding="utf-8"?>
        <d:propfind xmlns:d="DAV:">
          <d:prop>
            <d:displayname/>
            <d:getcontentlength/>
            <d:getlastmodified/>
            <d:resourcetype/>
          </d:prop>
        </d:propfind>
    """.trimIndent()

    suspend fun testConnection(): AppResult<String> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(base + "/")
                .header("Authorization", auth)
                .method("PROPFIND", propfindBody.toRequestBody("application/xml".toMediaType()))
                .header("Depth", "0")
                .build()
            http.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> AppResult.Ok("服务器可访问（${response.code}）")
                    response.code == 401 || response.code == 403 -> AppResult.Err(
                        AppError(
                            "WebDAV 认证失败",
                            "服务器拒绝了用户名或密码。",
                            "坚果云等服务需要使用“应用密码”而不是登录密码。",
                            retryable = false
                        )
                    )
                    response.code == 404 -> AppResult.Err(
                        AppError("路径不存在", "请检查 WebDAV 地址是否包含正确的目录。", "例如 https://dav.jianguoyun.com/dav/我的坚果云")
                    )
                    else -> AppResult.Err(
                        AppError("无法访问 WebDAV", "服务器返回 ${response.code}。", "请确认地址、端口与协议（http/https）。")
                    )
                }
            }
        } catch (t: Throwable) {
            DiagLog.w("WebDAV", "test failed", t)
            AppResult.Err(
                AppError("连接失败", "无法连接 WebDAV 服务器。", "请检查网络与服务器地址，自建服务请确认证书有效。", technical = t.message)
            )
        }
    }

    suspend fun ensureDirectory(dirPath: String): AppResult<Unit> = withContext(Dispatchers.IO) {
        val segments = dirPath.trim('/').split('/').filter { it.isNotBlank() }
        var current = base
        try {
            segments.forEach { segment ->
                current = "$current/$segment"
                val request = Request.Builder()
                    .url(current)
                    .header("Authorization", auth)
                    .method("MKCOL", "".toRequestBody(null))
                    .build()
                http.newCall(request).execute().use { response ->
                    // 201 created, 405 already exists — both fine.
                    if (!response.isSuccessful && response.code != 405) {
                        return@withContext AppResult.Err(
                            AppError("无法创建备份目录", "服务器返回 ${response.code}。", "请确认该账号有写入权限。")
                        )
                    }
                }
            }
            AppResult.Ok(Unit)
        } catch (t: Throwable) {
            AppResult.Err(
                AppError("无法创建备份目录", t.message?.take(120) ?: "写入失败。", "请检查权限后重试。")
            )
        }
    }

    suspend fun upload(remotePath: String, bytes: ByteArray): AppResult<Unit> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(buildUrl(remotePath))
                .header("Authorization", auth)
                .put(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) AppResult.Ok(Unit)
                else AppResult.Err(
                    AppError("上传失败", "服务器返回 ${response.code}。", "请确认目录可写、空间充足。")
                )
            }
        } catch (t: Throwable) {
            DiagLog.w("WebDAV", "upload failed", t)
            AppResult.Err(AppError("上传失败", "网络错误。", "请重试。", technical = t.message))
        }
    }

    suspend fun download(remotePath: String): AppResult<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(buildUrl(remotePath))
                .header("Authorization", auth)
                .get()
                .build()
            http.newCall(request).execute().use { response ->
                val body = response.body
                if (response.isSuccessful && body != null) AppResult.Ok(body.bytes())
                else AppResult.Err(
                    AppError("下载失败", "服务器返回 ${response.code}。", "备份文件可能已被移动或删除。")
                )
            }
        } catch (t: Throwable) {
            DiagLog.w("WebDAV", "download failed", t)
            AppResult.Err(AppError("下载失败", "网络错误。", "请重试。", technical = t.message))
        }
    }

    suspend fun list(dirPath: String): AppResult<List<RemoteEntry>> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(buildUrl(dirPath.trimEnd('/') + "/"))
                .header("Authorization", auth)
                .method("PROPFIND", propfindBody.toRequestBody("application/xml".toMediaType()))
                .header("Depth", "1")
                .build()
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext AppResult.Err(
                        AppError("无法读取备份列表", "服务器返回 ${response.code}。", "请确认目录路径正确。")
                    )
                }
                AppResult.Ok(parseMultiStatus(body))
            }
        } catch (t: Throwable) {
            DiagLog.w("WebDAV", "list failed", t)
            AppResult.Err(AppError("无法读取备份列表", "网络错误。", "请重试。", technical = t.message))
        }
    }

    private fun buildUrl(path: String): String {
        val clean = path.trim('/')
        return if (clean.isEmpty()) "$base/" else "$base/$clean"
    }

    private fun parseMultiStatus(xml: String): List<RemoteEntry> {
        val entries = mutableListOf<RemoteEntry>()
        runCatching {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(StringReader(xml))

            var href: String? = null
            var length = 0L
            var modified: String? = null
            var isDir = false
            var insideResponse = false
            var inCollection = false

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name.lowercase().substringAfter(':')) {
                        "response" -> {
                            insideResponse = true
                            href = null; length = 0L; modified = null; isDir = false
                        }
                        "collection" -> inCollection = true
                        "getcontentlength" -> length = parser.nextText().trim().toLongOrNull() ?: 0L
                        "getlastmodified" -> modified = parser.nextText().trim()
                        "href" -> href = parser.nextText().trim()
                    }
                    XmlPullParser.END_TAG -> when (parser.name.lowercase().substringAfter(':')) {
                        "collection" -> { inCollection = false; isDir = true }
                        "response" -> {
                            if (insideResponse && href != null) {
                                val decoded = runCatching {
                                    java.net.URLDecoder.decode(href, "UTF-8")
                                }.getOrDefault(href)
                                val name = decoded.trimEnd('/').substringAfterLast('/')
                                val pathPart = decoded.substringAfter(baseUrl)
                                entries += RemoteEntry(
                                    name = name,
                                    path = pathPart.trimStart('/'),
                                    size = length,
                                    lastModified = modified,
                                    isDirectory = isDir || inCollection
                                )
                            }
                            insideResponse = false
                        }
                    }
                }
                event = parser.next()
            }
        }.onFailure { DiagLog.w("WebDAV", "PROPFIND parse failed", it) }
        return entries.filter { it.name.isNotBlank() }
    }
}
