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

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var overlay: TextView? = null
    private var shown = false
    private var translator: Translator? = null
    private var ready = false
    private val cache = HashMap<String, String>()
    private val pending = HashSet<String>()
    private val scan = Runnable { doScan() }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val opts = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.TURKISH)
            .build()
        val t = Translation.getClient(opts)
        translator = t
        t.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener { ready = true; scheduleScan() }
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
        if (tr != null) show(tr, bounds) else if (ready) translate(text)
    }

    private fun translate(text: String) {
        if (!pending.add(text)) return
        translator?.translate(text)
            ?.addOnSuccessListener { out ->
                cache[text] = out
                pending.remove(text)
                scheduleScan()
            }
            ?.addOnFailureListener { pending.remove(text) }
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
