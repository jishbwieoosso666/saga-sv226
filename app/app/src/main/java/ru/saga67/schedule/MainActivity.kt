package ru.saga67.schedule

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(32, 48, 32, 32)
        }

        val status = TextView(this).apply {
            text = "Загружаю расписание СВ-2-26..."
            textSize = 18f
            setTextColor(Color.BLACK)
        }
        root.addView(status)

        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 24, 0, 0)
        }
        root.addView(list)

        setContentView(ScrollView(this).apply { addView(root) })

        thread {
            try {
                val url = "https://" + "saga67.ru" + "/studentu/raspisanie-zanyatiy/"
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                val html = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()

                val regex = Regex("""<a\s+[^>]*href=["']([^"']+\.pdf)["'][^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
                val items = ArrayList<Pair<String, String>>()
                for (m in regex.findAll(html)) {
                    val href = m.groupValues[1].trim()
                    val title = m.groupValues[2].replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                    if (title.contains("Расписание занятий на", ignoreCase = true)) {
                        val full = if (href.startsWith("http")) href else "https://" + "saga67.ru" + href
                        items.add(title to full)
                    }
                }

                runOnUiThread {
                    if (items.isEmpty()) {
                        status.text = "Ссылки на PDF не найдены"
                    } else {
                        status.text = "Расписание САГА (СВ-2-26):"
                        for ((title, link) in items) {
                            val btn = Button(this).apply {
                                text = title.replace("2026-2027 учебного года", "").trim()
                                setOnClickListener {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                                }
                            }
                            list.addView(btn)
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Ошибка сети: ${e.message}"
                }
            }
        }
    }
}
