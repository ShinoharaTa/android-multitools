# 設計メモ

実装前に確認した「現在の Android API で何がどこまでできるか」と、その結果選んだ形。

## 1. 各機能の実現方法

### USB デバッグ ON/OFF

`Settings.Global.ADB_ENABLED` (API 17 から公開されている定数) を 0/1 で書き換える。
`AdbService` がこの設定を監視していて、値の変化で adbd が起動・停止する。

書き込みには `WRITE_SECURE_SETTINGS` が必要。protection level は `signature|privileged` なので
通常のインストールでは付かない。`adb shell pm grant` で一度付与すれば、アプリを消すまで残る。
「USB デバッグを OFF にしたら二度と ON に戻せない」という事態にはならない。

Knox など OEM 側の管理機能や `DISALLOW_DEBUGGING_FEATURES` のユーザー制限が有効だと、
`putInt` が成功したように見えて値が戻ることがある。書いた後に読み戻して確認し、
食い違ったらトーストで知らせる。

### 画面タイムアウト切替

`Settings.System.SCREEN_OFF_TIMEOUT` (ミリ秒)。書き込みには `WRITE_SETTINGS` が必要だが、
これは appop なので `Settings.ACTION_MANAGE_WRITE_SETTINGS` の許可画面から本人が許可できる。
adb は要らない。

候補は 15秒 / 30秒 / 1分 / 2分 / 5分 / 10分 / 30分 / 消灯しない から本人が選ぶ (既定は 15秒 以外)。
全部を巡回させるとタップ回数が増えるし、端末によって欲しい値が違うため。
次の値は「今より大きい最初の候補、無ければ先頭」で決める。この規則なら現在値が候補になくても
素直に動く。1 つも選ばれていなければ既定に戻す。

### アラーム画面を開く

`AlarmClock.ACTION_SHOW_ALARMS` (API 19 から)。これは「アラーム一覧を開く」ための標準 Intent で、
`ACTION_SET_ALARM` (追加) とは別物。Galaxy 標準の時計アプリもこれを受ける。

Samsung 固有の component 名や undocumented な extra には依存しない。
標準 Intent が解決できなかったときだけ、`com.sec.android.app.clockpackage` →
`com.google.android.deskclock` の順にランチャー Intent へフォールバックする。

Android 11 以降のパッケージ可視性があるので、解決可否を判定するにはマニフェストに
`<queries>` で `SHOW_ALARMS` と時計アプリのパッケージ名を書いておく必要がある。

**暗黙 Intent のまま投げない。** `resolveActivity()` は受け手が複数あって既定が無いと
アプリ選択ダイアログ (ResolverActivity) を返す。それをタイルから `startActivityAndCollapse` で
投げると、パネルが閉じる動きに巻き込まれて何も開かないように見える。Galaxy に Google 時計も
入れている構成で起きうる。そこで `queryIntentActivities()` で候補を取り、Galaxy 標準の時計アプリが
あればそれ、無ければ先頭を自分で選んで、明示コンポーネントにしてから投げる。

**本当の原因は権限だった。** Galaxy (One UI 9 / Android 17) の実機ログを取ったところ、
タイルから投げた Intent が system_server で弾かれていた。

```
Permission Denial: starting Intent { act=SHOW_ALARMS
  cmp=com.sec.android.app.clockpackage/.alarm.ui.activity.AlarmCTSHandleActivity }
  requires com.android.alarm.permission.SET_ALARM
```

Samsung の受け口 `AlarmCTSHandleActivity` は `android:permission` で
`com.android.alarm.permission.SET_ALARM` を要求している。`AlarmClock` の javadoc にも
「SHOW_ALARMS 等を受けるアプリはこの権限で保護せよ」と書いてあり、Samsung はそれに従っている。
Google 時計は保護していないので、宣言なしでも開けてしまい気付きにくかった。

この権限は protection level が normal なので、マニフェストに書けばインストール時に自動で付く。
SecurityException は PendingIntent を発火する system_server 側で起きるため、
こちらの try-catch には入らず、何も起きないように見えていた。

**それでも駄目な端末のために、開き先を本人が指定できるようにした。** 指定があれば
自動判定より優先し、指定アプリが `SHOW_ALARMS` を受けるなら `setPackage` 付きで一覧へ直行、
受けないならランチャー Activity を起動する。ウィジェットでは時計アプリ側の `showIntent` よりも
指定を優先する。時計アプリが用意した PendingIntent が端末によっては期待どおり動かないため。
指定アプリが消えていれば自動判定に落ちる。

## 2. 必要な permission

| permission | 用途 | 付与方法 |
| --- | --- | --- |
| `WRITE_SECURE_SETTINGS` | `Settings.Global.ADB_ENABLED` の書き込み。表示幅の制限で `enable_freeform_support` を有効にするとき (6 章) | `adb shell pm grant`。マニフェストに宣言していないと grant 自体が失敗する |
| `BIND_ACCESSIBILITY_SERVICE` | 表示幅の自動適用のユーザー補助サービスをシステムに bind させる | サービス側の `android:permission` に書くだけ。有効化は `WRITE_SECURE_SETTINGS` で `ENABLED_ACCESSIBILITY_SERVICES` を書くか、本人がユーザー補助の設定から行う |
| `WRITE_SETTINGS` | `Settings.System.SCREEN_OFF_TIMEOUT` の書き込み | 設定アプリの「システム設定の変更」、または `adb shell appops set` |
| `BIND_QUICK_SETTINGS_TILE` | `TileService` を SystemUI にバインドさせる | サービス側の `android:permission` に書くだけ。要求はしない |

| `USE_EXACT_ALARM` | タイマーの発火 (`setExactAndAllowWhileIdle`) | インストール時に自動で付く。Play では用途が制限されるが、ストア公開しないので関係ない |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | 鳴らしている間の前景サービス | 宣言するだけ |
| `USE_FULL_SCREEN_INTENT` | ロック中に完了画面を開く | 既定で付くが、設定アプリから外せる。`canUseFullScreenIntent()` で確認する |
| `POST_NOTIFICATIONS` | 残り時間と鳴動の通知 | 実行時に許可を求める |
| `RECEIVE_BOOT_COMPLETED` | 再起動後にタイマーを張り直す | 宣言するだけ |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 最適化を外す確認ダイアログを出す | 本人がダイアログで許可する |

アラームの画面を開くだけなら権限は要らない (`SET_ALARM` は normal なので自動で付く)。

## 3. 最近の Android / One UI での制約

- **`startActivityAndCollapse(Intent)` は targetSdk 34 以上で `UnsupportedOperationException` を投げる。**
  代替の `startActivityAndCollapse(PendingIntent)` は API 34 から。
  minSdk を 34 に置くことで新旧の分岐がまるごと不要になる。One UI 6 以降の Galaxy が対象なので実害はない。
- **`STATE_UNAVAILABLE` のタイルには `onClick` が来ない。** 権限不足を `UNAVAILABLE` で表すと
  セットアップ画面へ誘導できなくなるので、権限が無いときも `INACTIVE` のままにして
  サブタイトルに「セットアップが必要」と出す。
- **`StatusBarManager.requestAddTileService` は API 33 から。** クイック設定への追加を
  アプリ内のボタンからできる。結果はコールバックで返る (追加 / 追加済み / キャンセル / エラー)。
- **`PackageManager.resolveActivity(Intent, Int)` は API 33 で deprecated。**
  `ResolveInfoFlags` を取る新しい版を使う。
- **タイルのラベルはクイック設定パネルで簡単に切り詰められる。**
  「画面タイムアウト」は 2 列レイアウトで既に省略されるので、状態はラベルではなく
  `Tile.setSubtitle` (API 29 から) と Active/Inactive の色で見せる。
  `setStateDescription` と `contentDescription` にも同じ内容を入れてある。

## 4. 時計アプリのアラームを一覧できない理由

「時計アプリに設定済みのアラームを一覧にして、個別に ON/OFF する」ウィジェットは、公開 API では作れない。
そこでアラームそのものをこのアプリで持つことにした (8 章)。
調べた結果は次のとおり。

**時計アプリのアラーム DB は外から読めない。**
Google 時計の `com.google.android.deskclock.provider` は存在するが、外部からの query に対して
明示的に `UnsupportedOperationException: No external queries` を投げる。アプリより権限の強い
shell uid から叩いても同じだった。Samsung 時計の `content://com.sec.android.app.clockpackage/alarm`
は古い端末で読めた時期があるが非公開で、One UI の更新で壊れる類のもの。仮に読めても
書き込み (ON/OFF) はまず通らない。

**標準 Intent にも該当するものが無い。**
`android.provider.AlarmClock` にあるのは `SET_ALARM` (新規作成) / `SHOW_ALARMS` (一覧を開く) /
`DISMISS_ALARM` / `SNOOZE_ALARM` / `SET_TIMER` / `SHOW_TIMERS` / `DISMISS_TIMER` だけ。
一覧の取得も、既存アラームの有効・無効の切り替えも用意されていない。

**Samsung の時計プロバイダも読めない。** 実機で確認したところ、
`com.sec.android.app.clockpackage.provider.SearchProvider` は
`com.samsung.android.provider.indexing.permission.ACCESS_PROVIDER` を要求し、
shell uid からも弾かれた。一覧を読む道はやはり無い。

**Samsung は就寝モードの起床通知も「次のアラーム」として登録する。** 実機の `dumpsys alarm` に
`*walarm*:com.sec.android.app.clockpackage.alarm.SCHEDULE_WAKEUP_NOTIFY` が `setAlarmClock()` で
登録されていた。時計アプリ上で就寝モードのトグルが OFF でも残っていることがあり、
その場合ウィジェットは有効なアラームではない時刻を出す。ただしこれはシステム全体の値であって、
ステータスバーのアラーム表示も `next_alarm_formatted` も同じ時刻を指す。
`AlarmClockInfo` からは発火時刻と PendingIntent しか取れず、種別を見分ける術がないので直せない。

**取れるのは「次の 1 件」だけ。**
`AlarmManager.getNextAlarmClock()` は `setAlarmClock()` で立てられたアラームなら
どのアプリのものでも返す。権限は要らない。Galaxy 標準の時計アプリもこの経路に乗る。
返ってくるのは発火時刻と、その時計アプリが用意した `showIntent` (アラーム画面を開く PendingIntent)。

なので、ウィジェットは「次のアラームの時刻を出して、タップでその時計アプリのアラーム画面へ送る」
という形にした。一覧とトグルは端末の時計アプリ側に任せる。

更新契機は `AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED`。これは Android 8 以降の
暗黙ブロードキャスト制限の**例外リストに入っている**ので、マニフェスト宣言の receiver で受けられる。
`updatePeriodMillis` は 0 にしてあり、定期更新も常駐もしない。

`ACTION_DISMISS_ALARM` + `SEARCH_MODE=next` で「次の 1 回だけスキップ」は理屈の上では可能だが、
Google 時計で試したところ発火直前 (upcoming ウィンドウ内) 以外は無反応だった。
Samsung の挙動も未確認なので、当てにできる機能としては採用していない。

## 5. ウィジェットの可変サイズとテーマ

### 文字サイズ

`AppWidgetManager.getAppWidgetOptions()` が返す寸法から毎回計算する。API 31 以降は
`OPTION_APPWIDGET_SIZES` に取り得るサイズが並ぶので、その中で最小のものを使う。
どの向きでも中身が収まるようにするため。無ければ `MIN_WIDTH` / `MIN_HEIGHT` に落とす。
リサイズ時は `onAppWidgetOptionsChanged` が来るので、そこで描き直す。

高さは「見出し + 時刻 + 日付」を時刻に対する比 (0.42 / 1.0 / 0.46) で積み上げた合計で割り、
幅は時刻の文字数から必要幅を見積もって割る。小さい方を採用する。
高さが足りないときは見出し (68dp 未満) → 日付 (46dp 未満) の順に落とす。

1 行が占める高さの係数は 1.45。`includeFontPadding` を切った状態の実測が
英数字で約 1.17、日本語で約 1.43 だったので、どの文字が来ても溢れないよう日本語側に寄せてある。

### 背景と枠線

枠線の太さを実行時に変えたいので、外枠 (`widgetRoot`) と中身 (`widgetInner`) の 2 枚重ねにして、
外枠の padding をそのまま枠線として見せる。`RemoteViews.setViewPadding` で太さを、
`setColorStateList(viewId, "setBackgroundTintList", ...)` (API 31 以降) で色を変える。
枠線があるときだけ中身の角丸を `system_app_widget_inner_radius` に差し替える。

背景ごとに drawable を用意する方法も Bitmap を生成して敷く方法も採らなかった。
前者は「背景 5 種 x 枠線 4 段階」で 20 個に増えるし、後者はリサイズのたびに
実寸の Bitmap を作り直すことになる。tint なら drawable 2 個で足りる。

「システムに合わせる」のときは色を一切指定しない。指定しなければレイアウトの `@color/widget_*` が
そのまま効き、`values-night` との出し分けはウィジェットを描くホーム画面アプリの設定に従う。
結果として端末のダークモード切替へ自動で追従する。明示指定したときだけ tint と `setTextColor` を呼ぶ。

設定はウィジェット単位ではなく端末に 1 つ。設定用 Activity (`android:configure`) を置くと
追加のたびに設定画面を挟むことになるので、セットアップ画面にまとめて、
変更時に `NextAlarmWidgetProvider.refresh()` で全ウィジェットを描き直している。

## 6. アプリのショートカット

### アプリ一覧とアイコン

MAIN + LAUNCHER の `queryIntentActivities` で取る。Android 11 以降のパッケージ可視性があるので、
マニフェストの `<queries>` に同じ intent を書いてある。これでランチャーに出るアプリが見えるようになり、
Play の制限対象である `QUERY_ALL_PACKAGES` を使わずに済む。

アイコンは `getActivityIcon()` の Drawable。RemoteViews には Drawable を渡せないので Bitmap に焼く。
アダプティブアイコンは全面が塗られていて、そのまま描くと四角いままになるので、
ランチャーと同じように角を丸めてから描いている。Bitmap は binder 越しに渡るため
320px (ARGB で約 400KB) を上限にして、それを超える表示サイズでは ImageView 側で拡大させる。

### アイコンの大きさとラベル

ホーム画面のアイコンと大きさが揃わない、という話への対応。

**ランチャーの設定は読めない。** One UI も Pixel ランチャーも、アイコンサイズやラベル表示の
設定はランチャー自身の内部設定で、他アプリからは見えない。`settings list secure/system` にも
出てこないことを実機 (エミュレータ) で確認した。`ActivityManager.getLauncherLargeIconSize()` は
`android.R.dimen.app_icon_size` (48dp) を返すだけで、ランチャーが実際に描く大きさとは無関係。
ウィジェットのホストが自分の描画メトリクスを教える API も無い。

そこで自動判定はあきらめ、ショートカットごとに dp で選ばせている。dp で出しているのは、
「隣のアイコンと並べて合う値」を本人が数回試して決められるようにするため。
既定は 56dp。端末の標準値は 48dp だが、Pixel ランチャーの実測ではアイコンが約 57dp で
描かれていて、48dp では明らかに小さく見えた。

指定サイズがセルに入らないときは縮める。ラベルを出すとアイコンが 16dp 未満まで潰れる場合は
ラベルの方をあきらめる。はみ出させないことを優先している。

### 設定の持ち方

ショートカットは「どのアプリを開くか」がウィジェットごとに違うので、
`android:configure` で設定用 Activity を持たせ、設定は appWidgetId をキーにして保存する。
`widgetFeatures="reconfigurable"` を付けてあるので、置いたあとでも開き直せる。
`onDeleted` で設定も消す。

見た目もショートカットごとに持たせた。既定は「透明 + 枠線なし」。アプリのアイコンを
ホーム画面にそのまま置きたいことが多く、カード背景が付くと浮くため。
「次のアラーム」ウィジェットの見た目が端末に 1 つなのは、そちらは複数置く理由が薄いからで、
使い分けている。

`requestPinAppWidget` で追加した場合、ホーム画面アプリによっては設定 Activity が
自動で開かない。そのため未設定のウィジェットは「未設定」と表示し、
タップすると設定画面に飛ぶようにしてある。

### 表示幅を制限して開く

画面の幅を基準に UI を拡大するアプリは、縦横比が 18:9 より正方形に近い画面だと UI が大きくなりすぎ、
下のほうが画面の外に出る (Issue #19)。選んだアプリだけ幅を狭めて、縦長の比率で使えるようにする。

**方法は 4 つ調べ、「幅を指定したウィンドウで開く」を採った。** Android 15 の折りたたみと Android 16 の
エミュレータ (AOSP) で実測し、権限は AOSP (android16-release) のソースで確かめた。採った方法だけは
実機でも確かめた (下の「分かっている制約」)。

| 方法 | このアプリから | 比率 | 採らなかった理由 |
| --- | --- | --- | --- |
| OS のアプリ別アスペクト比 (`IPackageManager.setUserMinAspectRatio`) | 設定できない | 16:9 まで | `INSTALL_PACKAGES` に加えて `enforceOwnerRights` が呼び出し元を system に限る。shell 権限でも `Calling uid 2000 does not own package` で拒否された。つまり adb や Shizuku でも届かず、設定アプリの画面からしか変えられない |
| 互換性の上書き (`am compat enable OVERRIDE_MIN_ASPECT_RATIO` + `_LARGE`) | 設定できない (`OVERRIDE_COMPAT_CHANGE_CONFIG` は signature) | 16:9 まで | adb shell からは通るが、向き固定でないアプリは既定で対象外。対象外を外す (`_PORTRAIT_ONLY` を無効) と横長 (2076×1168) に制限されて逆効果だった |
| 画面全体のサイズ上書き (`IWindowManager.setForcedDisplaySize`) | 条件つきでできる | 自由 | 非公開 API で、既定では呼べない。`hidden_api_policy=1` を書けば通るが、端末全体の非公開 API 制限を外すことになる。全アプリに効き、再起動後も残るので、戻し損ねると端末全体が狭いままになる。前面アプリの検知も要る |
| **幅を指定したウィンドウで開く** (フリーフォーム) | **できる** | **自由** | 採用 |

OS のアプリ別アスペクト比は、設定画面からなら効く (16:9 を選ぶと時計アプリが 1133×2152 で開いた)。
ただし上限が 16:9 で、18:9 より正方形寄りで壊れるアプリには足りない。

**開き方。** `ActivityOptions.setLaunchBounds` で表示範囲を渡し、Bundle にキー
`android.activity.windowingMode` = 5 (フリーフォーム) を足して `startActivity` する。

- 表示範囲だけでは効かない。全画面のタスクとして開かれ、範囲は無視される
- ウィンドウ種別を指定する `setLaunchWindowingMode` は非公開 API (`@hide @TestApi`) で、リフレクションでは
  呼べない。`toBundle()` の結果に同じキーを自分で足せば、非公開 API に触れずに同じ指定になる
- フリーフォームが使えるのは、端末が `FEATURE_FREEFORM_WINDOW_MANAGEMENT` を持つか、`Settings.Global` の
  `enable_freeform_support` が 0 以外のとき。後者は `WRITE_SECURE_SETTINGS` で書け、WindowManager が監視して
  いるので再起動なしで効く。ただし反映は非同期なので、有効にした直後だけ 400ms 待ってから起動する

**範囲の計算は純関数** (`limitedBox`)。システムバーと切り欠きを除いた範囲の高さから幅を出し、中央に寄せる。
タスクバーの下に潜らせないよう、下端のバーも除く。端数は切り捨てる (切り上げると比率が正方形寄りになる)。
すでに目標より縦長なら `null` を返し、呼び出し側は設定に触らず全画面で開く。単体テストは `WidthLimitTest`。

**左右の余白は自前の黒い画面** (`WidthLimitActivity`)。フリーフォームは前のアプリの上に浮くだけなので、
ホーム画面が左右に見えてしまう。ウィジェットのタップでまずこの画面を開き、その上に対象アプリを開く。

- 対象アプリが前面からいなくなったら閉じる。`onTopResumedActivityChanged` で「一度隠れ、また最前面になった」
  ときに `finish` する。対象アプリは別タスクなので、終了を直接知る方法は無い
- 対象アプリが上に出たら、窓を `FLAG_NOT_FOCUSABLE` にする。フォーカスを取れる窓がタップされると、システムは
  そのタスクを最前面へ動かし、対象アプリが黒い画面の後ろに隠れる。ホーム画面だけはこの移動の対象外だが、
  自前の画面は対象になる
- 起動が黙って止められたときに黒い画面だけ残らないよう、5 秒たっても隠れなければ閉じる
- 画面の回転や折りたたみの開閉で作り直されると対象アプリを開き直してしまうので、`configChanges` で受ける

**書き換える端末の設定は `enable_freeform_support` だけ。** 「フリーフォームを許す」スイッチで、画面の大きさも
他のアプリの表示も変わらない。このアプリが落ちても再起動しても、端末が狭い表示のまま残ることはない。
「ツールと設定」に今の値と、無効に戻すボタンを置いた。狭まるのは対象アプリのタスクだけで、そのタスクを
終了すれば次はふつうに全画面で開く。

**どこから開いても効かせる (自動適用)。** ショートカットから開いたときだけでは足りないので、
ユーザー補助サービス (`WidthLimitAccessibilityService`) で、対象アプリが全画面で開かれたことを検知して開き直す。

- 受けるイベントは `TYPE_WINDOW_STATE_CHANGED` だけ。`packageNames` を対象アプリに絞り直す (対象が無いときは自分だけ。
  空にすると全アプリのイベントが来る)。ウィンドウの位置と大きさ (`getWindowsOnAllDisplays`) を読むため
  `canRetrieveWindowContent` を付けているが、ノードの中身は読まない
- 開き直すかどうかは純関数 `shouldRelaunch`。画面がその比率より正方形寄りで、ウィンドウが幅いっぱい (95% 以上)
  なら開き直す。狭いウィンドウでも黒い背景が見えていなければ開き直す (ホームから開き直すと、狭いウィンドウだけが
  前に出て背景が付かないため)。背景が見えているかは `WidthLimitActivity.backdropPackage` (onStart / onStop で更新) で知る
- 同じアプリは 3 秒あけないと開き直さない (`RelaunchGate`)。開き直しの途中のイベントで二重に開いたり、
  失敗し続けて延々と繰り返したりしないため
- 開き直しは `WidthLimitActivity` を経由する。起動中のタスクを前に出すだけなので、アプリの中の状態は残る。
  起動中のタスクに表示範囲が効くのは Android 16 からなので、それより前の版では非対応にした
- ユーザー補助サービスはシステムが bind しているので、バックグラウンドからでも Activity を開ける
- 有効化は `WRITE_SECURE_SETTINGS` で `ENABLED_ACCESSIBILITY_SERVICES` に自分を足す (`AccessibilityServiceList`。
  他のサービスの登録は残し、短い部品名にも対応)。APK を直接入れたアプリは「制限付き設定」でユーザー補助の
  画面から有効にできないことがあり、この権限を持っていればそれを避けられる
- 権限が足りないときは何もしない。ショートカットと違って「ツールと設定」へは送らない。対象アプリを開くたびに
  設定画面が出ると、対象アプリが使えなくなるため
- 実機 (One UI 9 / Android 17) では、ランチャー・アプリ一覧・最近使ったアプリ・最小化の浮かぶアイコンのどこから戻しても
  黒い背景ごと開き直された。未起動のアプリも、起動中のタスクも同じ
- 無効にしても、すでに狭くなったタスクは狭いまま残る (他アプリのタスクの大きさをあとから戻す公開 API が無い)。
  最近使ったアプリから終了すれば、次は全画面で開く

**OS の比率設定を広げる方法は使えなかった。** 選択肢を 16:9 より縦長に増やせないかを調べた (One UI 9 / Android 17 の実機と、
Android 16 のエミュレータ)。

| 方法 | 結果 |
| --- | --- |
| 全体のレターボックス比率 (`wm set-letterbox-style --aspectRatio`) を上げ、OS で 16:9 を選んだアプリを 18:9 などにする | Android 16 の AOSP では、アプリ別の比率は「全体の比率」と「アプリ別の比率」の大きいほうになり、18:9 / 20:9 にできた。しかも WindowManagerService の `onShellCommand` が呼び出し元を確かめないため、普通のアプリから権限なしで設定できた。ただし実機 (Android 17) では「Shell commands are only callable by ADB」で拒否され、adb から設定しても One UI 9 では表示が変わらなかった |
| Samsung の `IFoldStarManager.setFixedAspectRatioPackages` (MultiStar が持つ AIDL) | 実機の services.jar では、このメソッドの中身が `return-void` だけ (何もしない)。取得には `MANAGE_ACTIVITY_TASKS` が要り、呼び出し元が MultiStar かどうかも確かめている |
| Good Lock の MultiStar | Fold には比率を選ぶ項目が無い。16:9 / 2:1 / 20:9 / 21:9 は Flip のカバー画面のランチャーウィジェット用 |

One UI 9 の「アプリの縦横比」(アプリの標準 / 全画面 / 16:9) は、選ぶと縦向きに固定されず、横向きの画面では
向き指定のないアプリが横長の 16:9 になる。AOSP (縦向きに固定してからレターボックス) とは振る舞いが違う。

**分かっている制約。**

- ショートカットから開いたときだけ効く (自動適用を使わない場合)。他の経路で開いたタスクに黒い余白は付かない
- 起動中のタスクに表示範囲が効くのは Android 16 から (`ActivityStarter` の `fixLayoutExistingTask`)。
  Android 15 では既定の大きさのフリーフォームになる。`FLAG_ACTIVITY_CLEAR_TASK` を足しても変わらなかった
- 開いたあとの画面の変化 (回転、折りたたみの開閉) には追従しない。他アプリのタスクの大きさを
  あとから変える公開 API が無い
- 実機 (SM-F971Q、One UI 9 / Android 17) では、カバー画面 1248×1972 でも内側の画面 2448×1848 でも
  指定どおりの幅で開いた (18:9 で 914×1828 と 799×1599)。内側の画面ではタスクバーの上に収まる。
  端末が `FEATURE_FREEFORM_WINDOW_MANAGEMENT` を持つので設定には触らない。One UI ではポップアップ表示になり、
  上端にハンドルが付く。余白のタップで隠れないこと、起動中のタスクにも幅が効くことも AOSP と同じだった
- 未確認: サイズ変更不可のアプリ、ゲーム

### ディープリンク (削除済み)

URI を指定してアプリ内リンクを開く機能を一度入れたが、使わないという判断で外した。
対象アプリに Intent が届いたあと、アプリ側が「この URL は自分で扱わない」と判断して
ブラウザに投げ直すことがあり、こちらでは制御できないのも理由。

## 7. タイマー

時計アプリの `ACTION_SET_TIMER` に任せる案もあったが、自前で数えて鳴らすことにした。
残り時間をウィジェットに出すには、動いているタイマーの終了時刻をこちらが知っている必要がある。
しかし時計アプリの状態は外から読めない (4 章と同じ理由)。

### 状態の持ち方

状態は `Timer` オブジェクトだけが持ち、SharedPreferences に `IDLE` / `RUNNING` / `RINGING` と終了時刻を置く。
ウィジェット・通知・完了画面はそれを読んで描くだけ。操作はすべて `TimerReceiver` に集めた。
ウィジェットのボタン、通知のボタン、アラームの発火、再起動がここに届く。

終了時刻は `elapsedRealtime` 基準で持つ。時刻合わせの影響を受けないため。
ただし再起動で 0 に戻るので、壁時計の終了時刻も併せて保存しておく。
`BOOT_COMPLETED` を受けたら壁時計から残りを出し直して張り直す。
再起動中に終わっていた場合は鳴らさず、通知だけ出す。Android 15 以降は `BOOT_COMPLETED` から
mediaPlayback の FGS を起動できないため。

ボタンの PendingIntent は、長さを data URI (`timer://start/180000`) に入れて区別する。
extra の違いだけでは同一視され、最後に作ったものに上書きされてしまう。

### 発火

`setAlarmClock` は使わない。使うと `getNextAlarmClock()` にタイマーが出てしまい、
「次のアラーム」ウィジェットとステータスバーの時計アイコンが乗っ取られる。
`setExactAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP)` なら Doze 中でも発火する。
発火時には一時的な許可リスト入りもするので、そのまま前景サービスを起動できる。
権限は `USE_EXACT_ALARM` で足り、`SCHEDULE_EXACT_ALARM` のような本人の許可操作は要らない。

### 鳴らす

鳴らしている間だけ `RingService` (FGS, mediaPlayback) を動かす。アラームと共用で、詳しくは 8 章。
既定のアラーム音を `MediaPlayer` でループ再生し、`AudioAttributes.USAGE_ALARM` を付ける。
バイブにも `VibrationAttributes.USAGE_ALARM` を付ける。FGS の通知は全画面インテント付きで出す。
ロック中・画面オフなら `TimerRingingActivity` が直接開き (`showWhenLocked` / `turnScreenOn`)、
使用中ならヘッドアップ通知になる。通知のチャンネル自体は無音にしてある。
音はサービスが鳴らすので、チャンネルからも鳴ると二重になるため。

FGS を起動できなかったときの保険として、アラーム音付きのチャンネル (`FLAG_INSISTENT`) で
同じ通知を出す。音は通知を消すまで鳴り続ける。

自動停止モードでは、サービス内の `Handler` で指定時間後に止める。止めたら「終わりました」の通知を残す。

### 残り時間の表示

ウィジェットも通知も `Chronometer` のカウントダウンに描かせる
(RemoteViews の `setChronometer` + `setChronometerCountDown`、通知の `setUsesChronometer` + `setChronometerCountDown`)。
毎秒の更新も常駐もしない。描き直すのは状態が変わったときとリサイズのときだけ。
鳴動中は同じ Chronometer を `+%s` 形式の数え上げに切り替えて、鳴ってからの経過を出す。

### 延長

- 動作中の `+1分`: 終了時刻を後ろにずらして張り直す
- 鳴動中の `+N分`: 音を止め、「今から N 分」で `RUNNING` に戻す

延長の直後に古いアラームが届くことがある。そのため `fire()` では残り時間を見て、
まだ 1 秒以上残っていれば張り直すだけにしてある。

## 8. 自前のアラーム

時計アプリのアラームは外から一覧も ON/OFF もできない (4 章)。そこでアラームをこのアプリで持つ。
鳴らす仕組みはタイマーのものを共用する。

### データ

1 件は「時・分・曜日のビット列・ラベル・ON/OFF・スヌーズの再鳴動時刻」。曜日が 0 なら 1 回きり。
全件を JSON にして SharedPreferences に置く。件数は多くて十数件なので、DB は要らない。

保存先は **device protected storage** (`createDeviceProtectedStorageContext`)。
再起動した直後は、一度ロックを解除するまで通常の保存領域が読めない。Galaxy は既定で深夜に自動再起動
することがあり、通常の保存領域に置くと、朝ロックを解除するまでアラームが張られない。
receiver・サービス・鳴動画面を `directBootAware` にして `LOCKED_BOOT_COMPLETED` を受け、
ロック解除前でも張り直して鳴らせるようにした。タイマーの状態と設定も同じ領域に移した
(0.3.0-test1 からの更新時に `moveSharedPreferencesFrom` で移す)。

### 張り方

AlarmManager に張るのは、全アラームの中で次に鳴る 1 回だけ。同じ時刻のものはまとめる。
何かが変わるたびに計算し直して張り直す。張った時刻と、そのときに鳴らすアラームの ID も保存する。
発火したときに「どれが鳴ったか」を、時刻から逆算しなくて済むようにするため。

タイマーと違い、こちらは `setAlarmClock` を使う。最も確実に Doze を抜けるうえ、
ステータスバーの時計アイコンと `getNextAlarmClock()` にも載る。
つまり既存の「次のアラーム」ウィジェットに、時計アプリのものと同じように出る。

再起動・時刻合わせ・タイムゾーン変更では張り直す。「7:00」が指す瞬間が変わるため。
再起動の後始末は `LOCKED_BOOT_COMPLETED` と `BOOT_COMPLETED` の両方で届く。2 回目をやり直すと、
その間に鳴り始めたアラームを「再起動で止まったもの」と取り違える。そこで `Settings.Global.BOOT_COUNT` を
覚えておき、同じ起動の 2 回目は張り直しだけにしている。

電源が切れている間に過ぎたアラームは、鳴らさずに「鳴らせなかった」通知を出す。
1 回きりのものは OFF にする。放っておくと翌日の同じ時刻に鳴ってしまうため。

**1 回きりのアラームは日付まで持つ** (`onceAt`)。最初は「時・分」だけを保存していたため、予定の日に
鳴らせないまま 12 時間以上たつと (上の「鳴らせなかった」の範囲外)、張り直しで後日の同じ時刻に鳴っていた。
エミュレータで 10/18 に作った「明日 0:52」が 12 日後の 10/31 0:52 に鳴ったことで見つかった (Issue #13)。

- ON にしたとき、時刻や曜日を変えて保存したときに、今から数えた次のその時刻で `onceAt` を決めて固定する
- 張り直しのたびに、`onceAt` を過ぎたものは鳴らさずに OFF にする。どれだけ前でも同じ
- ただし発火の処理が少し遅れることはあるので、過ぎてから 10 分以内 (`LATE_GRACE_MS`) ならまだ鳴らす
- `onceAt` を持たない古いデータは、前回張った時刻 (`scheduled_at`) 以降で最初のその時刻を `onceAt` にする。
  張ったときは全アラームの中で最も早い時刻を選んでいるので、どの ON の 1 回きりもその時刻以降に鳴るはずだった。
  前回張った時刻が無ければ、今から数えた次の時刻にする

### 鳴った後

- 発火: 1 回きりのものはこの時点で OFF にし、スヌーズも消す。こうしておくと、
  鳴っている最中に次の 1 回を張り直しても、今鳴っているものをもう一度拾わない
- スヌーズ: 鳴っているもの全部に「今 + N 分」の再鳴動時刻を付ける。スヌーズ中は OFF でも鳴る
  (1 回きりのものは発火時に OFF になっているため)
- 停止: 鳴っている扱いを解くだけ。繰り返しのものは次の回に、1 回きりのものは OFF のまま
- 自動スヌーズ: 「N分で自動スヌーズ」なら、上限まで鳴ったところでスヌーズと同じ扱いにする。
  止めずに寝続けた場合に、黙って鳴り止むよりは鳴り直す方がよいため

### 鳴らす仕組みの共用

`RingService` はアラームとタイマーの両方を鳴らす。自分では状態を持たず、`RingSource` (ALARM / TIMER) に
「今鳴らすべきか」を毎回聞く。両方が同時に鳴っても音とバイブは 1 本だけにし、前景サービスの通知は
アラームを優先する。もう片方の鳴動通知も別に出す。状態を変えた側は必ず `RingService.update()` を呼ぶ。
鳴らすものが無ければサービスを止め、あれば起動するか描き直す。

`startForegroundService` を頼んでから `onStartCommand` が走るまでの間に止められることがある。
そのときも `startForeground` は一度呼ばないと落とされる。鳴動の通知を使うと完了画面が一瞬開いてしまうので、
全画面インテントの無い仮の通知を出してすぐに止める。

既定のアラーム音が読めないとき (着信音の保存先がロック解除前で読めない等) は、
`ToneGenerator` の電子音を `STREAM_ALARM` で鳴らす。無音にはしない。

### 一覧ウィジェット

`RemoteViewsService` によるコレクションは使わず、行を `addView` で並べる。入りきらない分は
「他 N 件」にまとめる。スクロールはできないが、行ごとの ON/OFF ボタンに普通の PendingIntent が
使えるので、仕組みが単純になる。

ウィジェットには「あと N 分」を出さない。ウィジェットは時間とともに自動では描き直されないので、
相対表示はすぐ古くなる (エミュレータで 9 時間放置して確認した)。次のアラームは「明日 7:00」のような
絶対時刻で出す。「今日 / 明日」は日付が変わると古くなるが、`ACTION_DATE_CHANGED` は Android 8 以降
マニフェストの receiver に届かない。そこで毎日 0:00:01 に非 wakeup の `RTC` アラームを張り、
両方のウィジェットを描き直す。鳴らすものではないので、寝ている間に過ぎても次に起きたときに届けばよい。

ボタンの色は tint で付ける。tint は下地の色のアルファに掛かるので、半透明の下地に tint すると薄くなりすぎる。
tint するときは不透明な下地 (`bg_widget_pill`) に差し替えてから色を付ける。

### アラームタイルとの関係

アラーム一覧の画面は `SHOW_ALARMS` も受ける。アラームタイルの「開き先」でこのアプリを選べば、
ここに直行する。`AlarmClock` の javadoc に従い、受け口は `SET_ALARM` で保護した。
自動判定 (`Alarms.explicit`) ではこのアプリを選ばない。これまでどおり Galaxy の時計アプリが開く。

## 9. 画面構成

最初の `MainActivity` は「権限を付けるためのセットアップ画面」で、そこへタイマーやアラームの
設定を足し続けた結果、カードが縦に並ぶだけで「アラームを掛ける」「タイマーを始める」に辿り着けない
画面になっていた。そこで次の形に分けた。

- **ホーム** (`MainActivity`): アラーム / タイマー / ツールと設定 の 3 枚。説明文は置かない。
  タイマーのカードには操作パネル (`TimerPanel`) をそのまま置き、ホームから開始・延長・停止できる。
  鳴動の許可が足りなければ上に注意書きを出す (`RingPermissions`)
- **アラーム** (`AlarmListActivity`)、**タイマー** (`TimerActivity`): 使う画面。鳴り方の設定はそれぞれの画面の下に置く。
  ウィジェットや通知からの「開く」はここに来る
- **ツールと設定** (`ToolsActivity`): 旧セットアップ画面。鳴動の許可、タイルの状態と権限、
  ウィジェットの見た目、タイルの追加。権限不足のタイルをタップしたときの行き先

`TimerPanel` はホーム (compact) とタイマー画面で同じクラスを使う。compact では開始ボタンを 1 行ぶん
(先頭 4 つ) に絞り、延長ボタンも 1 つにする。

### 直した操作の矛盾

- **スイッチは「鳴る予定があるか」** (`Alarm.isActive`)。1 回きりのアラームは発火時に OFF になるので、
  スヌーズ中に `enabled` をそのまま出すと OFF に見えるのに鳴る。しかも ON にするとスヌーズが消えていた。
  一覧もウィジェットもスヌーズ中は ON に見せ、切ればスヌーズも取り消す
- **鳴動画面は戻るで閉じない。** 閉じると鳴ったまま画面だけ消えて、通知を探す羽目になる。
  targetSdk 36 では `onBackPressed()` が呼ばれないので、`OnBackInvokedDispatcher` に何もしないコールバックを
  登録して戻るを飲み込む (`enableOnBackInvokedCallback` も明示)
- **編集で保存しても ON/OFF を勝手に変えない。** 新規と、時刻や曜日を変えたときだけ ON にする。
  ラベルだけ直したときは触らない
- **ウィジェットの ON/OFF は本物の `Switch`。** 「ON」と書いたボタンは「今 ON」なのか「押すと ON」なのか読めない。
  API 31 から RemoteViews で `Switch` が使え、`setCompoundButtonChecked` と `setOnCheckedChangeResponse` で動く
- **一覧ウィジェットの詰め方。** 「他 N 件」の行は本来の行より低いのに同じ高さで数えていたため、
  3×2 で 3 件あると 1 件しか見えなかった。全部入るならそのまま、入らなければ「他 N 件」ぶんを引いた残りに詰める
- **曜日ボタン**は既定の `ToggleButton` だと下線の色しか変わらない。丸い塗りつぶしの selector に差し替えた

### 鳴動の通知に `setOnlyAlertOnce` を付けてはいけない

前景サービスの通知は状態が変わるたびに出し直すので、そのたびにヘッドアップが鳴らないよう
`setOnlyAlertOnce(true)` を付けていた。すると Android 16 のエミュレータで、画面オフ中に
全画面インテントが発火しなくなった。`dumpsys notification` で通知レコードに `SILENT` フラグが付き、
初回の投稿なのに「鳴らさない通知」として扱われていた。外したら元どおり画面が点いて鳴動画面が開く。
出し直しで再アラートしても、全画面インテントは表示中なら二重には開かないので実害はない。

## 9.5 X の共有リンクの横取り

Web ページの「X でポスト」ボタンは、X 専用の仕組みではなく `https://twitter.com/intent/tweet?text=…&url=…` を開いているだけ。
ここに来る文言を Android の共有メニュー (ACTION_SEND, text/plain) に渡し直す。専用の画面は作らず、Web の Share ボタン
(`navigator.share`) と同じ振る舞いにした。共有先の選び方を自前で持たずに済み、X も共有メニューに出るので逃げ道が残る。

**受け口は画面を持たない** (`XShareActivity`, `Theme.NoDisplay`)。受け取ったら次の Activity を開いてすぐ閉じる。

**開き先はユーザーに選んでもらう。** `x.com` / `twitter.com` は X アプリが App Links で確認済みの開き先になっている
(Android 12 以降)。このアプリはドメインの持ち主ではないので `autoVerify` は通らない。ユーザーが「デフォルトで開く」で
ドメインを選ぶと (`DOMAIN_STATE_SELECTED`)、そこで初めてこのアプリに来る。状態は `DomainVerificationManager` で読み、
設定画面は `ACTION_APP_OPEN_BY_DEFAULT_SETTINGS` で直接開く。エミュレータでは
`pm set-app-links-user-selection` で同じ状態にして確かめた。

**共有以外のリンクも受けて渡し直す。** ドメインをこのアプリに切り替えると、投稿やプロフィールのリンクも X アプリでは
開かなくなる (確認済みの開き先でなくなった X は選ばれず、ブラウザに回る)。そこで intent-filter はパスで絞らずに
X のリンクをすべて受け、共有以外は `setPackage("com.twitter.android")` で X を明示して渡す。パッケージを指定した
Intent は確認済みかどうかに関係なく開ける。X が無ければ既定のブラウザを明示する。明示しないと自分に戻ってくる。

組み立ては X の投稿画面と同じ順で `本文 URL #タグ via @via`。`hashtags` はカンマ区切り。本文に URL が含まれていれば重ねない。
古い形式の `/home?status=` も受ける。`related` など投稿文に関係しないパラメータは捨てる。

## 10. デザインテーマ

凝ったものにはしない。システムの部品と色をそのまま使い、決まった数の値だけで組む。
新しい画面を足すときも、ここにない値は使わない。必要になったら先にここへ足す。

### 色

アプリ画面の色はすべて、壁紙から作られるシステムの動的カラー (Material You) から取る
(`@android:color/system_*_light` / `_dark`、API 34 から)。配色を自分で決めないので端末に馴染み、
ダークモードにも追従する。`colors.xml` に役割の名前で置き、レイアウトとコードはその名前だけを使う。

| 役割 | 使う場所 |
| --- | --- |
| `bg` | 画面の背景 |
| `surface` | カード |
| `surface_high` | カードの中に置く欄 (コード欄) |
| `on_surface` | 見出し、時刻、強調する 1 行 |
| `on_surface_variant` | 本文、ラベル、補足 |
| `outline` | 枠線 (曜日ボタンの未選択など) |
| `primary` / `on_primary` | 主ボタン、選択中の曜日、スイッチやチェックの選択色、ホームのカードのアイコン |
| `secondary_container` / `on_secondary_container` | 通常のボタン |

状態の色 (`status_ok` / `status_warn` / `status_ng`) だけは意味が決まっているので固定値。
表示幅を制限して開いたときの左右の余白 (`backdrop`) も、レターボックスなので端末のテーマに関係なく黒。
ウィジェットはホーム画面アプリ側の背景テーマ設定 (`WidgetStyle`) で色を切り替えるので、この仕組みとは別。

### 余白

4dp 刻みの 6 段階だけ (`dimens.xml`)。レイアウトに dp を直接書かない。

| 名前 | 値 | 使う場所 |
| --- | --- | --- |
| `space_xs` | 4dp | ラベルと入力欄の間、隣り合うボタンの間 |
| `space_s` | 8dp | 同じまとまりの中の行と行 |
| `space_m` | 12dp | カードとカードの間、入力欄のまとまりの間 |
| `space_l` | 16dp | 画面の端、カードの内側 |
| `space_xl` | 24dp | 大きな区切り (鳴動画面の外周など) |
| `space_xxl` | 48dp | 鳴動画面で時刻とボタンを離すとき |

横に並べて等分するボタンは `gappedWeight()` (Ui.kt) で作り、隣と `space_xs` 離す。

### 角丸

- カード、警告の帯: `radius_card` (20dp)
- カードの中の欄: `radius_inner` (12dp)
- ボタン: 完全な丸 (ピル型)
- 曜日ボタン: 円

### 文字

役割で 6 段階。時刻や残り時間のように大きく見せる数字だけは画面ごとに決めてよい。

| スタイル | サイズ | 使う場所 |
| --- | --- | --- |
| `ScreenTitle` | 26sp (medium) | 画面の見出し |
| `CardTitle` | 18sp (medium) | カードの見出し |
| `Lead` | 16sp | 目立たせたい 1 行 (次のアラームなど)。`StatusLine` もこの大きさ |
| `Body` | 14sp | 本文、説明 |
| `FieldLabel` | 12sp (medium) | 入力欄の直前のラベル。上 `space_m`、下 `space_xs` |
| `Caption` | 12sp | 補足 |

`Body` の余白を上書きしてラベル代わりにしない。ラベルには `FieldLabel` を使う。

### ボタン

テーマの既定を `Button.Tonal` にしてあり、何も指定しなければ通常のボタンになる。

| スタイル | 見た目 | 使う場所 |
| --- | --- | --- |
| `Button.Filled` | `primary` の塗り | 1 画面に 1 つだけ。いちばんやりたい操作 (追加、保存、停止) |
| `Button.Tonal` | 淡い塗り | ふつうの操作。既定 |
| `Button.Text` | 文字だけ | キャンセル、削除、補助的な選択 (平日 / 毎日 / 1 回だけ) |
| `Button.*.Large` | 高さ 64dp | 鳴動画面のスヌーズと停止、タイマー画面の開始 |

高さは最低 48dp (`touch_min`)。影は付けず、英字を大文字にしない。

## 11. プロジェクト構成

```
app/src/main/
├── AndroidManifest.xml          権限宣言 / <queries> / TileService 3 つ / ウィジェット 4 つ
├── java/net/shino3/qsmultitools/
│   ├── Features.kt              UsbDebug / ScreenTimeout / Alarms / Freeform / AutoWidthLimit の判定と操作。UI を持たない
│   ├── BaseTileService.kt       タイル共通処理 (状態反映、activity 起動、ロック解除、トースト)
│   ├── UsbDebugTileService.kt
│   ├── ScreenTimeoutTileService.kt
│   ├── AlarmTileService.kt
│   ├── NextAlarmWidgetProvider.kt  次のアラームウィジェット
│   ├── WidgetAppearance.kt      ウィジェットのテーマ / 枠線 / 文字サイズ計算
│   ├── AppShortcut.kt           ショートカットの設定 / アプリ一覧 / アイコン
│   ├── AppShortcutWidgetProvider.kt
│   ├── AppShortcutConfigActivity.kt  ショートカットの設定画面
│   ├── WidthLimit.kt            表示幅の制限の比率と、狭めたあとの範囲の計算 (純関数)
│   ├── WidthLimitActivity.kt    幅を狭めたウィンドウで開く。左右の余白になる黒い画面
│   ├── WidthLimitAppsActivity.kt  表示幅を制限するアプリと、自動適用の切り替え
│   ├── WidthLimitAccessibilityService.kt  対象アプリが全画面で開かれたら幅を狭めて開き直す
│   ├── Timer.kt                 タイマーの状態と操作 / 設定 / 通知
│   ├── TimerReceiver.kt         ボタン・発火・再起動の受け口
│   ├── RingService.kt           鳴らしている間だけ動く FGS (アラームとタイマーで共用)
│   ├── Alarm.kt                 アラームのデータ / 保存 / 張り方 / 設定 / 通知
│   ├── AlarmReceiver.kt         発火・スヌーズ・停止・ON/OFF・再起動・時刻変更の受け口
│   ├── AlarmListActivity.kt     アラーム一覧と鳴り方の設定
│   ├── AlarmEditActivity.kt     追加・編集
│   ├── AlarmRingingActivity.kt  鳴動画面 (スヌーズ / 停止)
│   ├── AlarmWidgetProvider.kt   アラーム一覧ウィジェット
│   ├── Storage.kt               ロック解除前でも読める保存領域
│   ├── TimerRingingActivity.kt  完了画面 (停止 / 延長)
│   ├── TimerWidgetProvider.kt   タイマーウィジェット
│   ├── Ui.kt                    edge-to-edge の inset 処理
│   ├── MainActivity.kt          ホーム (アラーム / タイマー / ツールと設定)
│   ├── TimerActivity.kt         タイマー画面
│   ├── TimerPanel.kt            タイマーの操作パネル (ホームとタイマー画面で共用)
│   ├── RingPermissions.kt       鳴動に必要な 3 つの許可の判定
│   ├── XShare.kt                X の共有リンクの解析と組み立て、渡し直し先、ドメインの状態
│   ├── XShareActivity.kt        X のリンクの受け口 (画面なし)
│   └── ToolsActivity.kt         ツールと設定 (旧セットアップ画面)
└── res/                         XML レイアウト、vector drawable、文字列
app/src/test/                    純関数の単体テスト (JUnit)。WidthLimitTest / AutoWidthLimitTest
```

方針として次を守っている。

- 依存ライブラリはゼロ。`android.app.Activity` と XML レイアウトだけで組む。
  AndroidX も Compose も入れない。JUnit だけは純関数の単体テスト (`app/src/test`) のために
  `testImplementation` で入れてある (APK には入らない)
- 状態判定のロジックは `Features.kt` に集約し、タイルと「ツールと設定」の両方が同じものを見る
- 権限や端末差で失敗しうる箇所は全て `runCatching` で包み、アプリが落ちないようにする
- targetSdk 35 以降は edge-to-edge が強制される。DeviceDefault のアクションバーは本文に
  重なってしまうので、アクションバーは使わず、見出しは画面の中に置いて
  `padForSystemBars()` で inset を padding にする
- 設定を書いたら必ず読み戻して確認する
- タイルは通常モード。バインドされるのはクイック設定パネルの表示中だけで常駐しない
