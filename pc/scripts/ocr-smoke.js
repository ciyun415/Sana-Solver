'use strict';
/**
 * 本機 OCR 管線煙霧測試：對內建測試圖跑單路 OCR，印出原始文字與解析紀錄。
 * 用法：npm run ocr-smoke [圖片路徑] [位數]
 */
const fs = require('fs');
const path = require('path');
const ocr = require('../src/main/ocr');

(async () => {
  const imgPath = process.argv[2]
    || path.join(__dirname, '..', 'src', 'assets', 'selftest.png');
  const digits = parseInt(process.argv[3] || '3', 10);
  const buf = fs.readFileSync(imgPath);
  const t = Date.now();
  const result = await ocr.recognizeVariants([buf], digits);
  console.log(`圖片：${imgPath}（${digits} 位）耗時 ${Date.now() - t}ms`);
  console.log('--- OCR 原始文字 ---');
  console.log(result.rawText);
  console.log('--- 解析紀錄 ---');
  for (const r of result.records) console.log(`${r.guess} → ${r.a}A${r.b}B`);
  if (result.conflictGuesses.length) console.log('衝突猜測：', result.conflictGuesses.join(', '));
  await ocr.terminateOcr();
})().catch((err) => { console.error(err); process.exit(1); });
