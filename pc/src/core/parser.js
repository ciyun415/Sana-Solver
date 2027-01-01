'use strict';
/**
 * 從 OCR / 貼上文字解析歷史紀錄（移植自 Android 版 OcrParser.java，邏輯一致）。
 * 支援兩種格式：
 * 1. 文字格式：「123 → 0A1B」「123 0A1B」「123：1A2B」
 *    （容忍 A 誤讀為 4/a、B 誤讀為 8/b，只在 A/B 位置替換）
 * 2. 表格格式（第五人格「破譯記錄」）：每列「序號? 猜測 A B」，
 *    例如「1 012 1 0」「345 0 1」，沒有 A/B 字母。
 *    可用 OCR token 座標分組同列解析（parseTokens），或逐行文字解析（parse）。
 * 倒數計時（02:31）、剩餘次數（6/10）、數字鍵盤單獨數字不會誤解析。
 * Record 形狀：{ guess, a, b }
 */

function addUnique(out, r) {
  for (const e of out) {
    if (e.guess === r.guess && e.a === r.a && e.b === r.b) return;
  }
  out.push(r);
}

/** 合併兩份解析結果並去重（保持順序）。 */
function merge(first, second) {
  const out = [];
  for (const r of first) addUnique(out, r);
  for (const r of second) addUnique(out, r);
  return out;
}

/**
 * 多路 OCR 合併：全部聯集合併去重（Android 1.0.6 行為），
 * 同一猜測不同 A/B 衝突時以「出現在幾路」投票：
 * 明確多數只留多數（仍標記衝突）；平手保留全部變體讓使用者刪錯的。
 * 回傳 { records, conflictGuesses: Set<string> }
 */
function mergePasses(passes) {
  const byKey = new Map();
  const votes = new Map();
  for (const pass of passes || []) {
    if (!pass) continue;
    const seenInPass = new Set();
    for (const r of pass) {
      const key = `${r.guess}:${r.a}:${r.b}`;
      if (seenInPass.has(key)) continue;
      seenInPass.add(key);
      byKey.set(key, r);
      votes.set(key, (votes.get(key) || 0) + 1);
    }
  }
  const byGuess = new Map();
  for (const r of byKey.values()) {
    if (!byGuess.has(r.guess)) byGuess.set(r.guess, []);
    byGuess.get(r.guess).push(r);
  }
  const out = [];
  const conflicts = new Set();
  for (const [guess, group] of byGuess) {
    if (group.length === 1) { out.push(group[0]); continue; }
    conflicts.add(guess);
    const bestVotes = Math.max(...group.map((r) => votes.get(`${r.guess}:${r.a}:${r.b}`)));
    for (const r of group) {
      if (votes.get(`${r.guess}:${r.a}:${r.b}`) === bestVotes) out.push(r);
    }
  }
  return { records: out, conflictGuesses: conflicts };
}

/** 純文字解析：xAyB 格式 + 逐行表格格式。 */
function parse(text, digits) {
  const out = [];
  if (!text) return out;

  // 格式 1：猜測後面跟著 xAyB
  const p = new RegExp(
    `(?<!\\d)(\\d{${digits}})(?!\\d)[^0-9A-Za-z]{0,4}?(\\d)\\s*[Aa4]\\s*(\\d)\\s*[Bb8]`,
    'g'
  );
  let m;
  while ((m = p.exec(text)) !== null) {
    const a = parseInt(m[2], 10);
    const b = parseInt(m[3], 10);
    if (a + b > digits) continue;
    if (a === digits - 1 && b === 1) continue;
    addUnique(out, { guess: m[1], a, b });
  }

  // 格式 2：逐行表格（每行當一列，token 依出現順序排 x）
  const tokens = [];
  const lines = text.split(/\r?\n/);
  lines.forEach((line, i) => {
    line.trim().split(/\s+/).forEach((part, j) => {
      if (!part) return;
      tokens.push({ text: part, left: j * 100, top: i * 100, right: j * 100 + 80, bottom: i * 100 + 40 });
    });
  });
  return merge(out, parseTokens(tokens, digits));
}

/**
 * 表格格式解析：依座標把數字 token 分組同列，
 * 每列找「序號? 猜測(位數) A(單位數) B(單位數)」。
 * token: { text, left, top, right, bottom }（像素）
 */
function parseTokens(tokens, digits) {
  const out = [];
  if (!tokens) return out;

  const nums = [];
  for (const t of tokens) {
    if (!t.text) continue;
    const parts = t.text.trim().split(/\s+/);
    parts.forEach((part, i) => {
      const norm = normalizeNumber(part);
      if (norm === null) return;
      nums.push({
        digits: norm,
        left: t.left + i,
        centerY: (t.top + t.bottom) / 2,
        height: Math.max(1, t.bottom - t.top),
      });
    });
  }

  nums.sort((x, y) => x.centerY - y.centerY);
  const rows = [];
  for (const n of nums) {
    let row = null;
    for (const r of rows) {
      const ref = r[0];
      const tol = Math.max(12, 0.7 * Math.max(ref.height, n.height));
      if (Math.abs(n.centerY - ref.centerY) <= tol) { row = r; break; }
    }
    if (!row) { row = []; rows.push(row); }
    row.push(n);
  }

  for (const row of rows) {
    row.sort((x, y) => x.left - y.left);
    parseRow(row, digits, out);
  }
  return out;
}

function parseRow(row, digits, out) {
  let i = 0;
  while (i < row.length) {
    let r = null;
    let consumed = 0;

    // 猜測為單一 token（位數符合），後接 A、B 單位數
    if (i + 2 < row.length
        && row[i].digits.length === digits
        && row[i + 1].digits.length === 1
        && row[i + 2].digits.length === 1) {
      r = makeRecord(row[i].digits, row[i + 1].digits, row[i + 2].digits, digits);
      consumed = 3;
    }
    // 序號與猜測被 OCR 黏成一個 token（如「1012」= 序號1 + 猜測012）
    else if (i + 2 < row.length
        && row[i].digits.length === digits + 1
        && row[i].digits[0] !== '0'
        && row[i + 1].digits.length === 1
        && row[i + 2].digits.length === 1) {
      r = makeRecord(row[i].digits.slice(1), row[i + 1].digits, row[i + 2].digits, digits);
      consumed = 3;
    }
    // 猜測每個數字被拆成單位數 token，整列剛好 digits+2 個
    else if (row.length - i === digits + 2) {
      let allSingle = true;
      let guess = '';
      for (let k = 0; k < digits; k++) {
        if (row[i + k].digits.length !== 1) { allSingle = false; break; }
        guess += row[i + k].digits;
      }
      if (allSingle
          && row[i + digits].digits.length === 1
          && row[i + digits + 1].digits.length === 1) {
        r = makeRecord(guess, row[i + digits].digits, row[i + digits + 1].digits, digits);
        consumed = digits + 2;
      }
    }

    if (r !== null) {
      addUnique(out, r);
      i += consumed;
    } else {
      i++;
    }
  }
}

function makeRecord(guess, aText, bText, digits) {
  const a = parseInt(aText, 10);
  const b = parseInt(bText, 10);
  if (a < 0 || b < 0 || a > digits || b > digits || a + b > digits) return null;
  if (a === digits - 1 && b === 1) return null;
  return { guess, a, b };
}

/**
 * 把 token 正規化為純數字字串；不是數字欄位回傳 null。
 * 排除計時（02:31）、分數（6/10）；容忍 O→0、l/I→1 誤讀。
 */
function normalizeNumber(raw) {
  if (!raw) return null;
  if (raw.includes(':') || raw.includes('：') || raw.includes('/')) return null;
  const s = raw
    .replace(/^[[({<.,;·・|]+/, '')
    .replace(/[\])}>.,;·・|]+$/, '');
  if (!s) return null;
  let out = '';
  for (const c of s) {
    if (c >= '0' && c <= '9') out += c;
    else if (c === 'O' || c === 'o' || c === 'Q') out += '0';
    else if (c === 'l' || c === 'I') out += '1';
    else return null;
  }
  return out;
}

module.exports = { parse, parseTokens, merge, mergePasses, normalizeNumber };
