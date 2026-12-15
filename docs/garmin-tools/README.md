# Garmin Tools

Garmin 手錶與 Edge 自行車碼表工具集合。

## Projects

- `projects/map2edge/android/` — 手機分享 Google Maps 目的地或路線（規劃中）。
- `projects/map2edge/edge840/` — Connect IQ / Monkey C 接收與導航（規劃中）。
- `projects/map2edge/server/` — 選用的路線計算及 FIT Course 服務（規劃中）。
- `projects/watch/` — 未來手錶工具。
- `shared/` — 共用協定與工具。

## Map2Edge roadmap

1. 驗證 Google Maps 分享連結解析與手機平台。
2. 驗證 Edge 840 Mobile SDK 通訊及原生導航 Intent。
3. 完成目的地傳送 MVP。
4. 評估完整路線重算、FIT Course 匯入及地圖服務授權限制。

目前僅為架構規劃，尚無可執行程式。完整路線不保證與 Google Maps 選定路線一致。

## Security

本 repository 為公開。禁止提交 API keys、簽章私鑰、帳密、個人路線與活動資料。使用本機環境變數或秘密管理服務。

## Git workflow

使用 feature branches 開發，經測試後透過 pull request 合併至 main。
