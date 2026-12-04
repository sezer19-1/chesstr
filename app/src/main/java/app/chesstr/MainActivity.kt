package app.chesstr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        root.addView(TextView(this).apply {
            textSize = 15f
            text = "1. Aşağıdaki düğmeyle Erişilebilirlik ayarlarını aç.\n" +
                "2. \"Chess Çeviri\" hizmetini aç.\n" +
                "3. Chess.com'da oyun incelemesine gir; İngilizce koç yorumunun üstünde Türkçesi görünür.\n\n" +
                "Android 13+ cihazlarda hizmet gri ise: Uygulama bilgisi → ⋮ → Kısıtlı ayarlara izin ver."
        }, ViewGroup.LayoutParams(match, wrap))

        root.addView(Button(this).apply {
            text = "Erişilebilirlik ayarlarını aç"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })

        root.addView(TextView(this).apply {
            textSize = 15f
            setPadding(0, pad, 0, 0)
            text = "Daha iyi çeviri (isteğe bağlı): Google AI Studio'dan ücretsiz Gemini anahtarı al ve buraya yapıştır. " +
                "Gemini çevirilerinin sonunda ✦ görünür. Boş bırakırsan Google Çeviri kullanılır."
        }, ViewGroup.LayoutParams(match, wrap))

        val keyBox = EditText(this).apply {
            hint = "Gemini API anahtarı"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("key", ""))
        }
        root.addView(keyBox, ViewGroup.LayoutParams(match, wrap))

        val modelBox = EditText(this).apply {
            hint = "Modeller (virgülle ayır, soldan sağa denenir)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setText(prefs.getString("models", null) ?: GeminiClient.DEFAULT_MODELS.joinToString(", "))
        }
        root.addView(modelBox, ViewGroup.LayoutParams(match, wrap))

        val status = TextView(this).apply { textSize = 14f; setPadding(0, pad / 2, 0, 0) }

        root.addView(Button(this).apply {
            text = "Kaydet"
            setOnClickListener {
                prefs.edit()
                    .putString("key", keyBox.text.toString().trim())
                    .putString("models", modelBox.text.toString().trim())
                    .apply()
                Toast.makeText(this@MainActivity, "Kaydedildi", Toast.LENGTH_SHORT).show()
            }
        })

        root.addView(Button(this).apply {
            text = "Varsayılan model listesi"
            setOnClickListener {
                modelBox.setText(GeminiClient.DEFAULT_MODELS.joinToString(", "))
            }
        })

        root.addView(Button(this).apply {
            text = "Test et"
            setOnClickListener {
                val key = keyBox.text.toString().trim()
                val models = GeminiClient.parseModels(modelBox.text.toString())
                if (key.isEmpty()) {
                    status.text = "Anahtar boş."
                    return@setOnClickListener
                }
                status.text = "Deneniyor..."
                Thread {
                    val r = GeminiClient.translateChain(
                        key, models,
                        "Hold up, your opponent's bishop is supporting the center! This is getting spicy.",
                        false
                    )
                    runOnUiThread {
                        status.text = if (r.text != null)
                            "Çalışıyor (" + r.model + "):\n" + r.text + " ✦"
                        else "Hata: " + r.error
                    }
                }.start()
            }
        })

        root.addView(status, ViewGroup.LayoutParams(match, wrap))
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
