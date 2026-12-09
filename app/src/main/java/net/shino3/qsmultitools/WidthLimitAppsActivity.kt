package net.shino3.qsmultitools

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

/**
 * 表示幅を制限するアプリを選ぶ画面 (Issue #19)。
 *
 * ここで比率を決めたアプリは、ユーザー補助サービスが有効なら、どこから開いても
 * 幅を狭めたウィンドウで開き直される。上のカードで自動適用の状態を見て、有効 / 無効を切り替える。
 */
class WidthLimitAppsActivity : Activity() {

    private lateinit var adapter: AppListAdapter
    private lateinit var header: View
    private var apps: List<ResolveInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_width_limit_apps)
        val list = findViewById<ListView>(R.id.widthAppsList)
        list.padForSystemBars()
        header = layoutInflater.inflate(R.layout.header_width_limit_apps, list, false)
        list.addHeaderView(header, null, false)

        header.findViewById<Button>(R.id.btnWidthAutoToggle).setOnClickListener { toggleService() }
        header.findViewById<Button>(R.id.btnWidthAutoSettings).setOnClickListener { openServiceSettings() }

        adapter = AppListAdapter(this) { info ->
            AutoWidthLimit.limitFor(this, info.activityInfo.packageName)?.let { getString(it.labelRes) }
        }
        list.adapter = adapter
        // ヘッダーがあるので position はヘッダーぶんずれる。リスト側に項目を引かせる。
        list.onItemClickListener = AdapterView.OnItemClickListener { parent, _, position, _ ->
            (parent.getItemAtPosition(position) as? ResolveInfo)?.let { choose(it) }
        }

        header.findViewById<EditText>(R.id.widthAppsSearch).addTextChangedListener(
            object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = adapter.filter(s?.toString().orEmpty())
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            },
        )

        Thread {
            val loaded = InstalledApps.launchable(this)
                .filter { it.activityInfo.packageName != packageName }
            runOnUiThread {
                if (!isFinishing) {
                    apps = loaded
                    showApps()
                    header.findViewById<View>(R.id.widthAppsLoading).visibility = View.GONE
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        // ユーザー補助の設定画面から戻ってきたときに状態を読み直す。
        refreshStatus()
    }

    private fun refreshStatus() {
        val statusView = header.findViewById<TextView>(R.id.widthAutoStatus)
        val detail = header.findViewById<TextView>(R.id.widthAutoDetail)
        val toggle = header.findViewById<Button>(R.id.btnWidthAutoToggle)
        val settings = header.findViewById<View>(R.id.btnWidthAutoSettings)
        val note = header.findViewById<View>(R.id.widthAutoRestrictedNote)

        val status = AutoWidthLimit.status(this)
        val (label, color) = when (status) {
            FeatureStatus.AVAILABLE -> R.string.width_auto_on to R.color.status_ok
            FeatureStatus.NEEDS_PERMISSION -> R.string.width_auto_off to R.color.status_warn
            FeatureStatus.UNSUPPORTED -> R.string.status_unsupported to R.color.status_ng
        }
        statusView.text = getString(R.string.status_bullet, getString(label))
        statusView.setTextColor(getColor(color))

        if (status == FeatureStatus.UNSUPPORTED) {
            detail.text = getString(R.string.width_auto_unsupported)
            toggle.visibility = View.GONE
            settings.visibility = View.GONE
            note.visibility = View.GONE
            return
        }

        val enabled = AutoWidthLimit.serviceEnabled(this)
        val canWrite = Freeform.canWrite(this)
        val count = AutoWidthLimit.all(this).size
        detail.text = buildString {
            append(getString(if (enabled) R.string.width_auto_service_on else R.string.width_auto_service_off))
            append('\n')
            append(getString(R.string.width_auto_target_count, count))
            if (Freeform.status(this@WidthLimitAppsActivity) != FeatureStatus.AVAILABLE) {
                append('\n')
                append(getString(R.string.width_auto_needs_freeform))
            }
        }
        // WRITE_SECURE_SETTINGS があれば、ここで直接切り替えられる。無ければ端末の設定画面へ。
        toggle.visibility = if (canWrite) View.VISIBLE else View.GONE
        toggle.text = getString(if (enabled) R.string.btn_width_auto_disable else R.string.btn_width_auto_enable)
        settings.visibility = View.VISIBLE
        // APK を直接入れたアプリは「制限付き設定」でユーザー補助を有効にできないことがある。設定画面から入るときだけ案内する。
        note.visibility = if (!canWrite && !enabled) View.VISIBLE else View.GONE
    }

    private fun toggleService() {
        val enable = !AutoWidthLimit.serviceEnabled(this)
        AutoWidthLimit.setServiceEnabled(this, enable)
            .onFailure { e ->
                Toast.makeText(this, getString(R.string.width_auto_toggle_failed, e.message ?: e.javaClass.simpleName), Toast.LENGTH_SHORT).show()
            }
        refreshStatus()
    }

    private fun openServiceSettings() {
        val opened = runCatching { startActivity(AutoWidthLimit.settingsIntent(this)) }.isSuccess ||
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.isSuccess
        if (!opened) Toast.makeText(this, R.string.width_auto_settings_failed, Toast.LENGTH_SHORT).show()
    }

    /** 比率を選ぶ。「制限しない」を選ぶと対象から外れる。 */
    private fun choose(info: ResolveInfo) {
        val pkg = info.activityInfo.packageName
        val current = AutoWidthLimit.limitFor(this, pkg) ?: WidthLimit.NONE
        val values = WidthLimit.entries
        AlertDialog.Builder(this)
            .setTitle(InstalledApps.label(this, info))
            .setSingleChoiceItems(values.map { getString(it.labelRes) }.toTypedArray(), values.indexOf(current)) { dialog, which ->
                AutoWidthLimit.set(this, pkg, values[which])
                dialog.dismiss()
                showApps()
                refreshStatus()
            }
            .setNegativeButton(R.string.timer_cancel, null)
            .show()
    }

    /** 対象のアプリを先頭に寄せて並べ直す。 */
    private fun showApps() {
        val targets = AutoWidthLimit.all(this).keys
        adapter.replaceAll(apps.sortedByDescending { it.activityInfo.packageName in targets })
    }
}
