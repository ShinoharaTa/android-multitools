package net.shino3.qsmultitools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoWidthLimitTest {

    // 折りたたみの内側の画面を縦に持ったとき (1848x2448)。
    private val inner = Box(0, 0, 1848, 2448)

    @Test
    fun 全画面で開かれたら開き直す() {
        assertTrue(shouldRelaunch(Box(0, 0, 1848, 2448), inner, 18))
        // ステータスバーぶん上が欠けていても、幅いっぱいなら全画面とみなす。
        assertTrue(shouldRelaunch(Box(0, 110, 1848, 2448), inner, 18))
    }

    @Test
    fun すでに狭いウィンドウは背景が出ていれば開き直さない() {
        // 18:9 で開き直したあとのポップアップ表示 (実機で 799x1599)。
        assertFalse(shouldRelaunch(Box(524, 105, 1323, 1704), inner, 18, backdropShown = true))
    }

    @Test
    fun 狭いウィンドウだけが前に出て背景が無ければ開き直す() {
        // ホームへ戻ってからアイコンで開き直したとき。
        assertTrue(shouldRelaunch(Box(524, 105, 1323, 1704), inner, 18, backdropShown = false))
    }

    @Test
    fun 全画面のアプリは背景が出ていても開き直す() {
        assertTrue(shouldRelaunch(Box(0, 0, 1848, 2448), inner, 18, backdropShown = true))
    }

    @Test
    fun 狭いウィンドウの中の小さなダイアログでは開き直さない() {
        assertFalse(shouldRelaunch(Box(700, 900, 1148, 1300), inner, 18, backdropShown = true))
    }

    @Test
    fun 画面が十分に縦長なら開き直さない() {
        // カバー画面ほど縦長でないスマホ (1080x2400 = 20:9) で 18:9 を指定。
        val phone = Box(0, 0, 1080, 2400)
        assertFalse(shouldRelaunch(phone, phone, 18))
        // 背景が出ていなくても、狭める必要がなければ開き直さない (カバー画面などで背景だけ出すのを防ぐ)。
        assertFalse(shouldRelaunch(Box(100, 0, 900, 2400), phone, 18, backdropShown = false))
        // 21:9 なら狭める必要がある。
        assertTrue(shouldRelaunch(phone, phone, 21))
    }

    @Test
    fun 壊れた大きさでは開き直さない() {
        assertFalse(shouldRelaunch(Box(0, 0, 0, 0), inner, 18))
        assertFalse(shouldRelaunch(inner, Box(0, 0, 0, 0), 18))
    }

    @Test
    fun 同じアプリは間をあけないと開き直さない() {
        val gate = RelaunchGate(cooldownMs = 3_000)
        assertTrue(gate.tryAcquire("a", now = 10_000))
        assertFalse(gate.tryAcquire("a", now = 11_000))
        assertFalse(gate.tryAcquire("a", now = 12_999))
        assertTrue(gate.tryAcquire("a", now = 13_000))
        // 別のアプリは独立。
        assertTrue(gate.tryAcquire("b", now = 13_001))
    }

    @Test
    fun ユーザー補助の一覧に足す() {
        val me = "net.shino3.qsmultitools/net.shino3.qsmultitools.WidthLimitAccessibilityService"
        assertEquals(me, AccessibilityServiceList.with(null, me))
        assertEquals(me, AccessibilityServiceList.with("", me))
        assertEquals("a/a.X:$me", AccessibilityServiceList.with("a/a.X", me))
        // すでにある (短い形でも) なら重ねない。
        val short = "net.shino3.qsmultitools/.WidthLimitAccessibilityService"
        assertEquals("a/a.X:$short", AccessibilityServiceList.with("a/a.X:$short", me))
    }

    @Test
    fun ユーザー補助の一覧から外す() {
        val me = "net.shino3.qsmultitools/net.shino3.qsmultitools.WidthLimitAccessibilityService"
        val short = "net.shino3.qsmultitools/.WidthLimitAccessibilityService"
        assertEquals("a/a.X:b/.Y", AccessibilityServiceList.without("a/a.X:$short:b/.Y", me))
        assertEquals("", AccessibilityServiceList.without(me, me))
        assertEquals("a/a.X", AccessibilityServiceList.without("a/a.X", me))
        assertEquals("", AccessibilityServiceList.without(null, me))
    }

    @Test
    fun ユーザー補助の一覧に含まれるか() {
        val me = "net.shino3.qsmultitools/net.shino3.qsmultitools.WidthLimitAccessibilityService"
        assertTrue(AccessibilityServiceList.contains("x/.A:net.shino3.qsmultitools/.WidthLimitAccessibilityService", me))
        assertFalse(AccessibilityServiceList.contains("x/.A", me))
        assertFalse(AccessibilityServiceList.contains(null, me))
        // パッケージ名が前方一致するだけの別サービスは含まない。
        assertFalse(AccessibilityServiceList.contains("net.shino3.qsmultitools.other/.WidthLimitAccessibilityService", me))
    }
}
