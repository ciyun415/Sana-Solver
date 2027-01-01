#!/usr/bin/env node
// 把 src/assets/*.png.b64 還原成 png（repo 透過文字通道上傳時圖片以 base64 保存）。
// png 已存在就不覆寫；CI 建置前與 npm start 前會自動執行。
const fs = require("fs");
const path = require("path");
const dir = path.join(__dirname, "..", "src", "assets");
for (const name of ["icon.png", "selftest.png"]) {
  const png = path.join(dir, name);
  const b64 = png + ".b64";
  if (fs.existsSync(png)) continue;
  if (!fs.existsSync(b64)) { console.error("missing", b64); process.exit(1); }
  fs.writeFileSync(png, Buffer.from(fs.readFileSync(b64, "utf8").replace(/\s/g, ""), "base64"));
  console.log("decoded", name);
}
