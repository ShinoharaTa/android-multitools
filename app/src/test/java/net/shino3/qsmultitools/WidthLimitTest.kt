package net.shino3.qsmultitools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidthLimitTest {

    @Test
    fun 正方形に近い画面は幅を狭めて中央に寄せる() {
        // 7.6 インチ折りたたみ (2076x2152)。ステータスバー 59px を除いた範囲。
        val box = limitedBox(Box(0, 59, 2076, 2152), 18)!!
        assertEquals(1046, box.width) // 2093 * 9 / 18 = 1046.5 → 切り捨て
        assertEquals(Box(515, 59, 1561, 2152), box)
        // 左右の余白は同じ (奇数なら 1px 差まで)。
        assertTrue(kotlin.math.abs(box.left - (2076 - box.right)) <= 1)
    }

    @Test
    fun 高さと上下の位置は変えない() {
        val area = Box(0, 100, 2000, 2100)
        val box = limitedBox(area, 16)!!
        assertEquals(area.top, box.top)
        assertEquals(area.bottom, box.bottom)
        assertEquals(1125, box.width) // 2000 * 9 / 16
    }

    @Test
    fun 狭めたあとの比率は目標より正方形寄りにならない() {
        val areas = listOf(Box(0, 59, 2076, 2152), Box(0, 0, 1812, 2176), Box(0, 48, 2560, 1552), Box(0, 0, 1001, 997))
        for (area in areas) {
            for (limit in WidthLimit.entries) {
                val per9 = limit.heightPer9 ?: continue
                val box = limitedBox(area, per9) ?: continue
                // height / width >= per9 / 9 を整数で比べる。
                assertTrue("$area $limit -> $box", box.height.toLong() * 9 >= box.width.toLong() * per9)
                assertTrue(box.left >= area.left && box.right <= area.right)
            }
        }
    }

    @Test
    fun すでに縦長なら狭めない() {
        // 1080x2400 のスマホ (20:9)。18:9 にする必要はない。
        assertNull(limitedBox(Box(0, 0, 1080, 2400), 18))
        // ちょうど同じ比率のときも狭めない。
        assertNull(limitedBox(Box(0, 0, 1000, 2000), 18))
    }

    @Test
    fun 縦長の画面でも目標のほうが細ければ狭める() {
        // 20:9 の画面を 21:9 に。
        val box = limitedBox(Box(0, 0, 1080, 2400), 21)!!
        assertEquals(1028, box.width) // 2400 * 9 / 21 = 1028.57 → 切り捨て
    }

    @Test
    fun 横向きの画面では縦長の帯になる() {
        // タブレットの横向き 2560x1600、上下のバーを除いて高さ 1504。
        val box = limitedBox(Box(0, 48, 2560, 1552), 18)!!
        assertEquals(752, box.width)
        assertEquals(Box(904, 48, 1656, 1552), box)
    }

    @Test
    fun 原点が0でない範囲でも中央に寄せる() {
        // 左に 100px の切り欠きがある範囲。
        val box = limitedBox(Box(100, 0, 2100, 2000), 18)!!
        assertEquals(Box(600, 0, 1600, 2000), box)
    }

    @Test
    fun 壊れた範囲や比率は狭めずに開かせる() {
        assertNull(limitedBox(Box(0, 0, 0, 2000), 18))
        assertNull(limitedBox(Box(0, 0, 1000, 0), 18))
        assertNull(limitedBox(Box(500, 0, 100, 2000), 18))
        assertNull(limitedBox(Box(0, 0, 2000, 2000), 0))
        assertNull(limitedBox(Box(0, 0, 2000, 2000), -18))
    }

    @Test
    fun 制限なしは比率を持たない() {
        assertNull(WidthLimit.NONE.heightPer9)
        assertEquals(listOf(16, 18, 20, 21), WidthLimit.entries.mapNotNull { it.heightPer9 })
    }

    @Test
    fun フリーフォームの準備() {
        // 端末が対応していれば、設定も権限も要らない。
        assertEquals(FreeformPlan.READY, freeformPlan(deviceSupports = true, settingEnabled = false, canWrite = false))
        // 設定がすでに有効なら権限は要らない。
        assertEquals(FreeformPlan.READY, freeformPlan(deviceSupports = false, settingEnabled = true, canWrite = false))
        // 無効で権限があれば、有効にしてから開く。
        assertEquals(FreeformPlan.ENABLE_FIRST, freeformPlan(deviceSupports = false, settingEnabled = false, canWrite = true))
        // 無効で権限もなければ案内する。
        assertEquals(FreeformPlan.NEEDS_PERMISSION, freeformPlan(deviceSupports = false, settingEnabled = false, canWrite = false))
    }
}
