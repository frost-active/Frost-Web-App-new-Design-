const { initializeApp } = require('firebase-admin/app');

initializeApp();

Object.assign(exports, require('./src/challenges'));
Object.assign(exports, require('./src/account'));