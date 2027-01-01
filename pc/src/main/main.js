'use strict';
/**
 * 紗奈解題助手 SanaSolver PC 版 — Electron 主行程。
 * 負責：視窗（緊湊、可置頂）、螢幕截圖、影像前處理、離線 OCR（ocr.js）、剪貼簿。
 * 解題與解析核心在 src/core/（純 JS，renderer 經 preload 共用同一份）。
 * 完全離線：不連網、不收集資料；OCR 語言資料隨包打包。
 */
const { app, BrowserWindow, ipcMain, desktopCapturer, screen, nativeImage, clipboard } =
  require('electron');
const path = require('path');
const ocr = require('./ocr');

const isSelfTest = process.argv.includes('--self-test');

let mainWindow = null;

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 420,
    height: 720,
    minWidth: 340,
    minHeight: 480,
    title: '紗奈解題助手 SanaSolver',
    icon: path.join(__dirname, '..', 'assets', 'icon.png'),
    autoHideMenuBar: true,
    backgroundColor: '#23242b',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      // preload 需要 require 本地核心模組（src/core），故關閉 sandbox；
      // contextIsolation 仍開啟，renderer 拿不到 Node，頁面只載入本地檔案。
      sandbox: false,
    },
  });
  mainWindow.loadFile(path.join(__dirname, '..', 'renderer', 'index.html'));
  mainWindow.on('closed', () => { mainWindow = null; });
}

/* ---------- 影像前處理：原圖 / 2x 放大 / 2x 放大二值化 三路 ---------- */

function grayscaleContrast(bitmap, width, height) {
  // bitmap 為 BGRA；回傳灰階陣列並做對比拉伸
  const gray = new Uint8Array(width * height);
  let min = 255;
  let max = 0;
  for (let i = 0, p = 0; i < gray.length; i++, p += 4) {
    const g = (bitmap[p + 2] * 299 + bitmap[p + 1] * 587 + bitmap[p] * 114) / 1000;
    gray[i] = g;
    if (g < min) min = g;
    if (g > max) max = g;
  }
  const range = Math.max(1, max - min);
  for (let i = 0; i < gray.length; i++) {
    gray[i] = ((gray[i] - min) * 255) / range;
  }
  return gray;
}

function otsuThreshold(gray) {
  const hist = new Array(256).fill(0);
  for (const g of gray) hist[g]++;
  const total = gray.length;
  let sum = 0;
  for (let i = 0; i < 256; i++) sum += i * hist[i];
  let sumB = 0;
  let wB = 0;
  let best = 0;
  let threshold = 127;
  for (let i = 0; i < 256; i++) {
    wB += hist[i];
    if (wB === 0) continue;
    const wF = total - wB;
    if (wF === 0) break;
    sumB += i * hist[i];
    const mB = sumB / wB;
    const mF = (sum - sumB) / wF;
    const between = wB * wF * (mB - mF) * (mB - mF);
    if (between > best) { best = between; threshold = i; }
  }
  return threshold;
}

function grayToPng(gray, width, height, binarize) {
  const out = Buffer.alloc(width * height * 4);
  let mean = 0;
  for (const g of gray) mean += g;
  mean /= gray.length;
  const threshold = binarize ? otsuThreshold(gray) : 0;
  // 深色背景（遊戲/Discord 常見）二值化時反轉，確保黑字白底給 OCR
  const invert = binarize && mean < 128;
  for (let i = 0, p = 0; i < gray.length; i++, p += 4) {
    let v = gray[i];
    if (binarize) v = (gray[i] > threshold) !== invert ? 255 : 0;
    out[p] = v; out[p + 1] = v; out[p + 2] = v; out[p + 3] = 255;
  }
  return nativeImage.createFromBitmap(out, { width, height }).toPNG();
}

/** 由一張 nativeImage 產生三路 OCR 輸入（PNG Buffer 陣列）。 */
function makeVariants(img) {
  const variants = [img.toPNG()];
  const size = img.getSize();
  // 小字放大辨識率明顯較好（本機實測）；已是高解析度就不再放大避免過慢
  const scale = size.width >= 3000 ? 1 : Math.min(2, 3840 / Math.max(1, size.width));
  const scaled = scale > 1
    ? img.resize({ width: Math.round(size.width * scale), height: Math.round(size.height * scale) })
    : img;
  if (scale > 1) variants.push(scaled.toPNG());
  const sSize = scaled.getSize();
  const gray = grayscaleContrast(scaled.toBitmap(), sSize.width, sSize.height);
  variants.push(grayToPng(gray, sSize.width, sSize.height, true));
  return variants;
}

function sendProgress(pass, total) {
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send('ocr-progress', { pass, total });
  }
}

async function ocrImages(nativeImages, digits) {
  const variantBuffers = [];
  for (const img of nativeImages) variantBuffers.push(...makeVariants(img));
  return ocr.recognizeVariants(variantBuffers, digits, sendProgress);
}

/* ---------- IPC ---------- */

function registerIpc() {
  ipcMain.handle('get-version', () => app.getVersion());

  ipcMain.handle('set-always-on-top', (_e, flag) => {
    if (mainWindow) mainWindow.setAlwaysOnTop(Boolean(flag));
    return Boolean(flag);
  });

  ipcMain.handle('copy-text', (_e, text) => {
    clipboard.writeText(String(text));
    return true;
  });

  // 貼上 / 拖放圖片 OCR：renderer 傳 data URL
  ipcMain.handle('ocr-image', async (_e, { dataUrl, digits }) => {
    try {
      const img = nativeImage.createFromDataURL(String(dataUrl));
      if (img.isEmpty()) {
        return { ok: false, error: '讀不到這張圖片，請確認貼上/拖放的是圖片檔，或改用手動輸入與貼上文字。' };
      }
      const result = await ocrImages([img], digits);
      return { ok: true, ...result };
    } catch (err) {
      return {
        ok: false,
        error: `圖片 OCR 失敗：${err && err.message ? err.message : err}。可改用手動輸入或貼上文字匯入。`,
      };
    }
  });

  // 螢幕截圖 OCR：先隱藏自身視窗，擷取全部螢幕，恢復視窗後辨識
  ipcMain.handle('capture-screen', async (_e, { digits }) => {
    const wasVisible = mainWindow && mainWindow.isVisible();
    try {
      if (mainWindow) mainWindow.hide();
      // 等視窗真的從畫面消失，避免截到自己
      await new Promise((r) => setTimeout(r, 450));

      const displays = screen.getAllDisplays();
      const maxW = Math.max(...displays.map((d) => Math.round(d.size.width * d.scaleFactor)));
      const maxH = Math.max(...displays.map((d) => Math.round(d.size.height * d.scaleFactor)));
      const sources = await desktopCapturer.getSources({
        types: ['screen'],
        thumbnailSize: { width: maxW, height: maxH },
      });
      const images = sources
        .map((s) => s.thumbnail)
        .filter((t) => t && !t.isEmpty());

      if (mainWindow && wasVisible) { mainWindow.show(); mainWindow.focus(); }

      if (images.length === 0) {
        return {
          ok: false,
          error: '截不到螢幕畫面（系統未回傳任何螢幕影像）。'
            + '請確認沒有被系統權限擋下，或改用貼上圖片（Ctrl+V）/手動輸入。',
        };
      }
      const result = await ocrImages(images, digits);
      return { ok: true, displayCount: images.length, ...result };
    } catch (err) {
      if (mainWindow && wasVisible && !mainWindow.isVisible()) {
        mainWindow.show();
        mainWindow.focus();
      }
      return {
        ok: false,
        error: `截圖 OCR 失敗：${err && err.message ? err.message : err}。`
          + '可改用貼上圖片（Ctrl+V）、貼上文字或手動輸入。',
      };
    }
  });
}

/* ---------- 啟動 ---------- */

if (isSelfTest) {
  // 冒煙測試模式：不開 UI，跑核心 + OCR 檢查後以 exit code 回報（CI 用）
  app.disableHardwareAcceleration();
  app.whenReady().then(async () => {
    const { runSelfTest } = require('./selftest');
    let code = 1;
    try {
      code = await runSelfTest();
    } catch (err) {
      console.error('[self-test] 未預期錯誤：', err);
    }
    app.exit(code);
  });
} else {
  const gotLock = app.requestSingleInstanceLock();
  if (!gotLock) {
    app.quit();
  } else {
    app.on('second-instance', () => {
      if (mainWindow) {
        if (mainWindow.isMinimized()) mainWindow.restore();
        mainWindow.focus();
      }
    });
    app.whenReady().then(() => {
      registerIpc();
      createWindow();
      app.on('activate', () => {
        if (BrowserWindow.getAllWindows().length === 0) createWindow();
      });
    });
    app.on('window-all-closed', () => {
      ocr.terminateOcr().finally(() => app.quit());
    });
  }
}
