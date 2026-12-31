# AI 用量

在 Android 的**通知欄**和**桌面小工具**直接看各家 AI 方案的用量：

| AI | 顯示內容 | 登入方式 |
| --- | --- | --- |
| **Claude**（Pro / Max） | 5 小時限制、每週 · 所有模型（有用到時另列 Opus / Sonnet），各自的重設時間 | Claude 帳號（和 Claude Code 相同的 OAuth 授權） |
| **Gemini App**（Google AI 方案） | gemini.google.com「設定 → 用量限制」的目前用量、每週上限（實驗性，讀網頁文字） | 在 App 內登入 gemini.google.com |
| **Antigravity** | 「Gemini 模型」與「Claude / GPT 模型」各自的 5 小時、每週額度，並標示現在能不能用（和 Gemini App 分開計算） | Google 帳號（Antigravity 的 OAuth 授權） |

- 進度條和 Claude 的用量頁一樣，有顏色的是已經用掉的；並直接標示可以用／快用完／不能用；用完時寫出什麼時候恢復
- 通知欄常駐：收合時一行一個 AI，展開有進度條和重設時間；滑掉會自己回來，不想要就在 App 裡關掉
- 自動更新：打開 App 就更新；開著常駐通知時，螢幕亮著每幾分鐘更新一次（Antigravity 2 分鐘、Claude 5 分鐘、Gemini App 8 分鐘）；螢幕關著或沒開通知時約 15 分鐘一次
- 超過 10 分鐘沒更新的數字會標成「資料太舊」，不再顯示「可以用」；通知上和小工具右上角都能手動「重新整理」
- 登入資料只存在手機本機（不備份），App 只讀取用量
- App 內「檢查更新」（右上角 ⋮）

## 安裝

用手機瀏覽器打開下面網址下載 APK，安裝時允許「安裝不明應用程式」：

<https://github.com/bohonglue/ai-quota/releases/latest/download/AIQuota.apk>

## 加入新的 AI

每家 AI 是一個 `QuotaProvider`（`app/src/main/java/app/aiquota/core/QuotaProvider.kt`）：

1. 在 `provider/` 新增一個 `object XxxProvider : QuotaProvider`，實作登入（`newWebLogin` / `finishWebLogin`）與 `fetch`（回傳幾條 `QuotaWindow`）。
2. 加進 `Providers.all`。

通知、小工具、App 畫面都會自動顯示。

## 說明

- Claude 的用量來自 Claude Code `/usage` 使用的 `api.anthropic.com/api/oauth/usage`，Gemini 的用量來自 Antigravity 的 `retrieveUserQuotaSummary`。兩者都不是公開文件化的 API，官方改版時可能需要更新。
- Google 登入的做法參考了 [657kbps/quota-widget](https://github.com/657kbps/quota-widget)。

## 編譯

GitHub Actions 會在每次 push 到 `main` 時編譯。要讓每次更新都能直接覆蓋安裝，需在 repository 的 **Settings → Secrets and variables → Actions** 設定：

- `KEYSTORE_BASE64`：簽章金鑰（keystore 檔）的 base64
- `KEYSTORE_PASSWORD`：金鑰密碼（alias 為 `aiquota`）

有設定時才會自動發佈 Release。
