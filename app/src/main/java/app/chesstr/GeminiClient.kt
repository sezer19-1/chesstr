package app.chesstr

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object GeminiClient {
    const val DEFAULT_MODEL = "gemini-flash-latest"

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
}
