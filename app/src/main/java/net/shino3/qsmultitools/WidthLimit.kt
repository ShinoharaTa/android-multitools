package net.shino3.qsmultitools

/**
 * 表示幅の制限。縦:横 が「[heightPer9] : 9」より正方形寄りにならない幅で開く。
 *
 * 画面幅を基準に UI を拡大するアプリは、正方形に近い画面 (折りたたみの内側の画面など) だと
 * UI が大きくなりすぎて下のほうが画面の外に出る。幅のほうを狭めて縦長の比率にする。
 */
enum class WidthLimit(val labelRes: Int, val heightPer9: Int?) {
    NONE(R.string.width_limit_none, null),
    R16_9(R.string.width_limit_16_9, 16),
    R18_9(R.string.width_limit_18_9, 18),
    R20_9(R.string.width_limit_20_9, 20),
    R21_9(R.string.width_limit_21_9, 21),
}

/** 画面上の矩形 (px)。単体テストから使えるよう android.graphics.Rect には頼らない。 */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * [area] (システムバーを除いた、アプリが使える範囲) の中で、縦:横 が heightPer9:9 になる幅の矩形を返す。
 * 高さは [area] いっぱい、左右は中央に寄せる。
 *
 * すでにその比率より縦長 (= 狭める必要がない) なら null。呼び出し側はふつうに全画面で開けばよい。
 * 範囲が壊れている (幅や高さが 0 以下) ときも null にして、狭めずに開かせる。
 */
fun limitedBox(area: Box, heightPer9: Int): Box? {
    if (area.width <= 0 || area.height <= 0 || heightPer9 <= 0) return null
    // 端数は切り捨てる。切り上げると比率がわずかに正方形寄りになり、目的と逆になる。
    val width = (area.height.toLong() * 9 / heightPer9).toInt()
    if (width <= 0 || width >= area.width) return null
    val left = area.left + (area.width - width) / 2
    return Box(left, area.top, left + width, area.bottom)
}

/** フリーフォーム (幅を指定したウィンドウ) で開く前に、何をする必要があるか。 */
enum class FreeformPlan {
    /** そのまま開ける。 */
    READY,

    /** 設定を有効にしてから開く。 */
    ENABLE_FIRST,

    /** 有効にする権限がない。「ツールと設定」へ案内する。 */
    NEEDS_PERMISSION,
}

/**
 * @param deviceSupports 端末がもともとフリーフォームに対応している (FEATURE_FREEFORM_WINDOW_MANAGEMENT)
 * @param settingEnabled 開発者向けオプションの「フリーフォーム ウィンドウ」が有効
 * @param canWrite WRITE_SECURE_SETTINGS を持っている
 */
fun freeformPlan(deviceSupports: Boolean, settingEnabled: Boolean, canWrite: Boolean): FreeformPlan = when {
    deviceSupports || settingEnabled -> FreeformPlan.READY
    canWrite -> FreeformPlan.ENABLE_FIRST
    else -> FreeformPlan.NEEDS_PERMISSION
}

/**
 * どこから開いても表示幅を制限する (ユーザー補助で自動適用する) とき、前面に出たウィンドウを
 * 開き直すかどうか。[screen] がその比率より正方形に近く、狭める必要があることが前提で、そのうえで
 *
 * - [window] が画面の幅いっぱい (95% 以上) に広がっている (全画面で開かれた) なら開き直す
 * - すでに狭いウィンドウでも、左右の黒い背景が出ていなければ ([backdropShown] が false) 開き直す。
 *   ホームへ戻ってからアイコンで開き直すと、狭いウィンドウだけが前に出て背景が付かないため
 *
 * 開き直したあとは幅いっぱいではなく背景も出ているので、同じウィンドウで繰り返し開き直すことはない。
 */
fun shouldRelaunch(window: Box, screen: Box, heightPer9: Int, backdropShown: Boolean = false): Boolean {
    if (window.width <= 0 || screen.width <= 0) return false
    if (limitedBox(screen, heightPer9) == null) return false
    val coversWidth = window.width.toLong() * 100 >= screen.width.toLong() * 95
    return coversWidth || !backdropShown
}

/**
 * 同じアプリを短い間に何度も開き直さないための関門。開き直しの途中で届くイベントで、
 * 二重に開き直したり、開き直しが失敗し続けたときに延々と繰り返したりしないようにする。
 */
class RelaunchGate(private val cooldownMs: Long) {
    private val last = HashMap<String, Long>()

    /** [now] (単調に増える時刻, ms) の時点で [key] を開き直してよければ true を返し、時刻を記録する。 */
    fun tryAcquire(key: String, now: Long): Boolean {
        val previous = last[key]
        if (previous != null && now - previous < cooldownMs) return false
        last[key] = now
        return true
    }
}

/**
 * Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES (コロン区切りの部品名) の操作。
 * 部品名は「パッケージ/.クラス」の短い形で入っていることもあるので、比べる前に長い形へ揃える。
 */
object AccessibilityServiceList {

    fun contains(list: String?, component: String): Boolean =
        entries(list).any { normalize(it) == normalize(component) }

    /** [component] を足した値。すでにあれば元のまま (並びも変えない)。 */
    fun with(list: String?, component: String): String {
        val current = entries(list)
        return if (current.any { normalize(it) == normalize(component) }) {
            current.joinToString(":")
        } else {
            (current + component).joinToString(":")
        }
    }

    /** [component] を除いた値。他のサービスは残す。 */
    fun without(list: String?, component: String): String =
        entries(list).filter { normalize(it) != normalize(component) }.joinToString(":")

    private fun entries(list: String?): List<String> =
        list.orEmpty().split(':').map { it.trim() }.filter { it.isNotEmpty() }

    private fun normalize(flat: String): String {
        val slash = flat.indexOf('/')
        if (slash <= 0) return flat
        val pkg = flat.substring(0, slash)
        val cls = flat.substring(slash + 1)
        return if (cls.startsWith(".")) "$pkg/$pkg$cls" else flat
    }
}
