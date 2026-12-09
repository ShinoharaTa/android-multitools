package net.shino3.qsmultitools

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.lang.ref.WeakReference

/**
 * 表示幅の制限を自動で当てるユーザー補助サービス (Issue #19)。
 *
 * 対象のアプリ ([AutoWidthLimit]) のウィンドウが前面に出たときだけイベントを受け、
 * そのウィンドウが全画面なら [WidthLimitActivity] で幅を狭めたウィンドウに開き直す。
 * ランチャーのアイコン、最近使ったアプリ、通知など、どこから開いても効く。
 *
 * 見るのは対象アプリのウィンドウの位置と大きさだけで、画面の文字や内容は読まない。
 * 受けるイベントは対象アプリのパッケージに絞る (サービスの packageNames)。
 */
class WidthLimitAccessibilityService : AccessibilityService() {

    private val gate = RelaunchGate(RELAUNCH_COOLDOWN_MS)

    override fun onServiceConnected() {
        super.onServiceConnected()
        current = WeakReference(this)
        applyFilter()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (current?.get() === this) current = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (!AutoWidthLimit.supported()) return
        val pkg = event.packageName?.toString() ?: return
        val limit = AutoWidthLimit.limitFor(this, pkg) ?: return
        val heightPer9 = limit.heightPer9 ?: return
        // 権限が足りないときは何もしない。開くたびに設定画面へ飛ばすと、対象アプリが使えなくなる。
        if (Freeform.plan(this) == FreeformPlan.NEEDS_PERMISSION) return

        val window = findWindow(event.windowId) ?: return
        val windowBounds = Rect().also { window.getBoundsInScreen(it) }
        val screen = screenSize(window.displayId) ?: return
        val backdropShown = WidthLimitActivity.backdropPackage == pkg
        if (!shouldRelaunch(windowBounds.toBox(), Box(0, 0, screen.x, screen.y), heightPer9, backdropShown)) return
        if (!gate.tryAcquire(pkg, SystemClock.elapsedRealtime())) return

        // ユーザー補助サービスはバックグラウンドからでも Activity を開ける (システムが bind しているため)。
        runCatching {
            startActivity(
                WidthLimitActivity.autoIntent(this, pkg, limit).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** 対象アプリが変わったら、受けるイベントのパッケージを絞り直す。 */
    private fun applyFilter() {
        val info = serviceInfo ?: return
        val packages = AutoWidthLimit.all(this).keys
        // 空の配列や null だと全アプリのイベントが来てしまう。対象が無いときは自分だけにする。
        info.packageNames = if (packages.isEmpty()) arrayOf(packageName) else packages.toTypedArray()
        serviceInfo = info
    }

    private fun findWindow(windowId: Int): AccessibilityWindowInfo? = runCatching {
        val all = windowsOnAllDisplays
        (0 until all.size()).asSequence()
            .flatMap { all.valueAt(it).asSequence() }
            .firstOrNull { it.id == windowId }
    }.getOrNull()

    /** そのディスプレイの今の向きでの大きさ (px)。 */
    @Suppress("DEPRECATION") // getRealSize は非推奨だが、サービスの Context から今の向きの実寸を取る手段がほかに無い。
    private fun screenSize(displayId: Int): Point? = runCatching {
        val display = getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return null
        Point().also { display.getRealSize(it) }
    }.getOrNull()

    private fun Rect.toBox() = Box(left, top, right, bottom)

    companion object {
        /** 開き直しのあいだに届くイベントで、二重に開き直さないための間隔。 */
        private const val RELAUNCH_COOLDOWN_MS = 3_000L

        @Volatile
        private var current: WeakReference<WidthLimitAccessibilityService>? = null

        /** 対象アプリの設定が変わった。動いていれば受けるイベントを絞り直す。 */
        fun refresh() {
            current?.get()?.let { service -> service.mainExecutor.execute { service.applyFilter() } }
        }
    }
}
