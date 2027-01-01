'use strict';
const { runSelfTest } = require('../src/main/selftest');
runSelfTest()
  .then((code) => process.exit(code))
  .catch((err) => { console.error(err); process.exit(1); });
