package com.credguard.probe

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var logView: TextView
    private lateinit var probeBin: File

    private lateinit var syscallTests: List<Pair<String, String>>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        probeBin = File(applicationInfo.nativeLibraryDir, "libprobe_bin.so")
        syscallTests = listOf(
            getString(R.string.probe_btn_ktls) to "ktls",
            "memfd_create" to "memfd",
            "userfaultfd" to "userfaultfd",
            "ptrace" to "ptrace",
            "splice" to "splice",
            "bpf" to "bpf",
            "unshare" to "unshare",
            "perf_event_open" to "perf",
            "io_uring_setup" to "io_uring",
        )

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#111418"))
            isFillViewport = true
        }
        val pad = dp(16)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad)
            insets
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(root)

        val selinuxCtx = runCatching {
            File("/proc/self/attr/current").readText().trim().trimEnd('\u0000')
        }.getOrDefault("unknown")

        root.addView(
            makeCard("#1B2128") {
                addView(makeText(getString(R.string.app_name), 22f, Color.WHITE, bold = true))
                addView(
                    makeText(
                        "UID ${Process.myUid()} · PID ${Process.myPid()} · SELinux $selinuxCtx",
                        12f,
                        Color.parseColor("#9FB0C0"),
                        topDp = 4,
                    ),
                )
                val binStatus = if (probeBin.exists() && probeBin.canExecute()) {
                    getString(R.string.probe_status_ready, probeBin.name)
                } else {
                    getString(R.string.probe_status_missing, probeBin.absolutePath)
                }
                addView(
                    makeText(
                        getString(R.string.probe_bin_label, binStatus),
                        12f,
                        if (probeBin.canExecute()) Color.parseColor("#7CE38B") else Color.parseColor("#FF8A80"),
                        topDp = 4,
                    ),
                )
                addView(
                    makeText(
                        getString(R.string.probe_desc),
                        12f,
                        Color.parseColor("#C5D0DA"),
                        topDp = 8,
                    ),
                )
            },
        )

        root.addView(spacer(12))

        val runAllBtn = makeButton(getString(R.string.probe_btn_run_all), "#E65100", "#FFFFFF") {
            appendLog(getString(R.string.probe_log_batch_start))
            for ((_, op) in syscallTests) {
                runProbeOp(op)
            }
        }
        root.addView(runAllBtn)
        root.addView(spacer(10))

        val allActions = syscallTests + listOf(getString(R.string.probe_btn_su) to "__su_id__")
        var i = 0
        while (i < allActions.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val first = allActions[i]
            val b1 = makeButton(
                label = first.first,
                bgHex = if (first.second == "ktls") "#5D240F" else "#232B35",
                fgHex = "#F0F4F8",
            ) {
                triggerAction(first.second)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            row.addView(b1)

            if (i + 1 < allActions.size) {
                val second = allActions[i + 1]
                val b2 = makeButton(
                    label = second.first,
                    bgHex = if (second.second == "__su_id__") "#4A1C24" else "#232B35",
                    fgHex = "#F0F4F8",
                ) {
                    triggerAction(second.second)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                row.addView(b2)
            } else {
                row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            root.addView(row)
            root.addView(spacer(8))
            i += 2
        }

        root.addView(spacer(4))
        root.addView(
            makeCard("#0B0E12") {
                val headerRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                headerRow.addView(
                    makeText(getString(R.string.probe_log_title), 14f, Color.WHITE, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                headerRow.addView(
                    makeButton(getString(R.string.probe_btn_clear), "#232B35", "#C5D0DA") {
                        logView.setText(R.string.probe_log_hint_cleared)
                        logView.append("\n")
                    },
                )
                addView(headerRow)

                logView = TextView(this@MainActivity).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#D5E1EC"))
                    setText(R.string.probe_log_hint_ready)
                    append("\n")
                    setPadding(0, dp(10), 0, 0)
                    setTextIsSelectable(true)
                }
                addView(logView)
            },
        )

        setContentView(scroll)
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun triggerAction(op: String) {
        if (op == "__su_id__") {
            runSuTest()
        } else {
            runProbeOp(op)
        }
    }

    private fun runProbeOp(op: String) {
        executor.execute {
            if (!probeBin.exists() || !probeBin.canExecute()) {
                appendLog(getString(R.string.probe_err_missing_bin, op, probeBin.absolutePath))
                return@execute
            }
            executeSubprocess(op, listOf(probeBin.absolutePath, op))
        }
    }

    private fun runSuTest() {
        executor.execute {
            executeSubprocess("su -c id", listOf("su", "-c", "id"))
        }
    }

    private fun executeSubprocess(label: String, command: List<String>) {
        runCatching {
            val proc = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(5, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                val partial = proc.inputStream.bufferedReader().readText().trim()
                val body = if (partial.isNotEmpty()) " | $partial" else ""
                appendLog("[$label] timeout (5s)$body")
                return
            }
            val out = proc.inputStream.bufferedReader().readText().trim()
            val code = proc.exitValue()
            val note = if (code == 159) getString(R.string.probe_note_seccomp) else ""
            val body = if (out.isNotEmpty()) out else "no output"
            appendLog("[$label] exit=$code$note | $body")
        }.onFailure { err ->
            appendLog("[$label] failed: ${err.message ?: err}")
        }
    }

    private fun appendLog(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        runOnUiThread {
            logView.append("[$ts] $line\n")
        }
    }

    private fun makeCard(bgHex: String, builder: LinearLayout.() -> Unit): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(16).toFloat()
            }
        }
        card.builder()
        return card
    }

    private fun makeText(
        content: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        topDp: Int = 0,
    ): TextView = TextView(this).apply {
        text = content
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        if (topDp > 0) setPadding(0, dp(topDp), 0, 0)
    }

    private fun makeButton(
        label: String,
        bgHex: String,
        fgHex: String,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(Color.parseColor(fgHex))
        background = GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(12).toFloat()
        }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { onClick() }
    }

    private fun spacer(heightDp: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
