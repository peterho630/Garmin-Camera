# GCamera｜用 Garmin 手錶遙控 Sony 原廠相機

**v0.15.0 · Sony Xperia 1 VII（Android 16）搭配 Garmin fēnix 8 43 mm · 個人側載版**

把手機放上腳架，在 Sony 原廠相機選好鏡頭、模式和構圖。手錶按 **S** 立即拍，按 **3** 倒數三秒拍。可選擇在拍完後把縮圖傳到手錶，方便確認構圖。照片原檔由原廠相機依自身設定儲存。

[安裝與校準](#setup) · [操作速查](#controls) · [預覽與隱私](#privacy) · [故障排查](#troubleshooting) · [開發與建置](#development) · [驗證與後續](#validation)

<a id="setup"></a>

## 安裝與校準

### 兩端請一起更新到 v0.15.0

| 裝置 | 安裝檔 | 操作 |
| --- | --- | --- |
| Xperia | [GCamera-v0.15.0.apk](GCamera-v0.15.0/GCamera-v0.15.0.apk) | 直接更新同簽章舊版，保留資料與校準設定。 |
| fēnix 8 43 mm | [GCamera-fenix8-43mm-v0.15.0.prg](GCamera-v0.15.0/GCamera-fenix8-43mm-v0.15.0.prg) | 用 USB 連接手錶，把 PRG 複製到手錶的 `GARMIN/APPS`，安全退出 USB。 |

v0.15.0 新增連線識別碼。舊版手機與新版手錶混用，可能無法完成連線。APK 使用開發簽章，PRG 只針對 `fenix843mm` 建置。其他錶款、其他品牌手機及 iPhone 尚未列入本版支援範圍。

### 第一次使用

1. **確認連線。** 在 Xperia 的 Garmin Connect 完成手錶配對，開啟藍牙，確認手錶已連線。以 Sony 原廠相機為預設相機，先切到拍照模式。
2. **啟用服務。** 開啟手機 GCamera，點「無障礙服務設定」，啟用「GCamera 快門遙控」。請先閱讀下方的[權限與資料說明](#privacy)。
3. **校準快門。** 在「畫面校準 → 快門位置」選「直向」或「橫向」，將手機轉到相同方向。把藍色圓點拖到相機快門正中央，點「測試」確認能拍照，再點「儲存」。測試會實際點擊，請先對準快門。
4. **先試一次純快門。** 保持「手錶預覽」關閉，從 GCamera 點「開啟相機」。手機保持亮屏、解鎖、相機全螢幕在前景。開啟手錶 GCamera，看到 `Connected` 後按 **START**，確認手機相簿有新照片。
5. **選用拍後預覽。** 回到手機 GCamera，在「縮圖監看區」選相同方向，將藍框移到相機畫面上的最新照片縮圖（通常在左下角）。拖右下角或雙指調整大小。點「測試」檢查擷取內容，只框住照片後再「儲存」。開啟「手錶預覽」，首次使用需確認雲端傳輸說明。再按「開啟相機」試拍。

直向、橫向各有一組快門位置和縮圖框，兩種方向都要用時，請分別校準。左右兩種橫放共用同一組設定。若更換相機模式、顯示大小或更新相機後按鈕移位，請重新校準。**只用遙控快門可以略過縮圖校準。**

<a id="controls"></a>

## 操作速查

| 情境 | 觸控 | 實體按鍵或結果 |
| --- | --- | --- |
| 立即拍 | 右下橘色 **S** | **START** |
| 三秒拍 | 左下藍色 **3** | **DOWN**，倒數時有震動提示 |
| 等待或接收預覽時再拍 | 再點 **S** 或 **3** | 優先處理新照片，上一張傳輸可能中止 |
| 關閉照片 | 點螢幕任一處 | **BACK** 回到操作畫面 |
| 重看最近成功的預覽 | 待機時點錶面上半部 | 僅保留本次開啟 App 期間的最後一張成功預覽 |
| 手錶顯示 `Disconnected` | 點螢幕重試連線 | 恢復連線後再按快門 |

- **倒數與震動**　手機負責計時。倒數或快門執行中會忽略重複拍攝操作。兩次長震代表手機回報已完成點擊，預覽繪製完成另有一次短震，錯誤則為三次短震。
- **狀態膠囊**　手機可開關膠囊。預設直向靠右上、橫向靠左上，拖曳放開後依方向自動儲存位置。避免遮住快門或縮圖。
- **結束遙控**　點膠囊後在 3 秒內再點一次，或回手機按「停止遙控」。若也要關閉無障礙服務，按「停用服務」。下次使用前需重新啟用。

> `Connected` 表示手機程式曾回應連線要求。它不保證相機仍在前景、網路可用或照片已存檔。重要照片請以手機相簿為準。

<a id="privacy"></a>

## 預覽與隱私

**快門與照片走不同路徑。** 快門指令透過 Garmin Connect 和 Connect IQ 傳到手機，無須上傳影像。拍後預覽才會使用網路上的 Cloudflare 暫存服務。手錶顯示的是原廠相機的小縮圖，沒有即時取景或拍前串流。

1. GCamera 記住從「開啟相機」啟動的相機套件。無障礙服務檢查作用中視窗的套件名稱、視窗編號與螢幕鎖定狀態，再點擊校準位置。程式沒有遍歷視窗文字。切到其他 App 時應停止觸發。
2. 啟用預覽時，手機在拍攝前後擷取相機視窗，在手機上裁出框選區域並比較變化。校準的「測試」只在手機顯示擷取結果。自動預覽需 Android 14 以上。
3. 手機將偵測到的新縮圖中心裁成正方形，只上傳兩片 JPEG。原始照片和完整視窗截圖不會上傳。縮圖可能裁掉原圖邊緣，請勿用來判斷原片的完整範圍或精細對焦。
4. 手錶取得短效連結，依序下載、拼圖並顯示。成功預覽只留在手錶記憶體，關閉 App 後不寫入照片檔。手機上的原始照片照常保留。

**持有有效連結的人可以查看對應圖片分片。** 服務預設每片 180 秒後失效，實際期限由伺服器設定。手機收到顯示確認後目前不會立即要求刪除。請勿分享含完整連結、權杖或私人縮圖的截圖及紀錄。不希望影像經雲端時，請關閉「手錶預覽」。

<a id="troubleshooting"></a>

## 故障排查

先關閉手錶預覽拍一張，在手機確認是否新增照片。若已拍到，就先檢查縮圖和網路，避免反覆按快門造成重複拍攝。

| 畫面或現象 | 先檢查什麼 |
| --- | --- |
| `Disconnected`、`No reply`、`Send failed` | 確認兩端版本一致、Garmin Connect 已連線。重新開啟手機 GCamera，再點手錶重連。若手機配對多支 fēnix，確認所連裝置。 |
| `Enable phone service` | 確認「GCamera 快門遙控」已啟用、目前方向已校準，並離開校準模式。更新後無法辨識時可關閉再啟用服務。 |
| `Open camera`、`Check calibration` | 從 GCamera 點「開啟相機」，保持解鎖與全螢幕拍照模式。重新測試當前方向的圓點位置。 |
| 有震動卻沒有照片 | 系統回報的是點擊完成。檢查快門有沒有移位、被遮住，或相機是否跳出對話框。 |
| `No preview`、手機顯示無法確認縮圖更新 | 檢查預覽開關和縮圖監看區。用明顯不同的構圖再拍一次。相似畫面或受保護的視窗可能無法取得新縮圖。 |
| `Bad preview` | 核對兩端是否均為 v0.15.0。自架服務時還要核對網址前綴、兩片尺寸和座標。 |
| `Part 1 failed`、`Part 2 failed`、`Preview timeout` | 查看手機顯示的分片與錯誤碼，確認網路與[服務健康檢查](https://gcamera-preview.peterho630.workers.dev/health)。健康檢查只確認服務入口有回應。 |
| `Display failed`、手機顯示「未確認顯示」 | 檢查手錶能否回到待機，點上半部查看上次成功預覽。若仍異常，重開手錶 App，記錄是哪一張、哪個階段出錯。 |
| 連拍數張只見一張預覽 | 本版優先顯示最新拍攝。需要逐張檢查時，等照片顯示並返回後再拍。 |

回報問題時請附兩端版本、直向或橫向、相機模式、手機是否有新照片、手錶最後文字，以及手機顯示的片數、Q 值、最大分片大小和錯誤碼。

<a id="development"></a>

## 開發與建置

### 專案地圖

| 路徑 | 用途 |
| --- | --- |
| [Android 原始碼](android-camera-remote/app/src/main/java/com/peter/garmin/camera/) | `MainActivity.kt` 管理連線與拍攝工作，`GarminBridge.kt` 選擇裝置，`CameraTriggerAccessibilityService.kt` 執行校準、快門與視窗擷取。 |
| [預覽傳輸](android-camera-remote/app/src/main/java/com/peter/garmin/camera/PreviewRelayClient.kt) | 裁切、編碼、並行上傳、取消與重試。縮圖變化判斷及指令去重見 [CapturePolicy.kt](android-camera-remote/app/src/main/java/com/peter/garmin/camera/CapturePolicy.kt)。 |
| [手錶原始碼](garmin-watch-remote/source/) | `CameraRemoteView.mc` 在同一個 View 切換操作和照片狀態，`CameraRemoteDelegate.mc` 處理按鍵與觸控。 |
| [Cloudflare Worker](cloudflare/gcamera-preview-service/src/index.ts) | 安裝註冊、短效 HTTPS 預覽及到期清理。設定見 [wrangler.jsonc](cloudflare/gcamera-preview-service/wrangler.jsonc)。 |
| [Android 測試](android-camera-remote/app/src/test/java/com/peter/garmin/camera/) | 指令、連線識別、前景保護、縮圖偵測與雙片規格。 |
| [本版簡明說明](GCamera-v0.15.0/README.txt) | 與 APK、PRG 一起交付的操作摘要。 |

現行操作與通訊規格集中在本文件。維護時請以對應版本的 Android、手錶與預覽服務原始碼為準。

### 手機與手錶通訊

- Android 套件 `com.peter.garmin.camera`，版本碼 `23`。Connect IQ App UUID 為 `9fe7c945c6334b34a9d6b4036acdf38f`，須在 [手錶 manifest](garmin-watch-remote/manifest.xml) 與 [Android RemoteProtocol.kt](android-camera-remote/app/src/main/java/com/peter/garmin/camera/RemoteProtocol.kt) 保持一致。
- 通訊版本 `v = 1`。手錶啟動時遞增 `session`，每次拍攝遞增 `id`。手機以這兩個欄位一起判斷重複指令，保留最近 40 組。非拍攝訊息使用 `id = 0`。手錶訊息定義見 [RemoteProtocol.mc](garmin-watch-remote/source/RemoteProtocol.mc)。
- 手錶送出 `hello`，手機回覆 `ready`。收到 `capture`（`delay` 為 0 或 3 秒）後，手機依序回覆 `capture_started`、`captured` 或回報 `error`。`captured.preview` 表示是否預期有預覽。
- 手機上傳後送出 `preview_manifest`，包含畫布、分片座標、網址及最早到期時間。手錶首次繪製兩片後送出 `preview_ack`。下載、格式或繪製失敗可回報 `preview_nack`。手機端無法提供預覽時送出 `preview_failed`。

### 預覽規格與等待時間

| 階段 | v0.15.0 的設定 |
| --- | --- |
| 偵測縮圖 | 比較拍攝前後 8 × 8 取樣點。首次約等 540 ms，後續間隔 380 ms，最多 15 次。大幅變化可立即接受，小幅變化需連續兩次相近。 |
| 裁切與分片 | 固定 224 × 224。上下各 224 × 113，起始 Y 為 0 和 111，共重疊 2 列。手錶會核對尺寸與座標。 |
| JPEG 品質 | 兩片共用同一品質，從 Q85 每次降 5 至 Q50，取兩片均不超過 6 KiB 的最高檔。仍超限時回報失敗，維持解析度。 |
| 手機上傳 | 兩片並行，每片最多 3 輪，整體等待 90 秒。授權失效時可重新註冊。 |
| 手錶接收 | 等待清單上限 100 秒，開始下載後另計 90 秒。依序下載，片間隔 250 ms。可重試的錯誤每片最多 4 次嘗試，依序等待 1、2.5、5 秒。 |
| 顯示結果 | 圖片邊長約為錶面直徑的 70%，保留四角。手機送出清單後 120 秒未收到確認會提示「未確認顯示」。 |

這些數值是設定上限或排程間隔，並非實測傳輸時間。變更分片尺寸、網址或訊息欄位時，要同時檢查兩端。

### Windows 建置

以下 PowerShell 範例均從專案根目錄開始。建置輸出與已封存的版本檔分開，避免覆蓋可回復的安裝檔。

**Android**　使用 JDK 17 相容環境、Android SDK 36、Build Tools 36.0.0，設定本機 `android-camera-remote/local.properties` 的 `sdk.dir`。專案使用 Gradle 8.13、Android Gradle Plugin 8.13.2、Kotlin 2.2.20 及 Garmin Companion SDK 2.2.0。

```powershell
Push-Location .\android-camera-remote
.\gradlew.bat testDebugUnitTest assembleDebug
Pop-Location
```

輸出在 `android-camera-remote/app/build/outputs/apk/debug/app-debug.apk`。要覆蓋更新，需保留原簽章。商店發行前請另規劃正式簽署與既有使用者的升級方式。

**Garmin**　此版使用 Connect IQ SDK 9.2.0、裝置設定 `fenix843mm`、最低 API 6.0.0。需先安裝裝置支援與準備本機開發者私鑰。

```powershell
$sdkPath = (Get-Content "$env:APPDATA\Garmin\ConnectIQ\current-sdk.cfg" -Raw).Trim()
Push-Location .\garmin-watch-remote
New-Item -ItemType Directory -Force -Path .\bin | Out-Null
& "$sdkPath\bin\monkeyc.bat" -f monkey.jungle -d fenix843mm -y ..\local\developer_key.der -o .\bin\GCamera.prg -w
Pop-Location
```

請安全備份既有 `local/developer_key.der` 及 Android 簽章檔。不要用新金鑰覆寫舊金鑰，也不要將私鑰、安裝權杖或 `.dev.vars` 提交到版本庫。

**Cloudflare**　一般使用者不需要部署。維護者可在本機安裝鎖定版本的相依套件並檢查 Worker，以下指令不會發布服務。

```powershell
Push-Location .\cloudflare\gcamera-preview-service
npm.cmd ci
npm.cmd run check
Pop-Location
```

- 服務入口為 `https://gcamera-preview.peterho630.workers.dev`。`GET /health` 回報服務版本 3。若遷移網域，需同步更新 Android 的 `BASE_URL` 與手錶的 `PREFIX`（含 `/p/`）。
- App 透過 `POST /v1/installations` 取得安裝識別與權杖，使用 `X-GCamera-Installation` 及 Bearer 權杖呼叫 `POST /v1/previews`。伺服器另支援選用的 `UPLOAD_SECRET`，不應放入客戶端。
- `GET /p/:token` 下載分片，`HEAD` 查詢狀態，`DELETE /v1/previews/:token` 可授權提早刪除。Durable Objects 使用 `INSTALLATIONS` 和 `PREVIEWS` 兩個綁定。`PREVIEW_TTL_SECONDS` 可設 1～300 秒，預設 180 秒。

<a id="validation"></a>

## 驗證與後續

**v0.15.0 建置紀錄（2026-12-13）**　Android 25 項單元測試通過，APK 簽章與 v0.12.3 相同。Garmin 一般版與測試版均編譯成功。當次 Windows 應用程式控制原則阻擋模擬器，未取得模擬畫面或端對端成功率。以下清單可用於每次發版前的實機驗收。

- [ ] 關閉預覽，直向與橫向各試立即拍、三秒拍，確認相簿張數與方向。
- [ ] 保持手機程式開啟，重開手錶 App，確認第一張可拍且沒有重複觸發。
- [ ] 開啟預覽，固定構圖與高細節構圖各拍 5 張，分開記錄相簿新增數、手錶顯示數及等待時間。
- [ ] 接收時再拍，確認舊結果不覆蓋新照片。新預覽失敗後，確認可以重看上一次成功預覽。
- [ ] 測試網路中斷與恢復、倒數時切換其他 App、鎖屏和「停止遙控」，確認不會誤點其他畫面。
- [ ] 確認手錶倒數、進度、照片四角和按鈕位置，並檢查長時間使用的記憶體與耗電。

### 後續優先事項（尚未實作）

1. **可靠性**　連線狀態更新、背景恢復、失敗重試與分階段耗時紀錄。修正 Worker 把上傳限流回應從 429 轉為 401、導致手機可能重複註冊的問題。
2. **影像品質**　評估從新儲存的照片取得預覽、分片獨立壓縮、拍前單次構圖預覽及確認接收後提早刪除。先評估權限與實機效果。
3. **拍攝與發行**　自訂倒數、連拍、間隔攝影、錄影控制、多錶款、多語言、隱私揭露及正式簽章。

<details>
<summary>v0.15.0 安裝檔 SHA-256 校驗值</summary>

```text
593A929729181D05806301D2F8A02AA40A08084F3B73B319600529C3A8B69571  GCamera-v0.15.0.apk
FE11092E28E6A7FA258319D77A92945CAC2BA4A0B60C921E5FCA5B3C84070D43  GCamera-fenix8-43mm-v0.15.0.prg
```

</details>
