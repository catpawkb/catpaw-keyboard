# 貓爪鍵盤介紹影片（找測試夥伴用）

`catpaw-intro.mp4`：直式 1080 × 1920、約 40 秒、沒有聲音，傳到 LINE、IG 限動都可以。
不是商店用的預覽影片，是給親友快速了解貓爪鍵盤、邀請他們幫忙封閉測試的。

## 內容

| 段落 | 說什麼 |
|---|---|
| 開頭 | 每天打字的鍵盤，能改到多細？（超大表情鍵 😊 → 貓咪，鍵盤一起變身） |
| 主題工作室 | 每一顆按鍵，都能自己設計：所有注音鍵 → 表情鍵 → 空白鍵 → 小貓爪 → 背景，一層一層改造 |
| 按鍵動畫 | 連按鍵動畫都能自己挑（冒出自己畫的貓掌）＋不打聲調也能打（ㄋㄧㄏㄠ → 你好） |
| 前後對照 | 同一個鍵盤，改成你的樣子（可以左右拖的分隔線） |
| 不連網 | 打的字只留在你的手機裡 |
| 結尾 | 貓爪鍵盤：每一顆鍵，都由你設計／需要你幫忙測試！／私訊 Play 商店的 Gmail |

原則：所有文字至少停 2 秒；每段之間的轉場都不一樣，蓋滿畫面後停一下再打開。

## 畫面從哪來

- **鍵盤、單顆按鍵都是 App 自己畫的**：用測試環境（Robolectric）把開發者做的主題「粉色貓爪」
  從經典深色開始一層一層加上去（注音鍵 → 表情鍵 → 功能鍵 → 小貓爪 → 背景），每一層各畫一次。
  單顆按鍵用 4 倍解析度（1680 dpi）畫，裁下來放大。都放在 `assets/kb/`、`assets/keys/`。
- 「粉色貓爪」的圖片（按鍵圖、貓咪臉、貓掌、紙紋背景）是開發者用 ChatGPT 生成的；轉場的水彩貓掌也是開發者提供的
- 手機框、手指圈圈、星星、愛心、選字前的注音框是 `intro.html` 裡畫的示意
- 字體：App 內建的 jf open 粉圓（SIL OFL 1.1）；App 圖示：`docs/store-assets/icon-512.png`

## 重新產生

需要 Node.js、Playwright（Chromium）和 ffmpeg。

```bash
node docs/intro-video/render-frames.js "$PWD/docs/intro-video/intro.html" /tmp/intro-frames 30 1.15
```

```bash
ffmpeg -framerate 30 -i /tmp/intro-frames/f%05d.png -c:v libx264 -preset slow -crf 20 -pix_fmt yuv420p -movflags +faststart docs/intro-video/catpaw-intro.mp4
```

- 最後兩個數字是「每秒 30 格」「1.15 倍速」：`intro.html` 裡的秒數是排版用的時間軸，影片用 1.15 倍速播放
- 只想看幾個時間點的畫面：最後再加一個參數，例如 `"2.6,9.0,24.0"`
- 改時間：`intro.html` 最上面的 `B`（每段開始的秒數）、`DUR`（總長）、主題工作室的 `BEAT`（每一步幾秒）
