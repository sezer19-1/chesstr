package app.chesstr

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class ChessTrService : AccessibilityService() {

    // Görünümü buradan ayarla
    private val bgColor = 0xFF2B2B2B.toInt()
    private val textColor = 0xFFFFFFFF.toInt()
    private val textSp = 15f
    private val debounceMs = 350L

    private val targetPkg = "com.chess"
    private val stopWords = setOf(
        "the", "you", "your", "is", "are", "to", "a", "an", "of", "and", "that", "it", "in",
        "this", "for", "on", "with", "be", "can", "have", "what", "but", "so", "not", "i",
        "its", "it's", "you're", "huh", "alright", "if", "my", "me", "we", "at", "as", "was"
    )

    // Çeviriden önce uygulanan değişimler. Türkçe kelime koymak yerine, Google'ın doğru
    // Türkçeye çevirdiği İngilizce karşılıklar kullanılır (ek ve çekim bozulmasın diye).
    // Deyimler önce, satranç taşları sonra; çoğul olanlar tekilden önce.
    private val glossary = listOf(
        "hold up" to "wait a moment",
        "getting spicy" to "getting exciting",
        "spicy" to "exciting",
        "alright" to "okay",
        "huh" to "right",
        "bishops" to "elephants", "bishop" to "elephant",
        "rooks" to "castles", "rook" to "castle",
        "knights" to "horses", "knight" to "horse",
        "queens" to "viziers", "queen" to "vizier",
        "kings" to "shahs", "king" to "shah"
    )
    // Çeviriden sonra düzeltilen tipik hatalar
    private val postFix = listOf(
        "şato" to "kale", "Şato" to "Kale",
        "şövalye" to "at", "Şövalye" to "At"
    )

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private var overlay: TextView? = null
    private var shown = false
    private var translator: Translator? = null
    private var modelReady = false
    private var onlineBlockedUntil = 0L
    private var geminiBlockedUntil = 0L
    private val cache = HashMap<String, String>()
    private val pending = HashSet<String>()
    private val scan = Runnable { doScan() }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        // Yedek: çevrimdışı model
        val opts = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.TURKISH)
            .build()
        val t = Translation.getClient(opts)
        translator = t
        t.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener { modelReady = true }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Kendi overlay'imizin olaylarını yok say (sonsuz döngüyü önler)
        if (event?.packageName == packageName) return
        scheduleScan()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(scan)
        hide()
        io.shutdown()
        translator?.close()
        super.onDestroy()
    }

    private fun scheduleScan() {
        handler.removeCallbacks(scan)
        handler.postDelayed(scan, debounceMs)
    }

    private fun doScan() {
        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != targetPkg) {
            hide(); return
        }
        val node = findEnglish(root)
        if (node == null) {
            hide(); return
        }
        val text = node.text.toString()
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val tr = cache[text]
        if (tr != null) show(tr, bounds) else translate(text)
    }

    private fun translate(text: String) {
        if (!pending.add(text)) return
        io.execute {
            val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
            val key = (prefs.getString("key", "") ?: "").trim()
            val model = (prefs.getString("model", "") ?: "").trim().ifEmpty { GeminiClient.DEFAULT_MODEL }

            // 1) Gemini (anahtar varsa)
            if (key.isNotEmpty() && System.currentTimeMillis() >= geminiBlockedUntil) {
                val r = GeminiClient.translate(key, model, text)
                if (r.text != null) {
                    finish(text, r.text, false); return@execute
                }
                // Kota (429) ise 5 dk, diğer hatalarda 1 dk bekle
                geminiBlockedUntil = System.currentTimeMillis() + (if (r.code == 429) 300_000L else 60_000L)
            }

            // 2) Google Çeviri (anahtarsız)
            val prepared = applyGlossary(text)
            val online = if (System.currentTimeMillis() >= onlineBlockedUntil) googleTranslate(prepared) else null
            if (online != null) {
                finish(text, online, true)
            } else {
                onlineBlockedUntil = System.currentTimeMillis() + 60_000
                // 3) Çevrimdışı model
                handler.post { offlineTranslate(text, prepared) }
            }
        }
    }

    private fun offlineTranslate(original: String, prepared: String) {
        val t = translator
        if (t == null || !modelReady) {
            pending.remove(original); return
        }
        t.translate(prepared)
            .addOnSuccessListener { out -> finish(original, out, true) }
            .addOnFailureListener { pending.remove(original) }
    }

    private fun finish(original: String, translated: String, fix: Boolean) {
        var out = translated
        if (fix) for ((a, b) in postFix) out = out.replace(a, b)
        handler.post {
            cache[original] = out
            pending.remove(original)
            scheduleScan()
        }
    }

    private fun applyGlossary(s: String): String {
        var out = s
        for ((en, tr) in glossary) {
            out = Regex("\\b$en\\b", RegexOption.IGNORE_CASE).replace(out) { m ->
                if (m.value[0].isUpperCase()) tr.replaceFirstChar { it.uppercase() } else tr
            }
        }
        return out
    }

    private fun googleTranslate(text: String): String? {
        return try {
            val q = URLEncoder.encode(text, "UTF-8")
            val url = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=tr&dt=t&q=$q")
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 7000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (c.responseCode != 200) {
                c.disconnect()
                null
            } else {
                val body = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                val arr = JSONArray(body).getJSONArray(0)
                val sb = StringBuilder()
                for (i in 0 until arr.length()) sb.append(arr.getJSONArray(i).getString(0))
                val r = sb.toString()
                if (r.isBlank()) null else r
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun len(n: AccessibilityNodeInfo): Int = n.text?.length ?: 0

    private fun findEnglish(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        var best: AccessibilityNodeInfo? = null
        val t = node.text?.toString()
        if (t != null && looksEnglish(t)) best = node
        for (i in 0 until node.childCount) {
            val c = findEnglish(node.getChild(i))
            if (c != null && (best == null || len(c) > len(best))) best = c
        }
        return best
    }

    private fun looksEnglish(s: String): Boolean {
        if (s.length < 20) return false
        if (s.any { it in "çğıöşüÇĞİÖŞÜ" }) return false
        val words = s.lowercase().replace('’', '\'')
            .split(Regex("[^a-z']+")).filter { it.isNotEmpty() }
        if (words.size < 4) return false
        return words.count { it in stopWords } >= 2
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun show(text: String, r: Rect) {
        val tv = overlay ?: TextView(this).apply {
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(8).toFloat()
            }
        }.also { overlay = it }
        tv.text = text
        tv.minHeight = r.height()
        val lp = WindowManager.LayoutParams(
            r.width(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = r.left
            y = r.top
        }
        if (shown) wm.updateViewLayout(tv, lp) else { wm.addView(tv, lp); shown = true }
    }

    private fun hide() {
        val tv = overlay ?: return
        if (shown) {
            try { wm.removeView(tv) } catch (_: Exception) {}
            shown = false
        }
    }
}
