'use strict';
/* 紗奈解題助手 PC 版 — renderer 邏輯。
 * 核心解題/解析經 preload 共用 src/core；截圖與 OCR 經 IPC 交主行程。 */

const $ = (id) => document.getElementById(id);

const state = {
  settings: { digits: 3, allowRepeat: false, allowLeadingZero: true },
  records: [],        // 已套用紀錄 [{guess,a,b}]
  pending: [],        // 待確認紀錄 [{guess,a,b,conflict}]
  alwaysOnTop: false,
  busy: false,
};

/* ---------- 持久化（只存本機 localStorage，不上傳） ---------- */
function save() {
  try {
    localStorage.setItem('sana-solver-pc', JSON.stringify({
      settings: state.settings,
      records: state.records,
      alwaysOnTop: state.alwaysOnTop,
    }));
  } catch (_) { /* 存不了不影響使用 */ }
}
function load() {
  try {
    const raw = localStorage.getItem('sana-solver-pc');
    if (!raw) return;
    const data = JSON.parse(raw);
    if (data.settings) state.settings = { ...state.settings, ...data.settings };
    if (Array.isArray(data.records)) state.records = data.records;
    state.alwaysOnTop = Boolean(data.alwaysOnTop);
  } catch (_) { /* 壞資料就用預設 */ }
}

function setStatus(msg) { $('status').textContent = msg || ''; }

const sameRecord = (x, y) => x.guess === y.guess && x.a === y.a && x.b === y.b;

/* ---------- 畫面更新 ---------- */
function render() {
  const { digits, allowRepeat, allowLeadingZero } = state.settings;
  $('digits').value = String(digits);
  $('allow-repeat').checked = allowRepeat;
  $('allow-leading-zero').checked = allowLeadingZero;
  $('pin-btn').setAttribute('aria-pressed', String(state.alwaysOnTop));

  // 紀錄列表
  const list = $('records');
  list.innerHTML = '';
  state.records.forEach((r, i) => {
    const li = document.createElement('li');
    li.innerHTML = `<span class="guess"></span><span></span><span class="spacer"></span>`;
    li.children[0].textContent = r.guess;
    li.children[1].textContent = `${r.a}A${r.b}B`;
    const del = document.createElement('button');
    del.className = 'icon-btn';
    del.title = '刪除這筆';
    del.innerHTML = '<svg class="icon"><use href="#i-trash"/></svg>';
    del.addEventListener('click', () => {
      state.records.splice(i, 1);
      save(); render();
      setStatus(`已刪除 ${r.guess} → ${r.a}A${r.b}B`);
    });
    li.appendChild(del);
    list.appendChild(li);
  });
  $('records-empty').hidden = state.records.length > 0;

  // 待確認區
  $('pending-card').hidden = state.pending.length === 0;
  const plist = $('pending');
  plist.innerHTML = '';
  state.pending.forEach((r, i) => {
    const li = document.createElement('li');
    li.innerHTML = `<span class="guess"></span><span></span>`;
    li.children[0].textContent = r.guess;
    li.children[1].textContent = `${r.a}A${r.b}B`;
    if (r.conflict) {
      const badge = document.createElement('span');
      badge.className = 'conflict-badge';
      badge.innerHTML = '<svg class="icon"><use href="#i-alert"/></svg>衝突';
      badge.title = '同一猜測在不同辨識路徑讀到不同 A/B，請刪掉讀錯的那筆';
      li.appendChild(badge);
    }
    const spacer = document.createElement('span');
    spacer.className = 'spacer';
    li.appendChild(spacer);
    const del = document.createElement('button');
    del.className = 'icon-btn';
    del.title = '刪除這筆待確認';
    del.innerHTML = '<svg class="icon"><use href="#i-x"/></svg>';
    del.addEventListener('click', () => {
      state.pending.splice(i, 1);
      render();
    });
    li.appendChild(del);
    plist.appendChild(li);
  });

  // 候選與建議
  const result = window.sana.solve(digits, allowRepeat, allowLeadingZero, state.records);
  $('candidate-count').textContent = String(result.candidateCount);
  const note = $('suggestion-note');
  const copyBtn = $('copy-btn');
  if (result.candidateCount === 0) {
    $('suggestion').textContent = '–';
    copyBtn.disabled = true;
    note.hidden = false;
    note.textContent = '候選變 0，紀錄互相矛盾。檢查是否有 OCR 讀錯或輸入錯誤，刪掉錯的那筆再試。';
  } else if (state.pending.length > 0) {
    // 未套用前不給建議，避免重複建議已猜過的數字（Android 1.0.6 行為）
    $('suggestion').textContent = '–';
    copyBtn.disabled = true;
    note.hidden = false;
    note.textContent = `有 ${state.pending.length} 筆待確認紀錄，先核對套用後再看建議。`;
  } else {
    $('suggestion').textContent = result.suggestion || '–';
    copyBtn.disabled = !result.suggestion;
    copyBtn.dataset.value = result.suggestion || '';
    note.hidden = result.candidateCount !== 1;
    if (result.candidateCount === 1) note.textContent = '只剩一個候選，答案鎖定了。';
  }

  // 候選 <=30 列全部（點一下複製）
  const chips = $('candidates');
  chips.innerHTML = '';
  chips.hidden = result.candidates.length === 0 || result.candidateCount > 30;
  if (!chips.hidden) {
    for (const c of result.candidates) {
      const chip = document.createElement('button');
      chip.className = 'chip';
      chip.textContent = c;
      chip.title = '點一下複製';
      chip.addEventListener('click', async () => {
        await window.sana.copyText(c);
        setStatus(`已複製 ${c}`);
      });
      chips.appendChild(chip);
    }
  }
}

/* ---------- 設定變更（比照 Android） ---------- */
function onSettingsChange(kind) {
  const next = {
    digits: parseInt($('digits').value, 10),
    allowRepeat: $('allow-repeat').checked,
    allowLeadingZero: $('allow-leading-zero').checked,
  };
  const prev = state.settings;
  if (kind === 'digits' || kind === 'repeat') {
    const cleared = state.records.length + state.pending.length;
    state.records = [];
    state.pending = [];
    if (cleared > 0) setStatus(`設定已變更，清空 ${cleared} 筆舊紀錄`);
  } else if (kind === 'leadingZero' && prev.allowLeadingZero && !next.allowLeadingZero) {
    const before = state.records.length + state.pending.length;
    state.records = state.records.filter((r) => r.guess[0] !== '0');
    state.pending = state.pending.filter((r) => r.guess[0] !== '0');
    const removed = before - state.records.length - state.pending.length;
    if (removed > 0) setStatus(`首位改不可為 0，移除 ${removed} 筆首位 0 的紀錄`);
  }
  state.settings = next;
  save(); render();
}

/* ---------- 待確認匯入（文字 / OCR 共用） ---------- */
function addPending(records, conflictGuesses, sourceLabel) {
  const conflicts = new Set(conflictGuesses || []);
  let skipped = 0;
  let added = 0;
  for (const r of records) {
    if (state.records.some((e) => sameRecord(e, r))
        || state.pending.some((e) => sameRecord(e, r))) {
      skipped++;
      continue;
    }
    state.pending.push({ ...r, conflict: conflicts.has(r.guess) });
    added++;
  }
  $('pending-skipped').textContent = skipped > 0 ? `已略過 ${skipped} 筆已套用/重複` : '';
  render();
  if (added > 0) {
    setStatus(`${sourceLabel}讀到 ${added} 筆新紀錄${skipped ? `，略過 ${skipped} 筆` : ''}，請在待確認區核對後套用`);
  } else if (records.length > 0) {
    setStatus(`${sourceLabel}讀到的紀錄都已套用過（略過 ${skipped} 筆），沒有新紀錄`);
  } else {
    setStatus(`${sourceLabel}沒讀到紀錄。可能畫面文字太小或被擋住，可展開下方除錯區看原始文字，或改用手動輸入/貼上文字。`);
    $('debug').open = true;
  }
}

function handleOcrResult(result, sourceLabel) {
  if (!result || !result.ok) {
    setStatus(result && result.error ? result.error : `${sourceLabel}失敗，請改用手動輸入或貼上文字。`);
    $('debug').open = true;
    return;
  }
  $('debug-text').textContent = result.rawText || '（OCR 沒有讀到任何文字）';
  const label = result.displayCount > 1
    ? `${sourceLabel}（共擷取 ${result.displayCount} 個螢幕）`
    : sourceLabel;
  addPending(result.records, result.conflictGuesses, label);
  if (result.records.length > 0 && result.records.length <= 2) {
    setStatus(`${$('status').textContent}。讀到的筆數偏少，可能漏看，可捲動紀錄畫面再識別一次累積補齊。`);
  }
}

async function runOcr(task, busyLabel, sourceLabel) {
  if (state.busy) return;
  state.busy = true;
  $('capture-btn').disabled = true;
  setStatus(busyLabel);
  try {
    const result = await task();
    handleOcrResult(result, sourceLabel);
  } catch (err) {
    setStatus(`${sourceLabel}失敗：${err && err.message ? err.message : err}。可改用手動輸入或貼上文字。`);
  } finally {
    state.busy = false;
    $('capture-btn').disabled = false;
  }
}

function ocrDataUrl(dataUrl, sourceLabel) {
  return runOcr(
    () => window.sana.ocrImage(dataUrl, state.settings.digits),
    'OCR 辨識中…',
    sourceLabel
  );
}

/* ---------- 事件 ---------- */
function init() {
  load();
  render();
  window.sana.getVersion().then((v) => { $('version-badge').textContent = `v${v}`; });
  if (state.alwaysOnTop) window.sana.setAlwaysOnTop(true);

  $('digits').addEventListener('change', () => onSettingsChange('digits'));
  $('allow-repeat').addEventListener('change', () => onSettingsChange('repeat'));
  $('allow-leading-zero').addEventListener('change', () => onSettingsChange('leadingZero'));

  $('pin-btn').addEventListener('click', async () => {
    state.alwaysOnTop = !state.alwaysOnTop;
    await window.sana.setAlwaysOnTop(state.alwaysOnTop);
    save(); render();
    setStatus(state.alwaysOnTop ? '已開啟永遠置頂' : '已取消置頂');
  });

  $('copy-btn').addEventListener('click', async () => {
    const v = $('copy-btn').dataset.value;
    if (!v) return;
    await window.sana.copyText(v);
    setStatus(`已複製建議 ${v}`);
  });

  $('clear-btn').addEventListener('click', () => {
    const n = state.records.length;
    state.records = [];
    save(); render();
    setStatus(n > 0 ? `已清空 ${n} 筆紀錄` : '目前沒有紀錄');
  });

  $('add-form').addEventListener('submit', (e) => {
    e.preventDefault();
    const guess = $('add-guess').value.trim();
    const a = parseInt($('add-a').value, 10);
    const b = parseInt($('add-b').value, 10);
    const errBox = $('add-error');
    const err = window.sana.validateRecord(guess, a, b, state.settings);
    if (err) {
      errBox.textContent = err;
      errBox.hidden = false;
      return;
    }
    if (state.records.some((r) => sameRecord(r, { guess, a, b }))) {
      errBox.textContent = '這筆紀錄已經存在了';
      errBox.hidden = false;
      return;
    }
    errBox.hidden = true;
    state.records.push({ guess, a, b });
    $('add-guess').value = '';
    $('add-a').value = '';
    $('add-b').value = '';
    $('add-guess').focus();
    save(); render();
    setStatus(`已新增 ${guess} → ${a}A${b}B`);
  });

  $('parse-text-btn').addEventListener('click', () => {
    const text = $('paste-text').value;
    if (!text.trim()) { setStatus('先把紀錄文字貼進上方欄位'); return; }
    const records = window.sana.parseText(text, state.settings.digits);
    $('debug-text').textContent = `--- 貼上文字 ---\n${text}`;
    addPending(records, [], '文字解析');
  });

  $('capture-btn').addEventListener('click', () => {
    runOcr(
      () => window.sana.captureScreen(state.settings.digits),
      '截圖識別中（視窗會短暫隱藏）…',
      '截圖識別'
    );
  });

  $('apply-btn').addEventListener('click', () => {
    let applied = 0;
    for (const r of state.pending) {
      if (!state.records.some((e) => sameRecord(e, r))) {
        state.records.push({ guess: r.guess, a: r.a, b: r.b });
        applied++;
      }
    }
    state.pending = [];
    $('pending-skipped').textContent = '';
    save(); render();
    setStatus(`已套用 ${applied} 筆紀錄`);
  });

  $('cancel-pending-btn').addEventListener('click', () => {
    const n = state.pending.length;
    state.pending = [];
    $('pending-skipped').textContent = '';
    render();
    setStatus(`已取消 ${n} 筆待確認紀錄`);
  });

  // Ctrl+V 貼上圖片（文字貼上維持正常行為，不攔截）
  document.addEventListener('paste', (e) => {
    const items = e.clipboardData && e.clipboardData.items;
    if (!items) return;
    for (const item of items) {
      if (item.type.startsWith('image/')) {
        e.preventDefault();
        const file = item.getAsFile();
        if (!file) return;
        const reader = new FileReader();
        reader.onload = () => ocrDataUrl(reader.result, '貼上圖片');
        reader.readAsDataURL(file);
        return;
      }
    }
  });

  // 拖放圖片
  let dragDepth = 0;
  document.addEventListener('dragenter', (e) => {
    e.preventDefault();
    dragDepth++;
    $('drop-overlay').hidden = false;
  });
  document.addEventListener('dragleave', () => {
    dragDepth--;
    if (dragDepth <= 0) { dragDepth = 0; $('drop-overlay').hidden = true; }
  });
  document.addEventListener('dragover', (e) => e.preventDefault());
  document.addEventListener('drop', (e) => {
    e.preventDefault();
    dragDepth = 0;
    $('drop-overlay').hidden = true;
    const file = e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files[0];
    if (!file) return;
    if (!file.type.startsWith('image/')) {
      setStatus('拖進來的不是圖片檔，請拖圖片，或改用貼上文字/手動輸入。');
      return;
    }
    const reader = new FileReader();
    reader.onload = () => ocrDataUrl(reader.result, '拖放圖片');
    reader.readAsDataURL(file);
  });

  window.sana.onOcrProgress(({ pass, total }) => {
    if (state.busy) setStatus(`OCR 辨識中（第 ${pass}/${total} 路）…`);
  });
}

init();
