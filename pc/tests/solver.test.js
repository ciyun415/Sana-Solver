'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { feedback, solve, validateRecord } = require('../src/core/solver');

const rec = (guess, a, b) => ({ guess, a, b });

test('feedback 基本與重複數字計算', () => {
  assert.deepStrictEqual(feedback('123', '123'), [3, 0]);
  assert.deepStrictEqual(feedback('123', '456'), [0, 0]);
  assert.deepStrictEqual(feedback('123', '321'), [1, 2]);
  // 重複數字：猜 1123、答案 1211 -> A=1（首位），共同數字次數取小值合計 3 -> B=2
  assert.deepStrictEqual(feedback('1123', '1211'), [1, 2]);
  assert.deepStrictEqual(feedback('0012', '2100'), [0, 4]);
  assert.deepStrictEqual(feedback('1111', '1112'), [3, 0]);
});

test('開局建議固定 012 / 0012，不是 651', () => {
  assert.strictEqual(solve(3, false, true, []).suggestion, '012');
  assert.strictEqual(solve(3, true, true, []).suggestion, '012');
  assert.strictEqual(solve(4, true, true, []).suggestion, '0012');
  assert.strictEqual(solve(6, true, true, []).suggestion, '001234');
  assert.strictEqual(solve(3, false, false, []).suggestion, '123');
  assert.strictEqual(solve(4, false, true, []).suggestion, '0123');
});

test('開局候選數量', () => {
  assert.strictEqual(solve(3, false, true, []).candidateCount, 720); // P(10,3)
  assert.strictEqual(solve(3, false, false, []).candidateCount, 648); // 9*9*8
  assert.strictEqual(solve(4, true, true, []).candidateCount, 10000);
});

test('已猜過的不再建議', () => {
  const history = [rec('012', 0, 1), rec('345', 0, 1), rec('678', 0, 1)];
  const r = solve(3, false, true, history);
  assert.ok(r.candidateCount > 1);
  assert.ok(!history.some((h) => h.guess === r.suggestion), `建議 ${r.suggestion} 不應是已猜過的`);
});

test('第五人格已知局例：候選含 416 / 517 / 562', () => {
  const history = [rec('012', 1, 0), rec('345', 0, 1), rec('678', 0, 1), rec('651', 0, 2)];
  const r = solve(3, false, true, history);
  assert.ok(r.candidateCount > 0 && r.candidateCount <= 30, `候選數 ${r.candidateCount}`);
  for (const expected of ['416', '517', '562']) {
    assert.ok(r.candidates.includes(expected), `候選應含 ${expected}，實際 ${r.candidates}`);
  }
  // 每個列出的候選都必須符合全部紀錄
  for (const c of r.candidates) {
    for (const h of history) assert.deepStrictEqual(feedback(h.guess, c), [h.a, h.b]);
  }
});

test('581→2A0B 後答案鎖定 591', () => {
  // 以答案 591 構造完整紀錄：012→0A1B、345→0A1B、678→0A0B、581→2A0B
  const history = [rec('012', 0, 1), rec('345', 0, 1), rec('678', 0, 0), rec('581', 2, 0)];
  const r = solve(3, false, true, history);
  assert.strictEqual(r.candidateCount, 1);
  assert.strictEqual(r.suggestion, '591');
  assert.deepStrictEqual(r.candidates, ['591']);
});

test('候選 0（紀錄矛盾）', () => {
  const history = [rec('012', 0, 0), rec('345', 0, 0), rec('678', 0, 0), rec('901', 0, 0)];
  const r = solve(3, false, true, history);
  assert.strictEqual(r.candidateCount, 0);
  assert.strictEqual(r.suggestion, null);
  assert.deepStrictEqual(r.candidates, []);
});

test('六位可重複不卡頓且建議合法', () => {
  const history = [rec('001234', 0, 1), rec('355787', 0, 3), rec('498579', 1, 2)];
  const started = Date.now();
  const r = solve(6, true, true, history);
  assert.ok(Date.now() - started < 10000, '六位求解應在 10 秒內');
  assert.ok(r.candidateCount > 0);
  assert.strictEqual(r.suggestion.length, 6);
  assert.ok(!history.some((h) => h.guess === r.suggestion));
});

test('validateRecord 驗證', () => {
  const s = { digits: 3, allowRepeat: false, allowLeadingZero: true };
  assert.strictEqual(validateRecord('012', 1, 0, s), null);
  assert.ok(validateRecord('01', 1, 0, s)); // 位數不符
  assert.ok(validateRecord('01a', 1, 0, s)); // 非數字
  assert.ok(validateRecord('011', 1, 0, s)); // 不可重複
  assert.ok(validateRecord('012', 2, 2, s)); // a+b 超位數
  assert.ok(validateRecord('012', 2, 1, s)); // 2A1B 不可能
  assert.ok(validateRecord('012', -1, 0, s));
  assert.ok(validateRecord('012', 1.5, 0, s));
  assert.ok(validateRecord('012', 1, 0, { digits: 3, allowRepeat: false, allowLeadingZero: false }));
  assert.strictEqual(validateRecord('112', 1, 0, { digits: 3, allowRepeat: true, allowLeadingZero: true }), null);
});
