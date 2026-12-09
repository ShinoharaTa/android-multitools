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
