package ru.saga67.schedule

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
import androidx.appcompat.app.AppCompatActivity
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private val pageUrl = "https://saga67.ru" + "/studentu/raspisanie-zanyatiy/"
    private val defaultGroup = "СВ-2-26"

    private lateinit var buttonsContainer: LinearLayout
    private lateinit var pagesContainer: LinearLayout
    private lateinit var scheduleTextView: TextView
    private lateinit var statusText: TextView
    private lateinit var groupBtn: Button
    private lateinit var modeBtn: Button

    private var zoomFactor = 1.0f
    private val pageBitmaps = mutableListOf<Bitmap>()
    private var showFullPdf = false
    private var currentPdfFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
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
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        modeBtn = Button(this).apply {
            text = "Весь PDF"
            textSize = 12f
            setOnClickListener {
                showFullPdf = !showFullPdf
                text = if (showFullPdf) "Только $defaultGroup" else "Весь PDF"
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
    }

    private fun getSavedGroup(): String {
        return getSharedPreferences("saga_prefs", Context.MODE_PRIVATE)
            .getString("group_name", defaultGroup) ?: defaultGroup
    }

    private fun saveGroup(name: String) {
        val clean = name.trim().uppercase().ifEmpty { defaultGroup }
        getSharedPreferences("saga_prefs", Context.MODE_PRIVATE)
            .edit().putString("group_name", clean).apply()
        groupBtn.text = clean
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
        statusText.text = "Проверяю сайт САГА..."
        thread {
            try {
                val conn = URL(pageUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                val html = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()

                val regex = Regex("""<a\s+[^>]*href=["']([^"']+\.pdf)["'][^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
                val links = mutableListOf<Pair<String, String>>()

                for (match in regex.findAll(html)) {
                    val rawHref = match.groupValues.trim()
                    val cleanTitle = match.groupValues
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()

                    if (cleanTitle.contains("Расписание занятий на", ignoreCase = true)) {
                        val fullUrl = if (rawHref.startsWith("http")) rawHref else "https://saga67.ru$rawHref"
                        links.add(cleanTitle to fullUrl)
                    }
                }

                runOnUiThread {
                    buttonsContainer.removeAllViews()
                    if (links.isEmpty()) {
                        statusText.text = "Новых файлов не найдено"
                    } else {
                        statusText.text = "Дней на сайте: ${links.size}"
                        links.forEachIndexed { index, (title, url) ->
                            val btn = Button(this).apply {
                                text = title.replace("2026-2027 учебного года", "").trim()
                                textSize = 13f
                                setOnClickListener { downloadAndOpenPdf(url, title) }
                            }
                            buttonsContainer.addView(btn)
                            if (index == 0) {
                                downloadAndOpenPdf(url, title)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Нет сети (открыта копия)"
                }
            }
        }
    }

    private fun downloadAndOpenPdf(pdfUrl: String, title: String) {
        statusText.text = "Скачиваю PDF..."
        thread {
            try {
                val conn = URL(pdfUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                val bytes = conn.inputStream.readBytes()
                val file = File(cacheDir, "last_schedule.pdf")
                file.writeBytes(bytes)
                currentPdfFile = file

                runOnUiThread {
                    statusText.text = title.replace("2026-2027 учебного года", "").trim()
                    displaySchedule(file)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Ошибка загрузки файла"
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
        showTextResult("Ищу колонку $group...")
        thread {
            val extracted = extractColumnSchedule(file, group)
            runOnUiThread {
                showTextResult(extracted)
            }
        }
    }

    private fun showTextResult(text: String) {
        pagesContainer.removeAllViews()
        pageBitmaps.forEach { it.recycle() }
        pageBitmaps.clear()

        val width = resources.displayMetrics.widthPixels - 48
        scheduleTextView.layoutParams = LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT)
        scheduleTextView.text = text
        pagesContainer.addView(scheduleTextView)
    }

    private data class WordBox(val text: String, val x: Float, val y: Float, val width: Float)
        private fun extractColumnSchedule(file: File, targetGroup: String): String {
        return try {
            val doc = PDDocument.load(file)
            val totalPages = doc.numberOfPages
            val groupRegex = Regex("""^[А-ЯЁA-Z]{1,4}-\d{1,2}-\d{2}$""")

            for (pageIndex in 1..totalPages) {
                val words = mutableListOf<WordBox>()
                val stripper = object : PDFTextStripper() {
                    override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                        if (textPositions.isEmpty()) return
                        var curWord = StringBuilder()
                        var startX = 0f
                        var curY = 0f
                        var endX = 0f

                        for (pos in textPositions) {
                            val ch = pos.unicode
                            if (ch.isBlank()) {
                                if (curWord.isNotEmpty()) {
                                    words.add(WordBox(curWord.toString(), startX, curY, endX - startX))
                                    curWord = StringBuilder()
                                }
                            } else {
                                if (curWord.isEmpty()) {
                                    startX = pos.xDirAdj
                                    curY = pos.yDirAdj
                                }
                                curWord.append(ch)
                                endX = pos.xDirAdj + pos.widthDirAdj
                            }
                        }
                        if (curWord.isNotEmpty()) {
                            words.add(WordBox(curWord.toString(), startX, curY, endX - startX))
                        }
                    }
                }
                stripper.startPage = pageIndex
                stripper.endPage = pageIndex
                stripper.getText(doc)

                val targetBox = words.find { it.text.uppercase() == targetGroup } ?: continue

                val headerGroups = words.filter {
                    groupRegex.matches(it.text.uppercase()) && abs(it.y - targetBox.y) < 15f
                }.sortedBy { it.x }

                val idx = headerGroups.indexOfFirst { it.text.uppercase() == targetGroup }

                val leftBound = if (idx > 0) {
                    val prev = headerGroups[idx - 1]
                    (prev.x + prev.width + targetBox.x) / 2f
                } else {
                    targetBox.x - 45f
                }

                val rightBound = if (idx >= 0 && idx < headerGroups.size - 1) {
                    val next = headerGroups[idx + 1]
                    (targetBox.x + targetBox.width + next.x) / 2f
                } else {
                    targetBox.x + targetBox.width + 65f
                }

                val columnWords = words.filter { w ->
                    val wCenter = w.x + w.width / 2f
                    w.y > targetBox.y + 5f && wCenter in leftBound..rightBound
                }.sortedWith(compareBy({ (it.y / 6f).toInt() }, { it.x }))

                val timeWords = words.filter { w ->
                    w.y > targetBox.y + 5f && w.x < 130f
                }.sortedWith(compareBy({ (it.y / 6f).toInt() }, { it.x }))

                val placeWords = words.filter { w ->
                    w.y < targetBox.y && w.y > targetBox.y - 60f
                }.sortedWith(compareBy({ (it.y / 6f).toInt() }, { it.x }))

                doc.close()

                val sb = StringBuilder()
                sb.append("ГРУППА: $targetGroup\n")

                val placeText = placeWords.joinToString(" ") { it.text }
                val placeMatch = Regex("""Место проведения[^:]*:\s*([^\n]+?)(?=\s*Пара|$)""").find(placeText)
                if (placeMatch != null) {
                    sb.append(placeMatch.groupValues[1].trim()).append("\n")
                }
                sb.append("────────────────────\n\n")

                val groupedLines = mutableListOf<Pair<Float, String>>()
                var currentLineY = -1f
                var currentLineWords = mutableListOf<WordBox>()

                for (w in columnWords) {
                    if (currentLineY < 0 || abs(w.y - currentLineY) <= 6f) {
                        if (currentLineY < 0) currentLineY = w.y
                        currentLineWords.add(w)
                    } else {
                        val lineStr = currentLineWords.sortedBy { it.x }.joinToString(" ") { it.text }
                        groupedLines.add(currentLineY to lineStr)
                        currentLineY = w.y
                        currentLineWords = mutableListOf(w)
                    }
                }
                if (currentLineWords.isNotEmpty()) {
                    val lineStr = currentLineWords.sortedBy { it.x }.joinToString(" ") { it.text }
                    groupedLines.add(currentLineY to lineStr)
                }

                val paraMarkers = mutableListOf<Pair<Float, String>>()
                for (i in timeWords.indices) {
                    val w = timeWords[i]
                    if (w.text in listOf("1", "2", "3", "4") && i + 1 < timeWords.size && timeWords[i + 1].text.lowercase().startsWith("пар")) {
                        val timeStr = timeWords.filter { abs(it.y - w.y) < 18f && it.text.contains(Regex("""\d+[.:]\d+""")) }
                            .joinToString(" ") { it.text }
                        val label = if (timeStr.isNotEmpty()) "${w.text} пара ($timeStr)" else "${w.text} пара"
                        paraMarkers.add(w.y to label)
                    }
                }

                if (groupedLines.isEmpty()) {
                    sb.append("В колонке $targetGroup на этот день занятий не указано.")
                } else if (paraMarkers.isNotEmpty()) {
                    for (pIdx in paraMarkers.indices) {
                        val (startY, label) = paraMarkers[pIdx]
                        val endY = if (pIdx + 1 < paraMarkers.size) paraMarkers[pIdx + 1].first - 10f else Float.MAX_VALUE

                        val linesInPara = groupedLines.filter { (ly, txt) ->
                            ly >= startY - 12f && ly < endY &&
                                !txt.uppercase().contains("ДИРЕКТОР") &&
                                !txt.uppercase().contains("СОСТАВИЛ")
                        }.map { it.second }

                        sb.append("▪ $label\n")
                        if (linesInPara.isEmpty()) {
                            sb.append("   — нет пары —\n\n")
                        } else {
                            sb.append("   ").append(linesInPara.joinToString(" ")).append("\n\n")
                        }
                    }
                } else {
                    for ((_, txt) in groupedLines) {
                        if (!txt.uppercase().contains("ДИРЕКТОР") && !txt.uppercase().contains("СОСТАВИЛ")) {
                            sb.append(txt).append("\n\n")
                        }
                    }
                }

                return sb.toString().trim()
            }

            doc.close()
            "Группа $targetGroup не найдена в этом PDF.\n\nВозможно, у вас практика или выходной. Нажми «Весь PDF», чтобы проверить файл целиком."
        } catch (e: Exception) {
            "Ошибка чтения таблицы: ${e.message}\n\nНажми «Весь PDF» для обычного просмотра."
        }
    }

    private fun renderPdfPages(file: File) {
        pagesContainer.removeAllViews()
        pageBitmaps.forEach { it.recycle() }
        pageBitmaps.clear()
        zoomFactor = 1.0f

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
            pagesContainer.addView(imageView)
        }
        renderer.close()
        pfd.close()
    }

    private fun updatePageSizes() {
        val baseWidth = resources.displayMetrics.widthPixels - 48
        val newWidth = (baseWidth * zoomFactor).toInt()
        for (i in 0 until pagesContainer.childCount) {
            val view = pagesContainer.getChildAt(i) as? ImageView ?: continue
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
