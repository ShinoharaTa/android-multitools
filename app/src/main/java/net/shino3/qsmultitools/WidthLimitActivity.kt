package net.shino3.qsmultitools

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast

/**
 * 表示幅を制限してアプリを開く (Issue #19)。ショートカットのウィジェットから呼ばれる。
 *
 * 対象アプリを、選んだ比率に収まる幅のフリーフォーム ウィンドウで開く。この画面自身は
 * 黒一色で、ウィンドウの左右に見える余白になる。対象アプリが前面からいなくなったら閉じる。
 *
 * 端末の設定で書き換えるのは「フリーフォームを許す」スイッチだけ ([Freeform])。画面の大きさは
 * 変えないので、このアプリが落ちても端末が狭い表示のまま残ることはない。
 */
class WidthLimitActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())

    /** 対象アプリを起動した。 */
    private var launched = false

    /** 対象アプリが前面に出た (= この画面が最前面でなくなった) ことがある。 */
    private var covered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // プロセスが作り直された。対象アプリは起動済みなので、開き直さずに後始末だけ待つ。
            launched = true
            covered = savedInstanceState.getBoolean(STATE_COVERED, true)
            return
        }
        open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handler.removeCallbacksAndMessages(null)
        launched = false
        covered = false
        setFocusable(true)
        open(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_COVERED, covered)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /**
     * 対象アプリが上に出たら「隠れた」と覚え、もう一度この画面が最前面になったら
     * (= 対象アプリが閉じられた・ホームへ戻った) 閉じる。
     */
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (!launched) return
        if (!isTopResumedActivity) {
            covered = true
            // 余白をタップしてもこの画面が前に出てこないよう、フォーカスを受けない窓にする。
            // フォーカスを取れる窓がタップされると、システムはそのタスクを最前面へ動かし、
            // 対象アプリのウィンドウが黒い画面の後ろに隠れてしまう。
            setFocusable(false)
        } else if (covered) {
            close()
        }
    }

    private fun open(intent: Intent?) {
        val component = intent?.getStringExtra(EXTRA_COMPONENT)?.let(ComponentName::unflattenFromString)
        val heightPer9 = intent?.getStringExtra(EXTRA_LIMIT)
            ?.let { name -> WidthLimit.entries.firstOrNull { it.name == name } }
            ?.heightPer9
        val target = component?.let { InstalledApps.launchIntent(this, it) }
        if (target == null || heightPer9 == null) {
            toast(R.string.width_limit_open_failed)
            close()
            return
        }

        target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val box = limitedBox(usableArea(), heightPer9)
        if (box == null) {
            // いまの画面はもう十分に縦長 (折りたたみを閉じているなど)。設定には触らず、ふつうに開く。
            if (runCatching { startActivity(target) }.isFailure) toast(R.string.width_limit_open_failed)
            close()
            return
        }

        when (Freeform.plan(this)) {
            FreeformPlan.READY -> launch(target, box)
            FreeformPlan.ENABLE_FIRST -> {
                if (Freeform.setEnabled(this, true).isFailure) {
                    guideToSetup()
                    return
                }
                // 設定の変更は WindowManager に非同期で届く。届く前に起動すると全画面で開いてしまう。
                handler.postDelayed({ launch(target, box) }, ENABLE_SETTLE_MS)
            }
            FreeformPlan.NEEDS_PERMISSION -> guideToSetup()
        }
    }

    private fun launch(target: Intent, box: Box) {
        val options = ActivityOptions.makeBasic()
            .setLaunchBounds(Rect(box.left, box.top, box.right, box.bottom))
            .toBundle()
        // ActivityOptions.setLaunchWindowingMode は非公開 API。同じ値を Bundle のキーで渡す。
        // 表示範囲だけ渡しても、全画面のタスクとして開かれて無視される。
        options.putInt(KEY_LAUNCH_WINDOWING_MODE, WINDOWING_MODE_FREEFORM)

        if (runCatching { startActivity(target, options) }.isFailure) {
            toast(R.string.width_limit_open_failed)
            close()
            return
        }
        launched = true
        // 起動が黙って止められた場合などに、黒い画面だけが残らないようにする。
        handler.postDelayed({ if (!covered) close() }, GIVE_UP_MS)
    }

    /** システムバーと切り欠きを除いた、アプリが使える範囲。タスクバーの下にも潜らせない。 */
    private fun usableArea(): Box {
        val metrics = getSystemService(WindowManager::class.java).maximumWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        return Box(
            bounds.left + insets.left,
            bounds.top + insets.top,
            bounds.right - insets.right,
            bounds.bottom - insets.bottom,
        )
    }

    private fun setFocusable(focusable: Boolean) {
        if (focusable) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
    }

    /** 権限が足りない。タイルと同じく落とさずに「ツールと設定」へ送る。 */
    private fun guideToSetup() {
        toast(R.string.width_limit_needs_permission)
        runCatching { startActivity(Intent(this, ToolsActivity::class.java)) }
        close()
    }

    private fun close() {
        handler.removeCallbacksAndMessages(null)
        finish()
    }

    private fun toast(messageRes: Int) {
        Toast.makeText(applicationContext, messageRes, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val EXTRA_COMPONENT = "component"
        private const val EXTRA_LIMIT = "limit"
        private const val STATE_COVERED = "covered"

        /** ActivityOptions の KEY_LAUNCH_WINDOWING_MODE と WindowConfiguration.WINDOWING_MODE_FREEFORM。 */
        private const val KEY_LAUNCH_WINDOWING_MODE = "android.activity.windowingMode"
        private const val WINDOWING_MODE_FREEFORM = 5

        private const val ENABLE_SETTLE_MS = 400L
        private const val GIVE_UP_MS = 5_000L

        fun intent(context: Context, component: ComponentName, limit: WidthLimit): Intent =
            Intent(context, WidthLimitActivity::class.java)
                .putExtra(EXTRA_COMPONENT, component.flattenToString())
                .putExtra(EXTRA_LIMIT, limit.name)
    }
}
