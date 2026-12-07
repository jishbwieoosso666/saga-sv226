package ru.saga67.schedule

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.widget.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val pageUrl = "https://" + "saga67.ru" + "/studentu/raspisanie-zanyatiy/"
    private val defaultGroup = "СВ-2-26"

    private var buttonsContainer: LinearLayout? = null
    private var pagesContainer: LinearLayout? = null
    private var scheduleTextView: TextView? = null
    private var statusText: TextView? = null
    private var groupBtn: Button? = null
    private var modeBtn: Button? = null

    private var zoomFactor = 1.0f
    private val pageBitmaps = ArrayList<Bitmap>()
    private var showFullPdf = false
    private var currentPdfFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.WHITE)
                setPadding(24, 24, 24, 24)
            }

            val topBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            groupBtn = Button(this).apply {
                text = getSavedGroup()
                setOnClickListener { askGroupDialog() }
            }

            val refreshBtn = Button(this).apply {
                text = "Обновить"
                setOnClickListener { loadScheduleLinks() }
            }

            val bellsBtn = Button(this).apply {
                text = "Звонки"
                setOnClickListener { showBellsDialog() }
            }

            topBar.addView(groupBtn)
            topBar.addView(refreshBtn)
            topBar.addView(bellsBtn)
            root.addView(topBar)

            val secondBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 8, 0, 8)
            }

            statusText = TextView(this).apply {
                text = "Загрузка..."
                textSize = 14f
                setTextColor(Color.DKGRAY)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            modeBtn = Button(this).apply {
                text = "Весь PDF"
                textSize = 12f
                setOnClickListener {
                    showFullPdf = !showFullPdf
                    text = if (showFullPdf) "Только ${getSavedGroup()}" else "Весь PDF"
                    currentPdfFile?.let { displaySchedule(it) }
                }
            }

            secondBar.addView(statusText)
            secondBar.addView(modeBtn)
            root.addView(secondBar)

            buttonsContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 4, 0, 12)
            }
            root.addView(buttonsContainer)

            val vScroll = ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
            }
            val hScroll = HorizontalScrollView(this)

            pagesContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }

            scheduleTextView = TextView(this).apply {
                textSize = 16f
                setLineSpacing(10f, 1.15f)
                setPadding(24, 24, 24, 24)
                setBackgroundColor(Color.parseColor("#F5F7FA"))
                setTextColor(Color.BLACK)
            }

            val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (showFullPdf) {
                        zoomFactor = (zoomFactor * detector.scaleFactor).coerceIn(1.0f, 3.5f)
                        updatePageSizes()
                    }
                    return true
                }
            })

            vScroll.setOnTouchListener { _, event ->
                scaleDetector.onTouchEvent(event)
                false
            }

            hScroll.addView(pagesContainer)
            vScroll.addView(hScroll)
            root.addView(vScroll)
            setContentView(root)

            val cachedPdf = File(cacheDir, "last_schedule.pdf")
            if (cachedPdf.exists()) {
                currentPdfFile = cachedPdf
                displaySchedule(cachedPdf)
            }
            loadScheduleLinks()
        } catch (t: Throwable) {
            val tv = TextView(this).apply {
                text = "Ошибка: ${t.message}\n\n${t.stackTraceToString()}"
                setTextColor(Color.RED)
                setPadding(24, 24, 24, 24)
            }
            setContentView(ScrollView(this).apply { addView(tv) })
        }
    }

    private fun getSavedGroup(): String {
        return getSharedPreferences("saga_prefs", Context.MODE_PRIVATE)
            .getString("group_name", defaultGroup) ?: defaultGroup
    }

    private fun saveGroup(name: String) {
        val clean = name.trim().uppercase().ifEmpty { defaultGroup }
        getSharedPreferences("saga_prefs", Context.MODE_PRIVATE)
            .edit().putString("group_name", clean).apply()
        groupBtn?.text = clean
        currentPdfFile?.let { displaySchedule(it) }
    }

    private fun askGroupDialog() {
        val input = EditText(this).apply {
            setText(getSavedGroup())
            setSingleLine()
        }

        AlertDialog.Builder(this)
            .setTitle("Сменить группу")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ -> saveGroup(input.text.toString()) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun loadScheduleLinks() {
        statusText?.text = "Проверяю сайт САГА..."
        thread {
            try {
                val conn = URL(pageUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                val html = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()

                val regex = Regex("""<a\s+[^>]*href=["']([^"']+\.pdf)["'][^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
                val links = ArrayList<Pair<String, String>>()

                for (match in regex.findAll(html)) {
                    val rawHref = match.groupValues[1].trim()
                    val cleanTitle = match.groupValues[2]
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()

                    if (cleanTitle.contains("Расписание занятий на", ignoreCase = true)) {
                        val fullUrl = if (rawHref.startsWith("http")) rawHref else "https://" + "saga67.ru" + rawHref
                        links.add(cleanTitle to fullUrl)
                    }
                }

                runOnUiThread {
                    buttonsContainer?.removeAllViews()
                    if (links.isEmpty()) {
                        statusText?.text = "Новых файлов не найдено"
                    } else {
                        statusText?.text = "Дней на сайте: ${links.size}"
                        links.forEachIndexed { index, (title, url) ->
                            val btn = Button(this).apply {
                                text = title.replace("2026-2027 учебного года", "").trim()
                                textSize = 13f
                                setOnClickListener { downloadAndOpenPdf(url, title) }
                            }
                            buttonsContainer?.addView(btn)
                            if (index == 0) {
                                downloadAndOpenPdf(url, title)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText?.text = "Нет сети: ${e.message}"
                }
            }
        }
    }

    private fun downloadAndOpenPdf(pdfUrl: String, title: String) {
        statusText?.text = "Скачиваю PDF..."
        thread {
            try {
                val conn = URL(pdfUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                val bytes = conn.inputStream.readBytes()
                val file = File(cacheDir, "last_schedule.pdf")
                file.writeBytes(bytes)
                currentPdfFile = file

                runOnUiThread {
                    statusText?.text = title.replace("2026-2027 учебного года", "").trim()
                    displaySchedule(file)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText?.text = "Ошибка загрузки: ${e.message}"
                }
            }
        }
    }

    private fun displaySchedule(file: File) {
        if (showFullPdf) {
            renderPdfPages(file)
            return
        }
        val group = getSavedGroup()
showTextResult("Открываю расписание для $group...\n\n(Если таблица не распознается автоматически, нажми кнопку «Весь PDF» справа вверху)")
thread {
val extracted = extractGroupTextSimple(file, group)
runOnUiThread {
if (extracted != null) {
showTextResult(extracted)
} else {
showFullPdf = true
modeBtn?.text = "Только $group"
renderPdfPages(file)
}
}
}
}
private fun showTextResult(text: String) {
val container = pagesContainer ?: return
val tv = scheduleTextView ?: return
container.removeAllViews()
pageBitmaps.forEach { it.recycle() }
pageBitmaps.clear()
val width = resources.displayMetrics.widthPixels - 48
tv.layoutParams = LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT)
tv.text = text
container.addView(tv)
}
private fun extractGroupTextSimple(file: File, targetGroup: String): String? {
return try {
val data = file.readBytes()
val rawStr = String(data, Charsets.ISO_8859_1)
val streamRegex = Regex("""stream\r?\n(.*?)\r?\nendstream""", RegexOption.DOT_MATCHES_ALL)
val allText = StringBuilder()
for (m in streamRegex.findAll(rawStr)) {
val compressed = m.groupValues[1].toByteArray(Charsets.ISO_8859_1)
val inflated = tryInflate(compressed) ?: continue
val content = String(inflated, Charsets.UTF_8)
val tjMatches = Regex("""\(([^()]+)\)\s*Tj""").findAll(content)
for (tj in tjMatches) {
allText.append(tj.groupValues[1]).append(" ")
}
}
val full = allText.toString()
if (!full.contains(targetGroup, ignoreCase = true)) return null
val idx = full.indexOf(targetGroup, ignoreCase = true)
val snippet = full.substring(idx, minOf(full.length, idx + 600))
"ГРУППА: $targetGroup\n────────────────────\n\n$snippet\n\n(Нажми «Весь PDF» для полной таблицы)"
} catch (_: Exception) {
null
}
}
private fun tryInflate(bytes: ByteArray): ByteArray? {
return try {
val inflater = Inflater()
inflater.setInput(bytes)
val out = ByteArrayOutputStream()
val buf = ByteArray(4096)
while (!inflater.finished()) {
val count = inflater.inflate(buf)
if (count == 0) break
out.write(buf, 0, count)
}
inflater.end()
out.toByteArray()
} catch (_: Exception) {
null
}
}
private fun renderPdfPages(file: File) {
val container = pagesContainer ?: return
container.removeAllViews()
pageBitmaps.forEach { it.recycle() }
pageBitmaps.clear()
zoomFactor = 1.0f
try {
val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
val renderer = PdfRenderer(pfd)
val screenWidth = resources.displayMetrics.widthPixels - 48
for (i in 0 until renderer.pageCount) {
val page = renderer.openPage(i)
val renderWidth = screenWidth * 2
val renderHeight = (renderWidth.toFloat() / page.width * page.height).toInt()
val bitmap = Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888)
bitmap.eraseColor(Color.WHITE)
page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
page.close()
pageBitmaps.add(bitmap)
val imageView = ImageView(this).apply {
setImageBitmap(bitmap)
scaleType = ImageView.ScaleType.FIT_XY
val displayH = (screenWidth.toFloat() / bitmap.width * bitmap.height).toInt()
layoutParams = LinearLayout.LayoutParams(screenWidth, displayH).apply {
bottomMargin = 20
}
}
container.addView(imageView)
}
renderer.close()
pfd.close()
} catch (e: Exception) {
showTextResult("Не удалось открыть PDF: ${e.message}")
}
}
private fun updatePageSizes() {
val container = pagesContainer ?: return
val baseWidth = resources.displayMetrics.widthPixels - 48
val newWidth = (baseWidth * zoomFactor).toInt()
for (i in 0 until container.childCount) {
val view = container.getChildAt(i) as? ImageView ?: continue
val bmp = pageBitmaps.getOrNull(i) ?: continue
val newHeight = (newWidth.toFloat() / bmp.width * bmp.height).toInt()
view.layoutParams = LinearLayout.LayoutParams(newWidth, newHeight).apply {
bottomMargin = 20
}
}
}
private fun showBellsDialog() {
val text = """
ПОНЕДЕЛЬНИК (Смена 1 / Смена 2):
1 пара: 8:30–9:40 / 14:30–15:40
Флаг и Разговоры о важном: 9:45–10:30
2 пара: 10:35–11:45 / 15:45–16:55
3 пара: 12:00–13:10 / 17:05–18:15
4 пара: 13:15–14:25 / 18:20–19:30
ВТОРНИК – ПЯТНИЦА (Смена 1 / Смена 2):
1 пара: 8:30–9:40 / 14:00–15:10
2 пара: 9:45–10:55 / 15:15–16:25
3 пара: 11:00–12:10 / 16:35–17:45
4 пара: 12:40–13:50 / 17:50–19:00
СУББОТА:
1 пара: 8:30–9:40 (спуск флага 15 мин)
2 пара: 9:55–11:05
3 пара: 11:15–12:25
4 пара: 12:35–13:45
""".trimIndent()
AlertDialog.Builder(this)
.setTitle("Расписание звонков")
.setMessage(text)
.setPositiveButton("Закрыть", null)
.show()
}
}
