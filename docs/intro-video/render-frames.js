// 把 intro.html 一格一格截圖成 PNG（再用 ffmpeg 接成影片），做法見同資料夾的 README.md
// 用法：node render-frames.js <intro.html 的絕對路徑> <輸出資料夾> <每秒幾格> <倍速> [只截這些時間，用逗號分開]
const { chromium } = require('playwright');
const fs = require('fs');

(async () => {
  const [page_, out, fps, speed, list] = process.argv.slice(2);
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: 1080, height: 1920 }, deviceScaleFactor: 1 });
  await p.goto('file://' + page_);
  // 先把字體、所有圖片載好，不然前幾格會是空的
  await p.evaluate(async () => {
    const d = document.createElement('div');
    d.textContent = 'ㄅㄆㄇ你好主題';
    d.style.cssText = 'font-family:H;position:absolute;left:-9999px';
    document.body.appendChild(d);
    await Promise.all((window.PRELOAD || []).map(n => new Promise(r => {
      const i = new Image(); i.onload = r; i.onerror = r; i.src = n;
      i.style.cssText = 'position:absolute;left:-9999px'; document.body.appendChild(i);
    })));
    await document.fonts.ready;
  });
  fs.mkdirSync(out, { recursive: true });
  const times = list ? list.split(',').map(Number) : null;
  const dur = await p.evaluate(() => window.DUR);
  const sp = Number(speed);
  const n = times ? times.length : Math.round(dur / sp * Number(fps));
  for (let k = 0; k < n; k++) {
    const t = times ? times[k] : k / Number(fps) * sp;
    await p.evaluate(t => { render(t); }, t);
    await p.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await p.screenshot({ path: `${out}/f${String(k).padStart(5, '0')}.png` });
  }
  await b.close();
})();
