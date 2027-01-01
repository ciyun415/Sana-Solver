'use strict';
/**
 * 離線 OCR（Tesseract.js，eng 語言資料隨包打包，執行期不下載、不連網）。
 * 在 Electron 主行程或純 Node 都能跑（自我測試共用）。
 *
 * 多路策略（比照 Android 1.0.6 四路聯集的教訓，PC 版三路）：
 *   路 1：原圖 PSM 6
 *   路 2：2 倍放大 PSM 6（主行程前處理；小字截圖放大後辨識率明顯較好）
 *   路 3：2 倍放大 + 灰階對比/二值化 PSM 6
 * 三路結果聯集合併，衝突以出現在幾路投票（parser.mergePasses）。
 * 本模組只負責辨識與解析；影像前處理在 main.js（nativeImage）。
 */
const path = require('path');
const parser = require('../core/parser');

/** 打包後檔案在 app.asar.unpacked，worker/wasm/語言資料必須指向解包路徑。 */
function unpacked(p) {
  return p.replace(`app.asar${path.sep}`, `app.asar.unpacked${path.sep}`);
}

function resolveOcrPaths() {
  const eng = require('@tesseract.js-data/eng');
  return {
    // Node 版 worker script；Electron 打包後走 asarUnpack 解包路徑
    workerPath: unpacked(
      require.resolve('tesseract.js/src/worker-script/node/index.js')
    ),
    // corePath 指向含 tesseract-core*.wasm.js 的資料夾，由引擎依裝置挑 SIMD/LSTM 版
    corePath: unpacked(path.dirname(require.resolve('tesseract.js-core'))),
    langPath: unpacked(eng.langPath),
    gzip: eng.gzip !== false,
  };
}

let workerPromise = null;

async function getWorker() {
  if (!workerPromise) {
    workerPromise = (async () => {
      const { createWorker } = require('tesseract.js');
      const paths = resolveOcrPaths();
      // 初始化逾時保護：worker 若因打包路徑等問題死掉，createWorker 可能永遠不回應，
      // 逾時就明確報錯，讓使用者能改用手動輸入，而不是畫面無限卡住。
      const worker = await Promise.race([
        createWorker('eng', 1, {
          workerPath: paths.workerPath,
          corePath: paths.corePath,
          langPath: paths.langPath,
          gzip: paths.gzip,
          cacheMethod: 'none', // 不寫快取、不下載，完全離線
        }),
        new Promise((_, reject) => setTimeout(
          () => reject(new Error('OCR 引擎初始化逾時（60 秒）')), 60000)),
      ]);
      // PSM 6（假設整齊文字區塊）對紀錄表格效果最好，本機實測見 README
      await worker.setParameters({ tessedit_pageseg_mode: '6' });
      return worker;
    })();
    // 初始化失敗時清掉快取，讓下次操作可以重試而不是永遠卡在失敗狀態
    workerPromise.catch(() => { workerPromise = null; });
  }
  return workerPromise;
}

async function terminateOcr() {
  if (!workerPromise) return;
  const p = workerPromise;
  workerPromise = null;
  try {
    const worker = await p;
    await worker.terminate();
  } catch (_) { /* 初始化就失敗的話沒東西要關 */ }
}

function wordsFromBlocks(blocks) {
  const words = [];
  for (const block of blocks || []) {
    for (const para of block.paragraphs || []) {
      for (const line of para.lines || []) {
        for (const w of line.words || []) {
          if (!w.text || !w.bbox) continue;
          words.push({
            text: w.text,
            left: w.bbox.x0,
            top: w.bbox.y0,
            right: w.bbox.x1,
            bottom: w.bbox.y1,
          });
        }
      }
    }
  }
  return words;
}

/** 單路辨識：回傳 { text, records }（文字解析 + 座標表格解析合併）。 */
async function recognizeOne(worker, image, digits) {
  const { data } = await worker.recognize(image, {}, { text: true, blocks: true });
  const text = data.text || '';
  const records = parser.merge(
    parser.parse(text, digits),
    parser.parseTokens(wordsFromBlocks(data.blocks), digits)
  );
  return { text, records };
}

/**
 * 多路辨識一張圖的多個前處理版本。
 * images: Buffer 陣列（[原圖, 放大, 放大二值化]，至少一張）
 * 回傳 { records, conflictGuesses: string[], rawText, passCount }
 * 任何一路失敗不影響其他路；全部失敗才丟出錯誤（呼叫端顯示給使用者）。
 */
async function recognizeVariants(images, digits, onProgress) {
  const worker = await getWorker();
  const passes = [];
  const rawTexts = [];
  let lastError = null;
  for (let i = 0; i < images.length; i++) {
    if (onProgress) onProgress(i + 1, images.length);
    try {
      const { text, records } = await recognizeOne(worker, images[i], digits);
      passes.push(records);
      rawTexts.push(`--- 第 ${i + 1} 路 ---\n${text.trim()}`);
    } catch (err) {
      lastError = err;
      rawTexts.push(`--- 第 ${i + 1} 路失敗：${err && err.message ? err.message : err} ---`);
    }
  }
  if (passes.length === 0) {
    throw new Error(
      `OCR 引擎辨識失敗（${lastError && lastError.message ? lastError.message : lastError}）`
    );
  }
  const merged = parser.mergePasses(passes);
  return {
    records: merged.records,
    conflictGuesses: [...merged.conflictGuesses],
    rawText: rawTexts.join('\n\n'),
    passCount: passes.length,
  };
}

module.exports = { recognizeVariants, terminateOcr, resolveOcrPaths };
