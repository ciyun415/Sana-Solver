'use strict';
/**
 * 1A2B 解題核心（移植自 Android 版 Solver.java，邏輯一致）：
 * 候選淘汰 + 熵最大化選下一猜。純函式、無 UI 依賴，可獨立單元測試。
 * Record 形狀：{ guess: string, a: number, b: number }
 */

/** 計算 guess 對 answer 的 A/B（重複數字以次數取小值計算）。回傳 [a, b]。 */
function feedback(guess, answer) {
  const n = guess.length;
  let a = 0;
  const gc = new Array(10).fill(0);
  const ac = new Array(10).fill(0);
  for (let i = 0; i < n; i++) {
    const g = guess.charCodeAt(i) - 48;
    const t = answer.charCodeAt(i) - 48;
    if (g === t) a++;
    gc[g]++;
    ac[t]++;
  }
  let total = 0;
  for (let d = 0; d < 10; d++) total += Math.min(gc[d], ac[d]);
  return [a, total - a];
}

function validShape(s, allowRepeat, allowLeadingZero) {
  if (!allowLeadingZero && s[0] === '0') return false;
  if (!allowRepeat) {
    const seen = new Set();
    for (const ch of s) {
      if (seen.has(ch)) return false;
      seen.add(ch);
    }
  }
  return true;
}

/** 確定性亂數（mulberry32），種子隨歷史變化，避免抽樣池固定造成同分偏好。 */
function mulberry32(seed) {
  let t = seed >>> 0;
  return function next() {
    t += 0x6d2b79f5;
    let r = Math.imul(t ^ (t >>> 15), 1 | t);
    r ^= r + Math.imul(r ^ (r >>> 7), 61 | r);
    return ((r ^ (r >>> 14)) >>> 0) / 4294967296;
  };
}

function sample(src, max, rng) {
  if (src.length <= max) return src.slice();
  const out = [];
  const used = new Set();
  while (out.length < max) {
    const i = Math.floor(rng() * src.length);
    if (used.has(i)) continue;
    used.add(i);
    out.push(src[i]);
  }
  return out;
}

/**
 * 依設定與歷史紀錄計算候選與建議。
 * 回傳 { candidateCount, suggestion|null, candidates（<=30 時列全部，否則空陣列） }
 * 候選多時抽樣評估熵（猜測池 300 / 候選池 2000），避免 6 位可重複卡頓。
 */
function solve(digits, allowRepeat, allowLeadingZero, history) {
  const total = 10 ** digits;
  // 預先拆好歷史紀錄的數字與計數，枚舉內迴圈不做字串操作（六位可重複要枚舉 100 萬）
  const hist = history
    .filter((r) => r.guess.length === digits)
    .map((r) => {
      const gd = [...r.guess].map((c) => c.charCodeAt(0) - 48);
      const gc = new Array(10).fill(0);
      for (const d of gd) gc[d]++;
      return { gd, gc, a: r.a, b: r.b };
    });
  const cands = [];
  const digs = new Array(digits);
  const counts = new Array(10);
  for (let code = 0; code < total; code++) {
    let rest = code;
    for (let i = digits - 1; i >= 0; i--) { digs[i] = rest % 10; rest = (rest / 10) | 0; }
    if (!allowLeadingZero && digs[0] === 0) continue;
    counts.fill(0);
    let shapeOk = true;
    for (let i = 0; i < digits; i++) {
      if (!allowRepeat && counts[digs[i]] > 0) { shapeOk = false; break; }
      counts[digs[i]]++;
    }
    if (!shapeOk) continue;
    let ok = true;
    for (const h of hist) {
      let a = 0;
      for (let i = 0; i < digits; i++) if (h.gd[i] === digs[i]) a++;
      if (a !== h.a) { ok = false; break; }
      let common = 0;
      for (let d = 0; d < 10; d++) common += Math.min(h.gc[d], counts[d]);
      if (common - a !== h.b) { ok = false; break; }
    }
    if (ok) cands.push(digs.join(''));
  }

  const count = cands.length;
  if (count === 0) return { candidateCount: 0, suggestion: null, candidates: [] };
  const listed = count <= 30 ? cands.slice() : [];
  if (count === 1) return { candidateCount: 1, suggestion: cands[0], candidates: listed };

  const guessed = new Set();
  let hasHistory = false;
  for (const r of history) {
    if (r.guess.length === digits) { hasHistory = true; guessed.add(r.guess); }
  }
  // 無紀錄開局：固定好懂的開局猜（熵同分抽樣會選到怪數字如 651，Android 1.0.3 教訓）
  if (!hasHistory) {
    let opening;
    if (allowRepeat && digits >= 4) opening = '001234'.slice(0, digits);
    else opening = (allowLeadingZero ? '012345' : '123456').slice(0, digits);
    return { candidateCount: count, suggestion: opening, candidates: listed };
  }

  // 熵最大化：評估池抽樣，種子隨歷史變化
  let seed = (0x9e3779b9 ^ (digits * 31 + history.length)) >>> 0;
  for (const r of history) {
    const key = `${r.guess}:${r.a}:${r.b}`;
    for (let i = 0; i < key.length; i++) seed = (Math.imul(seed, 31) + key.charCodeAt(i)) >>> 0;
  }
  const rng = mulberry32(seed);
  // 已猜過的永遠不再建議
  let guessable = cands.filter((c) => !guessed.has(c));
  if (guessable.length === 0) guessable = cands;
  const guessPool = sample(guessable, 300, rng);
  const evalPool = sample(cands, 2000, rng);
  const m = evalPool.length;

  let best = guessPool[0];
  let bestEnt = -1;
  let bestExp = Infinity;
  for (const g of guessPool) {
    const buckets = new Map();
    for (const c of evalPool) {
      const f = feedback(g, c);
      const k = f[0] * 16 + f[1];
      buckets.set(k, (buckets.get(k) || 0) + 1);
    }
    let ent = 0;
    let expRem = 0;
    for (const n of buckets.values()) {
      const p = n / m;
      ent -= p * Math.log2(p);
      expRem += p * n;
    }
    if (ent > bestEnt + 1e-12 || (Math.abs(ent - bestEnt) <= 1e-12 && expRem < bestExp)) {
      bestEnt = ent;
      bestExp = expRem;
      best = g;
    }
  }
  return { candidateCount: count, suggestion: best, candidates: listed };
}

/**
 * 驗證一筆手動輸入紀錄。回傳錯誤訊息字串，合法回傳 null。
 * settings: { digits, allowRepeat, allowLeadingZero }
 */
function validateRecord(guess, a, b, settings) {
  const { digits, allowRepeat, allowLeadingZero } = settings;
  if (typeof guess !== 'string' || guess.length !== digits || !/^\d+$/.test(guess)) {
    return `猜測必須是 ${digits} 位數字`;
  }
  if (!allowLeadingZero && guess[0] === '0') return '目前設定首位不可為 0';
  if (!allowRepeat && new Set(guess).size !== digits) return '目前設定數字不可重複';
  if (!Number.isInteger(a) || !Number.isInteger(b) || a < 0 || b < 0 || a > digits || b > digits) {
    return 'A / B 必須是 0 到位數之間的整數';
  }
  if (a + b > digits) return 'A + B 不可超過位數';
  if (a === digits - 1 && b === 1) return `${digits - 1}A1B 不可能發生（剩一位不是對就是錯）`;
  return null;
}

module.exports = { feedback, solve, validateRecord, validShape };
