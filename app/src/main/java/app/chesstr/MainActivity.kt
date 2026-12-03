package app.chesstr

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(TextView(this).apply {
            textSize = 16f
            text = "1. Aşağıdaki düğmeyle Erişilebilirlik ayarlarını aç.\n" +
                "2. \"Chess Çeviri\" hizmetini aç.\n" +
                "3. İlk açılışta çeviri modeli indirilir (internet gerekir, ~30 MB).\n" +
                "4. Chess.com'da oyun incelemesine gir; İngilizce koç yorumunun üstünde Türkçesi görünür.\n\n" +
                "Android 13+ cihazlarda hizmet gri ise: Uygulama bilgisi → ⋮ → \"Kısıtlı ayarlara izin ver\"."
        }, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(Button(this).apply {
            text = "Erişilebilirlik ayarlarını aç"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        setContentView(root)
    }
}
