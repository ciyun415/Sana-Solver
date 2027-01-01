'use strict';
/**
 * preload：把核心邏輯（src/core，與單元測試同一份）與主行程 IPC
 * 以最小介面暴露給 renderer。renderer 本身沒有 Node 權限。
 */
const { contextBridge, ipcRenderer } = require('electron');
const solver = require('../core/solver');
const parser = require('../core/parser');

contextBridge.exposeInMainWorld('sana', {
  // 核心邏輯（同步、純函式）
  solve: (digits, allowRepeat, allowLeadingZero, history) =>
    solver.solve(digits, allowRepeat, allowLeadingZero, history),
  validateRecord: (guess, a, b, settings) =>
    solver.validateRecord(guess, a, b, settings),
  parseText: (text, digits) => parser.parse(text, digits),
  // 主行程功能
  getVersion: () => ipcRenderer.invoke('get-version'),
  setAlwaysOnTop: (flag) => ipcRenderer.invoke('set-always-on-top', flag),
  copyText: (text) => ipcRenderer.invoke('copy-text', text),
  ocrImage: (dataUrl, digits) => ipcRenderer.invoke('ocr-image', { dataUrl, digits }),
  captureScreen: (digits) => ipcRenderer.invoke('capture-screen', { digits }),
  onOcrProgress: (cb) => ipcRenderer.on('ocr-progress', (_e, p) => cb(p)),
});
