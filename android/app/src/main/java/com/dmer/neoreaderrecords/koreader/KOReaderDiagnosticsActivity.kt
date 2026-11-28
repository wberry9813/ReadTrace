package com.dmer.neoreaderrecords.koreader

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.dmer.neoreaderrecords.AutoRefreshLog
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors

/** 独立人工诊断入口；不注册监听、不更改壁纸来源、不启动刷新任务。 */
class KOReaderDiagnosticsActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var output: TextView
    private lateinit var readButton: Button
    private var lastResult = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "KOReader读取诊断"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
            setBackgroundColor(Color.WHITE)
        }
        fun label(text: String, size: Float = 16f) = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(Color.BLACK)
            setPadding(0, dp(8), 0, dp(8)); root.addView(this)
        }
        root.addView(Button(this).apply { text = "返回壁纸设置"; setOnClickListener { finish() } })
        label("KOReader 只读诊断（实验）", 24f)
        label("此入口仅诊断统计库，不生成壁纸或写入阅读记录；壁纸请在设置中选择KOReader来源后手动生成。需要App有该文件的读取权限；暂不支持SAF目录。发现非空WAL/事务日志会停止，请正常退出KOReader落盘后再试。")
        val prefs = getSharedPreferences("koreader_diagnostics", Context.MODE_PRIVATE)
        fun field(hint: String, value: String) = EditText(this).apply {
            this.hint = hint; setText(value); textSize = 16f; setTextColor(Color.BLACK)
            setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT
            root.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        label("统计库文件路径")
        val path = field("statistics.sqlite3完整路径", prefs.getString("path", KOReaderStatisticsReader.DEFAULT_PATH).orEmpty())
        label("日期范围（两项都留空读取全部历史；结束日期包含当天）")
        val start = field("开始日期 YYYY-MM-DD", "")
        val end = field("结束日期 YYYY-MM-DD", "")
        readButton = Button(this).apply {
            text = "读取并诊断"
            setOnClickListener {
                val source = path.text.toString().trim()
                val from = start.text.toString().trim()
                val to = end.text.toString().trim()
                val zone = TimeZone.getDefault()
                prefs.edit().putString("path", source).apply()
                isEnabled = false
                lastResult = ""
                output.text = "正在读取和校验私有副本…"
                executor.execute {
                    val result = runCatching {
                        val range = KOReaderDateRange.parse(from, to, zone)
                        val report = KOReaderStatisticsReader(KOReaderSnapshotReader(cacheDir)).read(File(source), range, zone)
                        AutoRefreshLog.i(applicationContext, "KOReader probe success schema=${report.schemaVersion} books=${report.bookCount} rows=${report.rawRows} totalSec=${report.totalSeconds} rangeRows=${report.rangeRows} rangeSec=${report.rangeSeconds}")
                        report.toDisplayText() + "\n" + KOReaderWallpaperSource.metadata(applicationContext, report).toDisplayText(report)
                    }.getOrElse { error ->
                        val code = (error as? KOReaderReadException)?.code ?: error.javaClass.simpleName
                        AutoRefreshLog.i(applicationContext, "KOReader probe failed code=$code")
                        "读取失败 [$code]\n${error.message.orEmpty().take(500)}\n未修改KOReader原库，也未生成壁纸或写入阅读记录。"
                    }
                    val reportFile = File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir, "KOReader/last-diagnostic.txt")
                    val saved = runCatching { reportFile.parentFile?.mkdirs(); reportFile.writeText(result); reportFile.path }.getOrNull()
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            lastResult = result
                            output.text = result + (saved?.let { "\n\n本机报告：$it" } ?: "\n报告文件保存失败，可复制上方结果。")
                            readButton.isEnabled = true
                        }
                    }
                }
            }
        }
        root.addView(readButton)
        root.addView(Button(this).apply {
            text = "复制诊断结果"
            setOnClickListener {
                if (lastResult.isNotBlank()) (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("KOReader诊断", lastResult))
            }
        })
        output = label("尚未读取。结果包含个人书名，请确认后再分享。")
        output.setTextIsSelectable(true)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
