# Google Play 商店素材

| 檔案 | 用途 | 規格 |
|---|---|---|
| `icon-512.png` | 商店圖示（App icon） | 512 × 512，32 位元 PNG，sRGB，不加圓角和陰影（Google 會自動加） |
| `feature-graphic-1024x500.png` | 主題圖片（Feature graphic） | 1024 × 500，24 位元 PNG，沒有透明 |
| `icon-source.webp` | 圖示原圖 | 1536 × 1536 |
| `feature-graphic.html` | 主題圖片的原始檔 | 用瀏覽器打開就能看，改文字、換鍵盤都從這裡改 |
| `previews/` | 主題圖片裡用的鍵盤畫面 | 主題下載區的預覽圖 |

## 圖示

- 原圖 `icon-source.webp` 用 PixAI **官方模型**生成，**沒有用 LoRA**（2026-12）。提示詞、模型名稱、生成日期的截圖由開發者另外保存
- 商店圖示：從原圖以 (745, 790) 為中心裁 1100 × 1100，再縮成 512 × 512
- App 桌面圖示（`app/src/main/res/mipmap-*dpi/ic_launcher_foreground.webp`）：把原圖貼在 1900 × 1900、底色 `#FEC4CC` 的畫布上，
  原圖的 (745, 780) 對準畫布中心，再縮成各密度的 108dp（108／162／216／324／432 px）。
  這樣貓掌會落在自適應圖示 66dp 的安全範圍內，手機裁成圓形也不會切到
- 底色 `#FEC4CC` 是原圖背景的粉紅，也寫在 `app/src/main/res/values/colors.xml` 的 `icon_bg`
- 主題圖示（單色）沿用 `app/src/main/res/drawable/ic_paw.xml`；測試版的圖示在 `app/src/debug/` 另外蓋掉，維持肉球＋藍底

## 主題圖片

- 標語：「打字也要可可愛愛」，標籤：自己設計鍵盤、按鍵小動畫、不連網
- 字體：App 內建的 jf open 粉圓（`app/src/main/assets/fonts/jf-openhuninn.ttf`，SIL OFL 1.1）
- 鍵盤：主題下載區的「馬卡龍・奶油黃」「古書・靛藍」「馬卡龍・薄荷綠」，用 `StorePreviewTest` 實際畫出來的
- 愛心、貓爪、星星是 HTML 裡的簡單 SVG 圖形，對應 App 的按鍵動畫

### 重新產生

1. 想換鍵盤的話，先畫出下載區的預覽圖（跟 `.github/workflows/store.yml` 一樣的做法）：
   ```bash
   python3 tools/build_store.py prepare store/themes build/store/in
   CATPAW_STORE_DIR=$PWD/build/store/in CATPAW_PREVIEW_OUT=$PWD/build/store/out ./gradlew testDebugUnitTest --tests '*StorePreviewTest*'
   ```
   路徑要用絕對路徑（測試是在 `app/` 底下跑的）。`build/store/map.json` 會寫哪個英數字檔名是哪個主題，
   `build/store/out/*.meta.json` 也有主題名字；挑好的圖複製到 `previews/`
2. 改 `feature-graphic.html`
3. 用 Chromium 以 1024 × 500、裝置像素比 2 截圖，再縮成 1024 × 500、轉成沒有透明的 RGB PNG
