# 紗奈解題助手（SanaSolver）

Android App，兩個分頁（主畫面與懸浮窗都有，記住上次停留分頁）：

- **破譯助手**：1A2B 解題器，設定題目（位數 3~6、是否可重複、首位可否為 0），
  輸入歷史紀錄（猜測 + A/B），用候選淘汰 + 熵最大化算出候選數量與建議下一猜。
- **珍寶試算**（1.1.0 新增）：第五人格精華歐非單池計算，公式與網頁版
  app.ciyun.uk/idv 相同（稀有度40%＋不重複效率30%＋收集進度30%，
  不重複留空只算稀有度）。五種池別、保證不重複自動推導、
  舊賽季總件數鎖定稀世 45／奇珍 210、已收集完畢勾選、本機歷史最近 20 筆。

支援懸浮窗 + 螢幕截圖 OCR（ML Kit 離線辨識，含中文模型），
在遊戲畫面上直接識別破譯紀錄解題，或識別珍寶彙總句
「已開啟X件，共獲得Y件稀世道具和Z件奇珍道具」自動填入試算（先待確認、套用才填）。

## 使用步驟

1. 安裝 APK 後開啟 App。
2. **步驟 1：懸浮窗權限** — 按「開啟懸浮窗權限設定」，允許顯示在其他應用程式上層。
3. **步驟 2：螢幕擷取授權** — 按「啟動螢幕擷取授權」，在系統對話框選「整個螢幕」再按「立即開始」；不要選單一 App，選單一 App 切換畫面後授權會失效。
   （每次重新開機或關閉擷取後需重新授權；通知列會顯示擷取進行中。）
4. 設定題目：位數、可否重複、首位可否為 0（第五人格每日任務是 3 位數，依題目規則設定）。
5. 按「開啟懸浮窗」，切到遊戲畫面，點雲朵 ☁️ 展開面板。
6. 面板按「📷 截圖識別」：App 會隱藏面板截一幀畫面做 OCR，
   識別到的紀錄（如「123 → 0A1B」）會先列出讓你確認，按「套用」才加入計算。
7. 面板會顯示候選數量與建議下一猜；也可手動新增/刪除紀錄、清空重來，
   按「⚙ 設定」可直接在面板改位數/可否重複/首位可否 0（改規則會清空舊紀錄）。
8. 用完把雲朵泡泡（或展開的面板）拖到畫面底部中央，刪除目標變紅時放開即可關閉；
   不在目標內放開不會關閉。也可回主畫面按「關閉懸浮窗與擷取」。

主畫面也能直接手動輸入紀錄解題，不開懸浮窗也能用。
珍寶試算在主畫面分頁用數字鍵盤輸入，懸浮窗分頁點欄位用內建鍵盤輸入
（⌫ 刪到空＝留空、「清欄」清目前欄位），兩邊共用同一份輸入與結果；
懸浮窗按「📷 截圖識別」會隱藏面板截圖、中文 OCR 讀彙總句與池別錨點
（金紋/綠紋/白紋大觸→傑克精華、單一明確池名優先、「精華積分」在無單一
明確池名時→一般賽季，
判斷不出池別時保留目前池別並提示確認，不亂猜）。

## 注意事項

- OCR 辨識格式支援「123 → 0A1B」「123 0A1B」「123：1A2B」與表格列「1 012 1 0」等；
  畫面文字太小或字體特殊時可能辨識不到，可手動輸入。
- 候選變 0 表示紀錄互相矛盾（OCR 錯字或輸入錯誤），檢查後刪掉錯的那筆。
- 不收集資料，OCR 模型內建離線運作，不會上傳畫面。
  INTERNET 權限只用於主畫面「檢查更新」：使用者點按鈕時才連 GitHub
  （api.github.com/repos/ciyun415/Sana-Solver/releases/latest）查最新版本，
  不自動/背景檢查，其餘功能完全離線。
  （含 ACCESS_NETWORK_STATE 是 ML Kit 元件宣告需要。）
- 只支援 ARM 手機（arm64-v8a / armeabi-v7a），x86 模擬器無法使用 OCR。
- 螢幕擷取授權依 Android 規定每次啟動都要使用者確認，無法背景自動取得。

## 建置

不用 Gradle（daemon 在建置沙盒跑不起來），手工建置：

```bash
python3 fetch-deps.py   # 下載 ML Kit 等依賴 AAR 到 deps/（只需一次）
./build.sh              # aapt2 -> javac -> d8 -> zipalign -> apksigner
```

產出 `~/workspace/your_files/SanaSolver-1.1.1.apk`（版本號寫在 build.sh 與 app/build.gradle）。
簽名用本專案專用 keystore（`sana-solver.keystore`，留在專案根目錄、勿公開），
與清理助手、TRIO 的金鑰完全分開；覆蓋更新必須用同一把金鑰。

手工合併說明：AAR 的 classes/res/assets/jni 由 build.sh 合併；
ML Kit 等元件的 manifest 條目手工寫在 `app/src/main/AndroidManifest.xml`。
排除 appcompat（執行期用不到）；transport-backend-cct 不可排除（見 1.0.3）。
中文 OCR 用 com.google.mlkit:text-recognition-chinese:16.0.1（bundled 離線模型），
fetch-deps.py 已列入，deps/ 需有 text-recognition-chinese 與
play-services-mlkit-text-recognition-chinese 兩個 AAR。

## 測試

純邏輯單元測試（公式 parity 向量由網頁版 JS 公式以 node 產生）：

```bash
JDK=$HOME/workspace/trio-android/tools/jdk
mkdir -p /tmp/solver-test-classes
$JDK/bin/javac -encoding UTF-8 -d /tmp/solver-test-classes \
  app/src/main/java/uk/ciyun/sanasolver/LuckCalculator.java \
  app/src/main/java/uk/ciyun/sanasolver/LuckOcrParser.java \
  app/src/main/java/uk/ciyun/sanasolver/Solver.java \
  app/src/main/java/uk/ciyun/sanasolver/OcrParser.java \
  app/src/main/java/uk/ciyun/sanasolver/UpdateChecker.java \
  tests/LuckCalculatorTest.java tests/LuckOcrParserTest.java tests/OcrParserTest.java \
  tests/UpdateCheckerTest.java
for t in LuckCalculatorTest LuckOcrParserTest OcrParserTest UpdateCheckerTest; do
  $JDK/bin/java -Dfile.encoding=UTF-8 -cp /tmp/solver-test-classes $t | tail -1
done
```

## 1.0.2 修復（庫咪第五人格實機回報）
- OCR 支援「破譯記錄」表格格式：每列「序號? 猜測 ○數 △數」（如「1 012 1 0」），
  用 OCR 座標分組同列解析；倒數計時、剩餘次數、數字鍵盤不會誤解析。
  截圖識別前先隱藏整個懸浮窗並等新幀，避免面板擋住紀錄；確認區可逐筆刪除讀錯的。
- 懸浮窗可移動：雲朵泡泡與面板標題列都可拖曳，位置夾在螢幕內並記住；
  面板改緊湊排版，標題列「放大/縮小」切換小（238dp）/中（302dp）。
- 懸浮窗不搶輸入焦點（FLAG_NOT_FOCUSABLE），其他 App 系統鍵盤可正常開啟；
  面板手動輸入改內建數字小鍵盤（點猜測/A/B 欄位顯示，輸入自動跳下一欄）。

## 1.0.1 修復
- 懸浮窗改前景服務（specialUse），避免切到遊戲被系統殺掉；開啟成功/失敗都有狀態文字與 Toast，不再假報成功。
- OCR 初始化改為按「截圖識別」時才做，初始化失敗不影響懸浮窗顯示。

## 1.0.3 修復（OCR 初始化失敗 + 開局建議 651 執念）
- 根因：build.sh 排除 transport-backend-cct，ML Kit 初始化載入
  com.google.android.datatransport.cct.CCTDestination 時 NoClassDefFound。
  已取消排除並在 manifest 補 backend 註冊 meta-data（無 INTERNET，遙測不上傳）。
- fetch-deps.py 版本衝突改取最高版（舊先到先贏造成 androidx core 1.2 /
  lifecycle 2.0 / kotlin-stdlib 1.3.41 偏舊）；補註解庫與 BOM 管理漏掉的
  lifecycle-common/viewmodel/livedata-core、emoji2、core-common；
  AAR 巢狀 libs/*.jar 一併入 dex；Google 內部未公開註解補 stub 定義。
- 新增 check-dex.py，build.sh 最後一步強制檢查 dex 引用類別完整性，
  缺類別建置直接失敗。1.0.3 結果：defined 8792 / referenced 9715，缺 0。
- OCR 失敗 Toast 改長顯示並含例外完整類別名。
- 開局無紀錄建議改固定 012（可重複 4 位以上 0012…），不再抽樣同分選到 651；
  已猜過的數字永遠不再建議，抽樣種子隨歷史變化。

## 1.0.5 追加（懸浮窗直接改設定）
- 面板「⚙ 設定」展開緊湊設定列：位數 3/4/5/6、可否重複、首位可否 0，
  不用回主畫面；與主畫面共用同一份 AppState，即時生效並持久化同步。
- 改位數或可否重複會清空全部舊紀錄並在面板提示筆數；
  首位 0 改不可時只移除首位為 0 的紀錄。設定列預設收合不擋畫面。

## 1.0.6 改進（OCR 漏看，庫咪 Discord 深淵實測）
- 四路 OCR（原圖/左裁放大/左裁對比/左裁二值）全部聯集合併去重，
  不再只取裁切路或原圖；同猜測不同 A/B 以出現在幾路投票，
  明確多數只留多數、平手保留全部並標記 ⚠衝突讓使用者刪錯的。
- 待確認區只顯示新紀錄，已套用的略過並標示略過筆數；
  有待確認未套用時建議區改提示先套用，不再重複建議已猜過的數字。
- 累積識別：多次按識別待確認累積合併不覆蓋（捲動歷史分次補齊），
  「取消清空」清掉待確認；解析筆數少時提示可能漏看、可捲動再識別累積。

## 1.0.7 修復（螢幕擷取權限狀態不一致，庫咪實測）
- 根因：舊版以服務/projection 物件還在判斷已授權，單一 App 授權切換
  App 後 token 失效、投影停止，主畫面沒收到通知仍顯示已授權，
  懸浮窗卻截不到圖，兩邊狀態不一致。
- 權限狀態改以實際可用為準：MediaProjection.Callback.onStop、截圖
  無新幀、resize 失敗都立刻清狀態並通知主畫面與懸浮窗同步；
  不持久化授權旗標，重啟 App 一律需重新授權（服務還活著除外）。
- 截圖等不到新幀不再回退舊幀（單一 App 失效畫面凍結，舊幀會 OCR
  到過期紀錄），直接判定失效提示重新授權。
- 懸浮窗失效時面板顯示警告與「回主程式重新授權」按鈕，跳回主程式
  直接開系統授權對話框；主畫面授權卡片失效後自動重新出現，
  引導文字提醒選「整個螢幕」不要選單一 App。
- 重新授權時舊投影 callback 以世代編號隔離，不會把新授權一起停掉。

- 追加無障礙截圖：主畫面「開啟無障礙設定」啟用一次後，懸浮窗截圖
  走 AccessibilityService.takeScreenshot（Android 11+），不用每次
  MediaProjection 授權；無障礙失敗自動改走 MediaProjection 備援。
  服務宣告 canTakeScreenshot、canRetrieveWindowContent=false，
  只在按識別時截圖離線 OCR，不讀畫面內容、不收集資料；
  截圖有 1 秒冷卻（系統頻率限制）。

## 1.1.0 新增（珍寶試算分頁）

- 主畫面與懸浮窗面板頂部加分頁「破譯助手｜珍寶試算」，記住上次停留分頁，
  兩邊共用同一份珍寶輸入/結果（LuckState），權限卡與懸浮窗開關兩分頁共用。
- 珍寶試算單池：五種池別（一般賽季稀世 0.7%、其餘 0.5%，奇珍皆 2.5%）、
  抽數/稀世/奇珍、稀世/奇珍總件數與不重複件數（選填留空）、
  「完全解鎖前不會重複」開關（深淵/記憶珍寶固定保證、不重複自動推導唯讀）、
  已收集完畢稀世/奇珍勾選；輸入即時計算總分＋標籤（歐皇/偏歐/普通/偏非/非酋）
  ＋稀有度/不重複效率/收集進度拆解，數字不合法顯示警告不給分。
  公式精確移植網頁版 poolScoreSplit（LuckCalculator），parity 測試 40 組向量全過，
  含庫咪實測深淵 59 抽 0 稀世 2 奇珍 = 52 分。
- 懸浮窗珍寶分頁截圖識別：新增 ML Kit 中文離線模型
  （text-recognition-chinese，APK 約 +0.7MB、仍無 INTERNET 權限），
  原圖/右上裁切（精華積分錨點）/對比三路 OCR，解析彙總句與池別錨點
  （LuckOcrParser），待確認套用才填入，與破譯待確認完全分開；
  讀不到抽數提示切到紀錄畫面或手動輸入。
- 本機歷史：保存紀錄存 SharedPreferences 最近 20 筆（時間/池別/抽數/稀世/奇珍/總分），
  主畫面珍寶分頁顯示、可清空；不上傳、不收集資料。
  多池計算與雲端同步仍用網頁版。
- 真機懸浮窗珍寶分頁排版與中文 OCR 識別效果待實測。

## 1.1.1（新圖示）

- App 圖示換成粉紅漸層＋白色計算機（庫咪提供圖）：邊角白色去除為透明，
  母圖只留本機、不入 repo；adaptive icon 拆成漸層背景層＋
  計算機前景層（各密度 drawable-*/ic_launcher_background/foreground.png），
  啟動器圓形/圓角遮罩下都不露白邊。舊圖示備份只留本機、不入 repo。
- 庫咪實測回報珍寶截圖識別偶爾讀不到
  數字、按鈕黏在一起。OCR 改六路循序識別（左下彙總句裁切放大約 2.5 倍
  ＋對比/二值變體、原圖、右上裁切精華積分錨點、原圖對比；直向裁底部
  30% 全寬），各路分別 parse 後逐欄投票合併（多數決、平手優先左下裁切
  路與完整三數路、衝突欄位待確認區提示、池別錨點強度優先），parser 補
  數字內空白/千分位逗號/已開啟了/拆行容忍；失敗仍可看含各路名稱的
  OCR 原始文字。懸浮窗與主畫面所有橫排按鈕/欄位加約 6dp 間距
  （分頁、標題列、破譯與珍寶 action 列、鍵盤、池別 chips、toggle 列、
  待確認套用/取消、主畫面分頁/switches/保存清空等），長標籤縮短
  （固定保證、不重複：開/關）避免截斷。真機識別率待庫咪再實測。
  補充庫咪實測失敗案例（深淵 1 稀世 5 奇珍、奇珍件數讀不出）：逐欄投票
  互補缺欄（少數路讀到的奇珍不因多數路缺失被丟掉）；parser 加奇珍後備
  比對（奇珠、5 誤讀 S／8 誤讀 B／2 誤讀 Z 的數字語境還原、奇珍道貝、
  奇珍二字漏讀時靠稀世後第二個「N件…道具」推定）；待確認區標出缺欄，
  部分讀到不整筆丟棄，套用只填有讀到的欄位、缺欄保留原輸入手動補。
- 修橫向時珍寶試算頁捲不到最底
  （面板佔滿螢幕高、底部按鈕排被切一半）。OverlayService 加
  onConfigurationChanged，轉向後重算面板高度並夾回螢幕內；
  applyPanelSize 依目前螢幕高實測固定區（面板 padding＋標題列＋
  分頁列＋鍵盤）計算可用高度，捲動區高度＝期望值與可用高度取小
  （可用低於下限時以不超螢幕為優先），面板總高不超過螢幕高減
  dp(8)。破譯頁改整頁捲動（歷史不再巢狀捲動區，期望高仍以
  歷史小 92/大 150、鍵盤開 44 計），擷取失效警告移入兩分頁
  捲動區內，設定列/警告/待確認內容增減、切分頁、鍵盤開關都重算；
  兩分頁內容底部加 dp(12) padding，捲到底最後一排按鈕完整露出。
  clampToScreen 改用量測尺寸，避免轉向後用舊高度夾錯位置。
  真機橫向捲到底仍待庫咪實測。
- 修池子主畫面保底數字誤抓（庫咪在深淵
  珍寶 X 主畫面識別，誤判一般賽季、抽數 39／稀世 1）。parser 解析數字前
  先剔除保底倒數句「再開啟X件必得…道具」與開啟按鈕「開啟1個/10個」
  （含價格數字），抽數後備「開啟N件」排除「再開啟」與後接必得，稀世/奇珍
  字後數字只允許緊鄰格式（稀世 3／稀世：3），不跨「道具開啟」抓遠處數字。
  池別錨點優先序改為傑克皮名 > 單一明確池名 > 精華積分（精華積分在主畫面
  可能是全域貨幣，只在多候選或無候選時判一般賽季），多路合併同步。
  主畫面無彙總句時不產生假待確認，偵測到保底句改提示點保底倒數旁
  小箭頭切換左下彙總顯示再識別。LuckOcrParserTest 增至 50 項。
  真機待庫咪切到彙總顯示再測。
- 修各池總件數預設（庫咪糾正：除深淵外
  大部分池是 1 金 2 紫，傑克池只有金紋大觸是金皮、綠紋/白紋大觸是紫皮）。
  預設改為一般/聯動/傑克稀世 1／奇珍 2、深淵 1／4、舊賽季鎖 45／210，
  對照集中在 LuckCalculator.defaultTotals，切池/清空/OCR 套用/初始欄位共用。
  已安裝使用者一次性遷移（luck_defaults_v2 旗標）：目前池別是一般/聯動/傑克
  且存值仍是舊預設 1/4 時自動改 1/2，深淵與舊賽季及自訂值不動，遷移後
  手動改回 1/4 不再被覆蓋。LuckCalculatorTest 新增五池預設對照測試。
  真機切池預設與遷移待庫咪實測。
- 懸浮窗改 Messenger 式拖曳刪除，
  移除面板標題列 ✕ 按鈕（縮小/收合保留，主畫面停止入口不動）。
  雲朵泡泡或面板標題列拖曳超過門檻時，畫面底部中央顯示刪除目標
  （獨立 overlay、不可觸摸不搶焦點，56dp 圓形 ✕＋「放開刪除」，
  距底部 24dp）；觸摸點進入目標中心 72dp 吸附半徑時目標變紅放大，
  此時放開才結束懸浮窗進程，拖過移開再放開或取消不刪除、照常存位置。
  拖曳中放寬面板底部夾限，橫向面板很高時標題列也拖得到底部中央，
  放開未刪除會夾回螢幕內。截圖識別與 onDestroy 都會移除刪除目標防殘留。
  真機拖曳手感待庫咪實測。
- 主畫面加「檢查更新」（庫咪需求）。
  顯示目前版本（PackageManager 讀 versionName），點按鈕才背景連 GitHub
  releases/latest（HttpURLConnection + org.json，timeout 各 8 秒，
  不自動/背景檢查、連點不重複請求、Activity 銷毀不回呼 UI）。
  版本比較抽成 UpdateChecker 純函式（去 v 前綴、逐段數字、段數補 0、
  正式版 > 同核心 beta 後綴、忽略 build metadata），UpdateCheckerTest 覆蓋。
  有新版顯示「發現新版本 vX.Y.Z（目前 1.1.1）」＋前往下載（APK asset
  連結優先、無則 Release 頁）/稍後；已最新顯示目前與 GitHub 最新版號；
  失敗顯示原因不假裝最新。新增 INTERNET 權限（僅檢查更新用），
  Manifest 與本說明同步改為誠實描述，其餘功能離線、不收集資料。
  真機點按與之後發布新版後的偵測待庫咪實測。
- 修正珍寶 OCR 提示文字（庫咪糾正：
  「獲取紀錄」是看近十條抽到的東西，不是彙總畫面；彙總句在池子主畫面
  左下，靠保底倒數旁小箭頭切換顯示）。保底提示與讀不到提示都改指引
  點小箭頭切換彙總顯示，程式註解同步。
