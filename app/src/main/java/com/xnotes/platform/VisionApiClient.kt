package com.xnotes.platform

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Lightweight OpenAI-compatible multimodal Vision API client using [HttpURLConnection].
 */
object VisionApiClient {

    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 180_000

    sealed class ConnectionTestResult {
        data class Ok(val exactModelFound: Boolean, val modelCount: Int) : ConnectionTestResult()
        data class CaseMismatch(val suggestedModelId: String) : ConnectionTestResult()
        data class Error(val message: String) : ConnectionTestResult()
    }

    class ApiException(message: String) : Exception(message)

    /** Normalizes a user-supplied base URL to e.g. `https://api.example.com/v1`. */
    fun normalizeBaseUrl(raw: String): String {
        var u = raw.trim().trimEnd('/')
        if (u.endsWith("/chat/completions", ignoreCase = true)) {
            u = u.substring(0, u.length - "/chat/completions".length).trimEnd('/')
        }
        if (u.endsWith("/models", ignoreCase = true)) {
            u = u.substring(0, u.length - "/models".length).trimEnd('/')
        }
        return u
    }

    /** Verifies reachability and API key via `GET /models` (falling back to a tiny chat probe). */
    fun testConnection(baseUrl: String, apiKey: String, modelId: String): ConnectionTestResult {
        val cleanBase = normalizeBaseUrl(baseUrl)
        val cleanKey = apiKey.trim()
        val cleanModel = modelId.trim()
        if (cleanBase.isEmpty() || cleanKey.isEmpty() || cleanModel.isEmpty()) {
            return ConnectionTestResult.Error("API URL, API key, and model ID are required.")
        }
        return runCatching {
            val modelsResp = request(
                url = "$cleanBase/models",
                method = "GET",
                apiKey = cleanKey,
                body = null,
                readTimeoutMs = 30_000,
            )
            if (modelsResp.code in 200..299) {
                val ids = parseModelIds(modelsResp.body)
                if (ids.contains(cleanModel)) {
                    return@runCatching ConnectionTestResult.Ok(exactModelFound = true, modelCount = ids.size)
                }
                val caseMatch = ids.firstOrNull { it.equals(cleanModel, ignoreCase = true) }
                if (caseMatch != null) {
                    return@runCatching ConnectionTestResult.CaseMismatch(caseMatch)
                }
                if (ids.isNotEmpty()) {
                    return@runCatching ConnectionTestResult.Ok(exactModelFound = false, modelCount = ids.size)
                }
                return@runCatching ConnectionTestResult.Ok(exactModelFound = true, modelCount = 0)
            }
            if (modelsResp.code == 404 || modelsResp.code == 405) {
                val probe = JSONObject()
                    .put("model", cleanModel)
                    .put("max_tokens", 8)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
                val chatResp = request(
                    url = "$cleanBase/chat/completions",
                    method = "POST",
                    apiKey = cleanKey,
                    body = probe.toString(),
                    readTimeoutMs = 30_000,
                )
                return@runCatching if (chatResp.code in 200..299) {
                    ConnectionTestResult.Ok(exactModelFound = true, modelCount = 0)
                } else {
                    ConnectionTestResult.Error(extractError(chatResp.code, chatResp.body))
                }
            }
            ConnectionTestResult.Error(extractError(modelsResp.code, modelsResp.body))
        }.getOrElse { err ->
            ConnectionTestResult.Error(err.message ?: err.javaClass.simpleName)
        }
    }

    /** Transcribes a brand-new notebook page PNG into Markdown with LaTeX formulas and crop tags. */
    fun transcribeNewPage(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        pngFile: File,
        pageNumber: Int,
    ): String {
        val cleanBase = normalizeBaseUrl(baseUrl)
        val dataUrl = encodePngDataUrl(pngFile)
        val prompt = buildString {
            appendLine("You are transcribing page $pageNumber of a handwritten/annotated notebook into clean Markdown.")
            appendLine("Rules:")
            appendLine("1. Preserve the original language (e.g. Chinese/English) accurately.")
            appendLine("2. Write ALL mathematical formulas in LaTeX: inline as \$...\$, display equations as \$\$...\$\$ on their own lines.")
            appendLine("3. For drawn figures, diagrams, charts, or inserted images that should be preserved visually, place a crop directive at the exact insertion point in the text using normalized 0..1000 coordinates (left,top,right,bottom):")
            appendLine("   ![concise caption](xnotes-crop:x1,y1,x2,y2)")
            appendLine("4. Ignore page background rulings/dots/grid lines.")
            appendLine("5. Output ONLY the Markdown content for this page. Do not wrap the entire output in code fences and do not add commentary or page markers.")
        }
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUrl)))
        return callChatCompletions(cleanBase, apiKey.trim(), modelId.trim(), content)
    }

    /** Requests a git unified diff updating [existingPageMarkdown] to match the updated [pngFile]. */
    fun diffModifiedPage(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        pngFile: File,
        pageNumber: Int,
        existingPageMarkdown: String,
    ): String {
        val cleanBase = normalizeBaseUrl(baseUrl)
        val dataUrl = encodePngDataUrl(pngFile)
        val prompt = buildString {
            appendLine("Compare the updated image of notebook page $pageNumber with the existing Markdown below.")
            appendLine("Return a standard git unified diff (with --- a/page.md, +++ b/page.md, and @@ hunks) updating ONLY what changed.")
            appendLine("Rules:")
            appendLine("1. Preserve unchanged lines and existing assets/... image links verbatim.")
            appendLine("2. Write mathematical formulas in LaTeX (\$...\$ inline, \$\$...\$\$ display).")
            appendLine("3. For any newly added or changed drawn diagram/figure/image, insert a crop directive at the exact position using normalized 0..1000 coordinates (left,top,right,bottom):")
            appendLine("   ![concise caption](xnotes-crop:x1,y1,x2,y2)")
            appendLine("4. If the existing Markdown already accurately matches the page image, output exactly: NO_CHANGES")
            appendLine("5. Output ONLY the unified diff (or NO_CHANGES), with no explanations.")
            appendLine()
            appendLine("Existing Markdown:")
            append(existingPageMarkdown)
        }
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUrl)))
        return callChatCompletions(cleanBase, apiKey.trim(), modelId.trim(), content)
    }

    private fun callChatCompletions(
        cleanBase: String,
        apiKey: String,
        modelId: String,
        userContent: JSONArray,
    ): String {
        if (cleanBase.isEmpty() || apiKey.isEmpty() || modelId.isEmpty()) {
            throw ApiException("Vision API is not configured. Set URL, API key, and model ID in Preferences.")
        }
        val payload = JSONObject()
            .put("model", modelId)
            .put("temperature", 0.1)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", userContent),
                ),
            )
        val resp = request(
            url = "$cleanBase/chat/completions",
            method = "POST",
            apiKey = apiKey,
            body = payload.toString(),
            readTimeoutMs = READ_TIMEOUT_MS,
        )
        if (resp.code !in 200..299) {
            throw ApiException(extractError(resp.code, resp.body))
        }
        val root = JSONObject(resp.body)
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
            ?: throw ApiException("Vision API returned no choices.")
        val msg = choice.optJSONObject("message")
            ?: throw ApiException("Vision API returned no message.")
        return when (val raw = msg.opt("content")) {
            is String -> raw
            is JSONArray -> buildString {
                for (i in 0 until raw.length()) {
                    val part = raw.optJSONObject(i) ?: continue
                    if (part.optString("type") == "text") append(part.optString("text"))
                }
            }
            else -> throw ApiException("Vision API returned empty content.")
        }
    }

    private fun encodePngDataUrl(pngFile: File): String {
        val bytes = pngFile.readBytes()
        val b64 = Base64.getEncoder().encodeToString(bytes)
        return "data:image/png;base64,$b64"
    }

    private data class HttpResult(val code: Int, val body: String)

    private fun request(
        url: String,
        method: String,
        apiKey: String,
        body: String?,
        readTimeoutMs: Int,
    ): HttpResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            return HttpResult(code, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseModelIds(body: String): List<String> = runCatching {
        val arr = JSONObject(body).optJSONArray("data") ?: return@runCatching emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val id = arr.optJSONObject(i)?.optString("id", "").orEmpty().trim()
                if (id.isNotEmpty()) add(id)
            }
        }
    }.getOrDefault(emptyList())

    private fun extractError(code: Int, body: String): String {
        val parsed = runCatching {
            val obj = JSONObject(body)
            val errObj = obj.optJSONObject("error")
            errObj?.optString("message", "")?.ifEmpty { null }
                ?: obj.optString("message", "").ifEmpty { null }
        }.getOrNull()
        val detail = parsed ?: body.trim().take(240)
        return if (detail.isNotEmpty()) "HTTP $code: $detail" else "HTTP $code"
    }
}
