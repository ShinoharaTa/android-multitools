package net.shino3.qsmultitools

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.Spinner

/**
 * ショートカットウィジェットの設定画面。
 *
 * ウィジェットを置いたときにホーム画面アプリから呼ばれる。
 * `widgetFeatures="reconfigurable"` にしてあるので、置いたあとでも開き直せる。
 */
class AppShortcutConfigActivity : Activity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var themeSpinner: Spinner
    private lateinit var borderSpinner: Spinner
    private lateinit var iconSizeSpinner: Spinner
    private lateinit var labelModeSpinner: Spinner
    private lateinit var widthLimitSpinner: Spinner
    private lateinit var adapter: AppListAdapter
    private lateinit var header: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        // 途中でやめた場合にウィジェットが置かれないよう、先に取り消しを立てておく。
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContentView(R.layout.activity_shortcut_config)
        val list = findViewById<ListView>(R.id.shortcutAppList)
        list.padForSystemBars()
        // 見出しと見た目の設定はリストのヘッダー。一覧と一緒にスクロールする。
        header = layoutInflater.inflate(R.layout.header_shortcut_config, list, false)
        list.addHeaderView(header, null, false)
        themeSpinner = header.findViewById(R.id.shortcutTheme)
        borderSpinner = header.findViewById(R.id.shortcutBorder)
        iconSizeSpinner = header.findViewById(R.id.shortcutIconSize)
        labelModeSpinner = header.findViewById(R.id.shortcutLabelMode)
        widthLimitSpinner = header.findViewById(R.id.shortcutWidthLimit)

        // 置き直しのときは今の設定を出しておく。
        val current = AppShortcut.load(this, appWidgetId)
        val style = current?.style ?: AppShortcut.DEFAULT_STYLE
        fillSpinner(themeSpinner, WidgetTheme.entries.map { getString(it.labelRes) }, style.theme.ordinal)
        fillSpinner(borderSpinner, WidgetBorder.entries.map { getString(it.labelRes) }, style.border.ordinal)
        fillSpinner(
            iconSizeSpinner,
            WidgetIconSize.entries.map { getString(it.labelRes) },
            (current?.iconSize ?: AppShortcut.DEFAULT_ICON_SIZE).ordinal,
        )
        fillSpinner(
            labelModeSpinner,
            WidgetLabelMode.entries.map { getString(it.labelRes) },
            (current?.labelMode ?: AppShortcut.DEFAULT_LABEL_MODE).ordinal,
        )

        fillSpinner(
            widthLimitSpinner,
            WidthLimit.entries.map { getString(it.labelRes) },
            (current?.widthLimit ?: WidthLimit.NONE).ordinal,
        )
        // 権限が足りない端末では、選んでも開くときに「ツールと設定」へ送られる。先に知らせておく。
        header.findViewById<View>(R.id.shortcutWidthLimitWarn).visibility =
            if (Freeform.status(this) == FeatureStatus.AVAILABLE) View.GONE else View.VISIBLE

        adapter = AppListAdapter(this)
        list.adapter = adapter
        // ヘッダーがあるので position はヘッダーぶんずれる。リスト側に項目を引かせる。
        list.onItemClickListener = AdapterView.OnItemClickListener { parent, _, position, _ ->
            (parent.getItemAtPosition(position) as? ResolveInfo)?.let { commit(it) }
        }

        header.findViewById<EditText>(R.id.shortcutSearch).addTextChangedListener(
            object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = adapter.filter(s?.toString().orEmpty())
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            },
        )

        loadApps()
    }

    /** アプリ一覧の読み込みとラベル取得は数百件ぶん走るので、UI スレッドから外す。 */
    private fun loadApps() {
        Thread {
            val apps = InstalledApps.launchable(this)
            runOnUiThread {
                if (!isFinishing) {
                    adapter.replaceAll(apps)
                    header.findViewById<View>(R.id.shortcutLoading).visibility = View.GONE
                }
            }
        }.start()
    }

    private fun commit(info: ResolveInfo) {
        val shortcut = AppShortcut(
            component = ComponentName(info.activityInfo.packageName, info.activityInfo.name),
            style = WidgetStyle(
                theme = WidgetTheme.entries[themeSpinner.selectedItemPosition],
                border = WidgetBorder.entries[borderSpinner.selectedItemPosition],
            ),
            iconSize = WidgetIconSize.entries[iconSizeSpinner.selectedItemPosition],
            labelMode = WidgetLabelMode.entries[labelModeSpinner.selectedItemPosition],
            widthLimit = WidthLimit.entries[widthLimitSpinner.selectedItemPosition],
        )
        AppShortcut.save(this, appWidgetId, shortcut)

        // 置き直しのときはホーム画面アプリが onUpdate を呼ばないことがあるので、自分で描き直す。
        AppWidgetManager.getInstance(this)?.let {
            AppShortcutWidgetProvider.render(this, it, appWidgetId)
        }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }

    private fun fillSpinner(spinner: Spinner, labels: List<String>, selected: Int) {
        spinner.adapter = ArrayAdapter(this, R.layout.spinner_item, labels)
            .apply { setDropDownViewResource(R.layout.spinner_dropdown_item) }
        spinner.setSelection(selected, false)
    }
}
