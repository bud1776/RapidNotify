package com.rapidnotify.app

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Ntfy {
    const val PRIORITY_URGENT = 5
    const val PRIORITY_HIGH = 4
    const val PRIORITY_DEFAULT = 3
    const val TAG_URGENT = "rotating_light"

    fun applyAuth(ctx: Context, g: Group, c: HttpURLConnection) {
        val token = g.token(ctx)
        if (token.isEmpty()) return
        // "user:password" -> Basic auth, anything else -> Bearer access token.
        val value = if (token.contains(':') && !token.startsWith("tk_")) {
            "Basic " + Base64.encodeToString(token.toByteArray(), Base64.NO_WRAP)
        } else {
            "Bearer $token"
        }
        c.setRequestProperty("Authorization", value)
    }

    /** Publishes [body] to the group's topic. Returns the ntfy message id. Blocking. */
    @Throws(IOException::class)
    fun publish(ctx: Context, g: Group, body: String, priority: Int, tags: String): String {
        val url = URL("${g.server(ctx)}/${g.topic(ctx)}")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            c.setRequestProperty("Priority", priority.toString())
            if (TAG_URGENT in tags.split(",")) c.setRequestProperty("Title", "URGENT ALERT")
            if (tags.isNotEmpty()) c.setRequestProperty("Tags", tags)
            applyAuth(ctx, g, c)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = runCatching { c.errorStream?.bufferedReader()?.readText() }.getOrNull()
                throw IOException("HTTP $code ${err?.take(200) ?: ""}".trim())
            }
            val resp = c.inputStream.bufferedReader().readText()
            return runCatching { JSONObject(resp).optString("id") }.getOrNull()
                ?.takeIf { it.isNotEmpty() } ?: "local-${System.currentTimeMillis()}"
        } finally {
            c.disconnect()
        }
    }
}
