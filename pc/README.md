# 紗奈解題助手 SanaSolver — PC 版

1A2B 解題器 Windows 版：設定題目（位數 3~6、是否可重複、首位可否為 0），
輸入歷史紀錄（猜測 + A/B），用候選淘汰 + 熵最大化算出候選數量與建議下一猜。
支援螢幕截圖離線 OCR、貼上圖片（Ctrl+V）、拖放圖片、貼上文字匯入，
緊湊視窗可永遠置頂，浮在 Discord / 遊戲旁邊用。
破譯核心邏輯與 Android 版一致；珍寶試算與檢查更新目前只有 Android 版（1.1.1）。

> **beta 說明（1.0.0-beta.1）**：本版尚未在實體 Windows PC 上實測。
> 已用單元測試、本機 OCR 管線測試，以及 GitHub Actions Windows runner
> 建置 + 打包後 exe 自我測試（`--self-test`）降低風險，但不保證沒有 bug。
> 遇到問題請開 issue，附上程式內「OCR 除錯區」的原始文字會很有幫助。

## 使用步驟

1. 下載 `SanaSolver-PC-*-portable.exe` 直接執行，免安裝（portable 版）。
   exe 未經程式碼簽名，Windows SmartScreen 可能跳出警告：
   點「其他資訊」→「仍要執行」。
2. 設定題目：位數、可否重複、首位可否為 0。
   改位數或可否重複會清空舊紀錄；首位 0 改不可時只移除首位為 0 的紀錄。
3. 按右上角「置頂」可讓視窗永遠浮在最上層，方便邊看遊戲邊解題。
4. 匯入紀錄（三種方式，結果都會先進「待確認區」核對）：
   - **截圖識別**：視窗會短暫隱藏，擷取全部螢幕畫面做 OCR，
     識別到的紀錄（如「123 → 0A1B」或表格列「1 012 1 0」）列在待確認區，
     讀錯的逐筆刪除，按「套用全部」才加入計算。已套用過的會自動略過並顯示筆數。
   - **貼上 / 拖放圖片**：先用系統截圖工具截下紀錄畫面，回程式按 Ctrl+V，
     或把圖片檔拖進視窗。
   - **貼上文字**：把紀錄文字貼進欄位按「解析文字」。
   也可以在「歷史紀錄」區手動新增/刪除/清空。
5. 畫面顯示候選數量與建議下一猜，可一鍵複製；候選 ≤30 時全部列出（點一下複製）。
   有待確認紀錄未套用時不給建議，避免重複猜已猜過的數字。
   候選變 0 表示紀錄互相矛盾（OCR 讀錯或輸入錯誤），刪掉錯的那筆。
6. OCR 漏看時可展開下方「OCR 除錯區」看原始辨識文字；
   也可以捲動紀錄畫面再識別一次，待確認紀錄會累積合併不覆蓋。

## OCR 說明

- OCR 引擎為 Tesseract.js（WebAssembly 版 Tesseract），eng 語言資料隨程式打包，
  **完全離線執行，執行期不下載任何東西、不連網、不收集資料**。
- 辨識走三路聯集（原圖 / 2 倍放大 / 2 倍放大二值化），
  同一猜測讀到不同 A/B 時以出現在幾路投票，平手保留全部並標記「衝突」讓你刪錯的。
- 支援格式：「123 → 0A1B」「123 0A1B」「123：1A2B」與表格列「1 012 1 0」等
  （第五人格「破譯記錄」）；倒數計時（02:31）、剩餘次數（6/10）不會誤解析。
- 畫面文字太小、字體特殊或被遮擋時可能漏看，待確認區務必核對再套用。

## 已知限制

- **beta，未經實體 PC 實測**：截圖、置頂、貼上圖片等 Windows 實機行為
  只經過 CI 冒煙測試（核心邏輯 + OCR 引擎），實際使用可能有未預期的 bug。
- **未簽名 exe**：SmartScreen 會跳警告（見使用步驟 1）。程式碼簽名憑證需另外購買，
  本專案未包含。
- **多螢幕**：截圖識別會擷取全部螢幕並逐一 OCR，紀錄在任何一個螢幕上都讀得到；
  代價是螢幕越多辨識越久。暫不提供選單一螢幕。
- **全螢幕獨佔的遊戲**可能截不到畫面或截到黑畫面，建議遊戲改視窗化/無邊框視窗，
  或改用系統截圖貼上圖片。
- OCR 只打包英文/數字語言資料（紀錄只需要數字與 A/B），中文標題讀不到是正常的，
  不影響紀錄解析。
- portable exe 體積較大（Electron 應用，約 100MB 以上），啟動比原生程式慢一點。

## 隱私

- 不連網、不收集資料、沒有遙測。截圖只在按下「截圖識別」時擷取並在本機 OCR，
  不儲存、不上傳。
- 設定與歷史紀錄只存在本機（localStorage），清除方式：程式內清空紀錄，
  或刪除 `%APPDATA%\SanaSolver` 資料夾。

## 技術選型

選 **Electron + Tesseract.js**，理由與取捨：

| 路線 | OCR 離線打包 | Windows exe 建置 | 核心邏輯本機測試 | 取捨 |
|---|---|---|---|---|
| **Electron + Tesseract.js（採用）** | 語言資料與 wasm 引擎隨包打包，使用者免安裝任何東西 | electron-builder 在 GitHub Actions windows-latest 直接建 portable exe | 核心是純 JS，Linux 上 `node --test` 直接跑 | exe 體積大、啟動較慢 |
| Python + PyInstaller | 需另外打包 Tesseract 原生執行檔與語言資料，路徑處理易踩雷 | 需在 Windows 上打包（CI 可做） | Python 核心可測，但要從 Java 邏輯重寫一份 | OCR 打包風險最高 |
| .NET（WinUI/WPF） | Windows 內建 OCR 依賴系統語言套件，使用者環境不一；第三方 Tesseract 需原生 dll | 只能在 Windows 建置，本機完全無法驗證 | 核心要重寫 C# 版 | 本機零驗證，風險高 |

Electron 版的核心 solver/parser 是從 Android 版 Java 邏輯逐條移植的純 JS 模組
（`src/core/`），與 UI 分離，單元測試覆蓋開局建議、已知局例、衝突投票等行為。

## 本機開發與建置

需要 Node.js 18 以上（CI 使用 22）。

```bash
npm ci            # 安裝依賴（依 package-lock.json）
npm test          # 單元測試（核心 solver / parser）
npm run self-test # 自我測試：核心邏輯 + OCR 引擎初始化與辨識（不開 UI）
npm start         # 啟動程式（開發模式）
npm run dist:win  # 建置 Windows portable exe 到 dist/（建議在 Windows 或 CI 跑）
npm run pack:dir  # 只打包未封裝目錄（驗證檔案齊全用）
```

打包後的 exe 也支援自我測試模式（CI 冒煙測試用，不開 UI，失敗 exit code 非 0）：

```powershell
.\SanaSolver.exe --self-test
```

專案結構：

```
src/core/       解題與解析核心（純 JS，有單元測試）
src/main/       Electron 主行程（視窗、截圖、影像前處理、OCR、自我測試）
src/renderer/   繁體中文 UI
src/assets/     圖示與 OCR 自我測試圖
tests/          單元測試（node --test）
scripts/        自我測試 / OCR 煙霧測試 / 資產產生腳本
.github/        GitHub Actions：Windows 建置 + 冒煙測試 + tag 發布 Release
```

## 發布到 GitHub

1. 在 GitHub 建立新 repo（例如 `SanaSolver-PC`），把本專案內容推上去
   （專案根目錄即 repo 根目錄，workflow 路徑才會正確）。
2. push 後 GitHub Actions 會自動在 windows-latest 上跑單元測試、建置 portable exe、
   對打包後的 exe 跑 `--self-test` 冒煙測試，並把 exe 上傳為 workflow artifact，
   可在 Actions 頁面下載驗證。
3. 要正式發布：打 tag 推送，Actions 會自動建立 Release 並附上 exe。

   ```bash
   git tag v1.0.0-beta.1
   git push origin v1.0.0-beta.1
   ```

### 與 Android 版一起發布的建議

- **分開兩個 repo**（最省事）：Android 一個、PC 一個，各自的 CI 與 Release 互不干擾，
  使用者下載時也清楚。README 互相連結即可。
- **同一個 repo**：放 `android/` 與 `pc/` 兩個子資料夾。
  注意本專案的 workflow 假設專案在 repo 根目錄，搬進 `pc/` 後需在 workflow 加
  `defaults.run.working-directory: pc` 並調整 artifact 路徑前綴。
- **無論哪種，絕對不要把 Android 的 keystore 與密碼檔上傳到 GitHub**
  （`*.keystore`、`keystore-password.txt`、`local.properties` 等）。
  本專案 `.gitignore` 已涵蓋 `*keystore*`、`*password*`、`*secret*`、`*token*`、
  `.env*`、`node_modules/`、`dist/` 等，但推 Android 專案前請再人工檢查一次
  `git status`，確認沒有機密檔案被加入。keystore 一旦公開，簽名就等於外洩，
  覆蓋更新的信任鏈會被破壞。

## 授權

本專案尚未附授權條款（LICENSE）。公開發布前請自行決定授權方式
（例如 MIT）並加上 LICENSE 檔案；未加授權時，法律上預設為保留所有權利。
第三方元件授權：Electron（MIT）、Tesseract.js（Apache-2.0）、
Tesseract 語言資料（Apache-2.0）。
