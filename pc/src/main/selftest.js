'use strict';
/**
 * 自我測試（冒煙測試）：不開 UI，驗證核心邏輯 + OCR 引擎初始化與辨識管線。
 * 用法：
 *   node scripts/self-test.js          （本機 Node）
 *   SanaSolver.exe --self-test         （打包後 exe，GitHub Actions Windows runner 用）
 * 全部通過 exit code 0，任一失敗 exit code 1。
 */
const fs = require('fs');
const path = require('path');
const { solve, feedback } = require('../core/solver');
const parser = require('../core/parser');
const ocr = require('./ocr');

async function runSelfTest(log = console.log) {
  let failures = 0;
  const check = (name, cond, detail = '') => {
    if (cond) log(`[self-test] OK   ${name}${detail ? ` (${detail})` : ''}`);
    else { failures++; log(`[self-test] FAIL ${name}${detail ? ` (${detail})` : ''}`); }
  };

  // 核心邏輯
  check('開局建議 012', solve(3, false, true, []).suggestion === '012');
  check('開局建議 0012（4 位可重複）', solve(4, true, true, []).suggestion === '0012');
  const known = solve(3, false, true, [
    { guess: '012', a: 1, b: 0 }, { guess: '345', a: 0, b: 1 },
    { guess: '678', a: 0, b: 1 }, { guess: '651', a: 0, b: 2 },
  ]);
  check('已知局例候選含 416/517/562',
    ['416', '517', '562'].every((c) => known.candidates.includes(c)),
    `候選 ${known.candidateCount} 個`);
  check('feedback 重複數字', JSON.stringify(feedback('1123', '1211')) === '[1,2]');
  const parsed = parser.parse('1 012 1 0\n123 → 0A1B\n02:31 6/10', 3);
  check('parser 表格+xAyB+干擾排除', parsed.length === 2,
    parsed.map((r) => `${r.guess}:${r.a}:${r.b}`).join(' '));

  // OCR 引擎：初始化 + 辨識內建測試圖 + parser 管線
  try {
    const paths = ocr.resolveOcrPaths();
    log(`[self-test] OCR 路徑 worker=${paths.workerPath}`);
    log(`[self-test] OCR 路徑 core=${paths.corePath} lang=${paths.langPath}`);
    const imgPath = path.join(__dirname, '..', 'assets', 'selftest.png');
    const buf = fs.readFileSync(imgPath);
    const result = await ocr.recognizeVariants([buf], 3);
    const keys = result.records.map((r) => `${r.guess}:${r.a}:${r.b}`);
    check('OCR 引擎初始化與辨識', result.records.length >= 3,
      `讀到 ${result.records.length} 筆：${keys.join(' ')}`);
    check('OCR 讀到表格紀錄 012:1:0', keys.includes('012:1:0'));
  } catch (err) {
    check('OCR 引擎初始化與辨識', false, err && err.message ? err.message : String(err));
  } finally {
    await ocr.terminateOcr();
  }

  log(failures === 0 ? '[self-test] 全部通過' : `[self-test] ${failures} 項失敗`);
  return failures === 0 ? 0 : 1;
}

module.exports = { runSelfTest };
