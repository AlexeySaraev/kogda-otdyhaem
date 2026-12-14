package ru.kogdaotdyhaem.app.extras

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.ComponentName
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import ru.kogdaotdyhaem.app.R
import ru.kogdaotdyhaem.app.data.Payload

class WidgetSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, result)
        if (!isOwnWidget(id)) {
            finish()
            return
        }
        setContentView(TextView(this).apply {
            text = getString(R.string.extras_widget_loading)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        })
        background.execute {
            val payload = buildSnapshot(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (payload == null) {
                    setContentView(TextView(this).apply {
                        text = getString(R.string.extras_widget_load_error)
                        setPadding(dp(18), dp(18), dp(18), dp(18))
                    })
                } else {
                    showSettings(id, payload, result)
                }
            }
        }
    }

    private fun isOwnWidget(id: Int): Boolean = id > 0 &&
        AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider == ComponentName(this, ScheduleWidget::class.java)

    private fun showSettings(id: Int, data: Payload, result: Intent) {
        val current = widgetOptions(this, id)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        fun label(resource: Int, size: Float = 16f): TextView = TextView(this).apply {
            text = getString(resource)
            textSize = size
            setPadding(0, dp(12), 0, dp(4))
            body.addView(this)
        }
        fun menu(choices: List<String>, index: Int) = Spinner(this).apply {
            adapter = ArrayAdapter(this@WidgetSettingsActivity, android.R.layout.simple_spinner_dropdown_item, choices)
            setSelection(index.coerceAtLeast(0))
            body.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
        }
        fun toggle(resource: Int, checked: Boolean) = CheckBox(this).apply {
            text = getString(resource)
            isChecked = checked
            body.addView(this)
        }
        label(R.string.extras_widget_configure, 24f)
        label(R.string.extras_widget_choose_job)
        val jobMenu = menu(listOf(getString(R.string.extras_widget_first_job)) + data.jobs.map { it.title },
            data.jobs.indexOfFirst { it.id == current.jobId } + 1)
        label(R.string.extras_widget_theme)
        val themeKeys = listOf("system", "light", "dark")
        val themeMenu = menu(listOf(R.string.extras_widget_theme_system, R.string.extras_widget_theme_light,
            R.string.extras_widget_theme_dark).map(::getString), themeKeys.indexOf(current.theme))
        val alphaLabel = label(R.string.extras_widget_opacity)
        alphaLabel.text = getString(R.string.extras_widget_opacity_value, current.opacity)
        val alpha = SeekBar(this).apply {
            max = 35
            progress = current.opacity - 65
            contentDescription = getString(R.string.extras_widget_opacity)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(view: SeekBar?, progress: Int, fromUser: Boolean) {
                    alphaLabel.text = getString(R.string.extras_widget_opacity_value, progress + 65)
                }
                override fun onStartTrackingTouch(view: SeekBar?) = Unit
                override fun onStopTrackingTouch(view: SeekBar?) = Unit
            })
            body.addView(this)
        }
        val showNext = toggle(R.string.extras_widget_show_next, current.showNext)
        val showCommon = toggle(R.string.extras_widget_show_common, current.showCommon)
        val showPaid = toggle(R.string.extras_widget_show_paid, current.showPayments)
        body.addView(Button(this).apply {
            text = getString(R.string.extras_widget_save)
            setOnClickListener {
                if (!isOwnWidget(id)) { finish(); return@setOnClickListener }
                val options = WidgetOptions(
                    jobId = data.jobs.getOrNull(jobMenu.selectedItemPosition - 1)?.id,
                    theme = themeKeys.getOrElse(themeMenu.selectedItemPosition) { "system" },
                    opacity = alpha.progress + 65,
                    showNext = showNext.isChecked,
                    showCommon = showCommon.isChecked,
                    showPayments = showPaid.isChecked,
                )
                saveWidgetOptions(this@WidgetSettingsActivity, id, options)
                ScheduleWidget.render(this@WidgetSettingsActivity, id, data)
                setResult(RESULT_OK, result)
                finish()
            }
        })
        setContentView(ScrollView(this).apply { addView(body) })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

