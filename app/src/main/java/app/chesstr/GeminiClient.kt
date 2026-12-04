package app.chesstr

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object GeminiClient {
    // Sırayla denenir; biri 503/429/404 verirse sıradakine geçilir
    val DEFAULT_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite",
        "gemini-3.6-flash",
        "gemini-3.8-flash",
        "gemini-2.5-flash-lite"
    )

    fun parseModels(s: String?): List<String> {
        val l = (s ?: "").split(",", "\n", ";").map { it.trim() }.filter { it.isNotEmpty() }
        return if (l.isEmpty()) DEFAULT_MODELS else l
    }

    private const val SYSTEM =
        "Sen bir satranç çevirmenisin. Kullanıcı sana Chess.com'daki bir satranç koçunun oyun " +
        "incelemesi sırasında söylediği İngilizce bir cümleyi verecek. Bunu doğal, samimi, " +
        "konuşma diliyle Türkçeye çevir; espri ve deyimleri kelimesi kelimesine değil anlamına " +
        "göre çevir. Satranç terimleri: bishop=fil, knight=at, rook=kale, queen=vezir, king=şah, " +
        "pawn=piyon, to castle=rok atmak, check=şah çekmek, checkmate=mat, fork=çatal, pin=bağlama, " +
        "tempo=tempo, blunder=büyük hata, mistake=hata, book move=kitap hamlesi. Hamle gösterimlerini " +
        "(Nf3, O-O, e4, Bxf7 gibi) ve kare adlarını olduğu gibi bırak. Sadece çeviriyi yaz, " +
        "açıklama, tırnak ya da ek not ekleme."

    class Result(val text: String?, val error: String?, val code: Int)

    fun translate(key: String, model: String, text: String): Result {
        try {
            val m = URLEncoder.encode(model, "UTF-8")
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent")
            val body = JSONObject()
                .put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM)))
                )
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text)))
                    )
                )
            val c = url.openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = 20000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val resp = stream?.bufferedReader()?.use { it.readText() } ?: ""
            c.disconnect()
            if (code !in 200..299) return Result(null, "HTTP $code: " + resp.take(200), code)

            val parts = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (!p.optBoolean("thought", false) && p.has("text")) sb.append(p.getString("text"))
            }
            val out = sb.toString().trim()
            return if (out.isEmpty()) Result(null, "Boş yanıt", code) else Result(out, null, code)
        } catch (e: Exception) {
            return Result(null, e.javaClass.simpleName + ": " + (e.message ?: ""), -1)
        }
    }

    // --- Model zinciri ---
    class ChainResult(val text: String?, val model: String?, val error: String?, val blockMs: Long)

    private val blockedUntil = HashMap<String, Long>()

    @Synchronized private fun isBlocked(m: String): Boolean =
        System.currentTimeMillis() < (blockedUntil[m] ?: 0L)

    @Synchronized private fun block(m: String, ms: Long) {
        blockedUntil[m] = System.currentTimeMillis() + ms
    }

    fun translateChain(key: String, models: List<String>, text: String, respectBlocks: Boolean): ChainResult {
        var lastErr: String? = null
        for (m in models) {
            if (respectBlocks && isBlocked(m)) continue
            val r = translate(key, m, text)
            if (r.text != null) return ChainResult(r.text, m, null, 0L)
            lastErr = m + " -> " + r.error
            val keyProblem = r.code == 401 || r.code == 403 ||
                (r.code == 400 && (r.error ?: "").contains("API key", ignoreCase = true))
            if (keyProblem) return ChainResult(null, null, lastErr, 600_000L)
            if (r.code == -1) return ChainResult(null, null, lastErr, 30_000L) // ağ yok
            when (r.code) {
                429 -> block(m, 300_000L)
                404, 400 -> block(m, 3_600_000L)
                else -> block(m, 60_000L)
            }
        }
        return ChainResult(null, null, lastErr ?: "Tüm modeller meşgul", 0L)
    }
}
