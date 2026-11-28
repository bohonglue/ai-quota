package app.aiquota.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class HttpException(val code: Int, val body: String) : IOException("HTTP $code")

/** 很小的 HTTP 工具，只用系統內建的 HttpURLConnection，不另外加套件 */
object Http {
    private const val USER_AGENT = "ai-quota-android"

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): String =
        request("GET", url, headers, null, null)

    suspend fun postJson(url: String, body: JSONObject, headers: Map<String, String> = emptyMap()): String =
        request("POST", url, headers, body.toString(), "application/json")

    suspend fun postForm(url: String, form: Map<String, String>, headers: Map<String, String> = emptyMap()): String =
        request(
            "POST", url, headers,
            form.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" },
            "application/x-www-form-urlencoded",
        )

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        contentType: String?,
    ): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (contentType != null) setRequestProperty("Content-Type", contentType)
        }
        try {
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw HttpException(code, text.take(500))
            text
        } finally {
            conn.disconnect()
        }
    }
}
