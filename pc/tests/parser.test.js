'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { parse, parseTokens, mergePasses } = require('../src/core/parser');

const rec = (guess, a, b) => ({ guess, a, b });
const tok = (text, x, y) => ({ text, left: x, top: y, right: x + 60, bottom: y + 36 });
const keys = (records) => records.map((r) => `${r.guess}:${r.a}:${r.b}`);

test('第五人格表格座標版（含計時/分數/鍵盤干擾不誤解析）', () => {
  const tokens = [
    tok('破譯記錄', 100, 140), tok('○', 300, 140), tok('△', 370, 140),
    tok('1', 120, 210), tok('012', 200, 210), tok('1', 310, 210), tok('0', 380, 210),
    tok('2', 120, 280), tok('345', 200, 280), tok('0', 310, 280), tok('1', 380, 280),
    tok('3', 120, 350), tok('678', 200, 350), tok('0', 310, 350), tok('1', 380, 350),
    tok('4', 120, 420), tok('651', 200, 420), tok('0', 310, 420), tok('2', 380, 420),
    tok('02:31', 900, 560), tok('6/10', 1300, 560),
  ];
  ['0', '1', '2', '3', '4'].forEach((d, i) => tokens.push(tok(d, 700 + i * 140, 700)));
  ['5', '6', '7', '8', '9'].forEach((d, i) => tokens.push(tok(d, 700 + i * 140, 790)));
  assert.deepStrictEqual(keys(parseTokens(tokens, 3)),
    ['012:1:0', '345:0:1', '678:0:1', '651:0:2']);
});

test('第五人格表格文字版', () => {
  const text = '破譯記錄 ○ △\n1 012 1 0\n2 345 0 1\n3 678 0 1\n4 651 0 2\n'
    + '倒數計時 02:31 剩餘次數 6/10\n0 1 2 3 4\n5 6 7 8 9';
  assert.deepStrictEqual(keys(parse(text, 3)),
    ['012:1:0', '345:0:1', '678:0:1', '651:0:2']);
});

test('xAyB 格式（含箭頭、冒號、A/B 誤讀 4/8）', () => {
  assert.deepStrictEqual(keys(parse('123 → 0A1B\n456 2A0B', 3)), ['123:0:1', '456:2:0']);
  assert.deepStrictEqual(keys(parse('123：1A2B', 3)), ['123:1:2']);
  assert.deepStrictEqual(keys(parse('123 0418', 3)), ['123:0:1']); // 0 4(=A) 1 8(=B)
  assert.deepStrictEqual(keys(parse('123 0a1b', 3)), ['123:0:1']);
});

test('無序號 / 序號黏住 / O 誤讀', () => {
  assert.deepStrictEqual(keys(parse('012 1 0', 3)), ['012:1:0']);
  assert.deepStrictEqual(keys(parse('1012 1 0', 3)), ['012:1:0']);
  assert.deepStrictEqual(keys(parse('1 O12 1 O', 3)), ['012:1:0']);
});

test('不可能回饋與超位數不解析', () => {
  assert.deepStrictEqual(keys(parse('012 2 1', 3)), []);
  assert.deepStrictEqual(keys(parse('012 2 2', 3)), []);
  assert.deepStrictEqual(keys(parse('012 2A1B', 3)), []);
  assert.deepStrictEqual(keys(parse('012 3A1B', 3)), []);
});

test('計時與分數不誤解析', () => {
  assert.deepStrictEqual(keys(parse('02:31\n6/10\n剩餘 3 次', 3)), []);
});

test('六位表格', () => {
  assert.deepStrictEqual(keys(parse('1 001234 0 3\n2 574322 0 1', 6)),
    ['001234:0:3', '574322:0:1']);
});

test('空與無關文字', () => {
  assert.deepStrictEqual(keys(parse('', 3)), []);
  assert.deepStrictEqual(keys(parse('猜出正確的三位警號 重新開始 規則', 3)), []);
  assert.deepStrictEqual(keys(parse(null, 3)), []);
});

test('多路聯集去重（每路漏看不同筆）', () => {
  const passes = [
    [rec('355787', 0, 3), rec('498579', 1, 2), rec('788671', 2, 0)],
    [rec('355787', 0, 3), rec('788671', 2, 0)],
    [rec('001234', 0, 1), rec('355787', 0, 3), rec('498579', 1, 2)],
    [rec('788671', 2, 0)],
  ];
  const merged = mergePasses(passes);
  assert.deepStrictEqual(keys(merged.records),
    ['355787:0:3', '498579:1:2', '788671:2:0', '001234:0:1']);
  assert.strictEqual(merged.conflictGuesses.size, 0);
});

test('衝突投票：明確多數只留多數並標記', () => {
  const merged = mergePasses([
    [rec('498579', 1, 2)],
    [rec('498579', 1, 2)],
    [rec('498579', 1, 3)],
  ]);
  assert.deepStrictEqual(keys(merged.records), ['498579:1:2']);
  assert.ok(merged.conflictGuesses.has('498579'));
});

test('衝突投票：平手保留全部待使用者刪', () => {
  const merged = mergePasses([
    [rec('498579', 1, 2)],
    [rec('498579', 1, 3)],
  ]);
  assert.deepStrictEqual(keys(merged.records), ['498579:1:2', '498579:1:3']);
  assert.ok(merged.conflictGuesses.has('498579'));
});
