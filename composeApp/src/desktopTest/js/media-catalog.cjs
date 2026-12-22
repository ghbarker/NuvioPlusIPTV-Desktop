/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
// Run with node composeApp/src/desktopTest/js/media-catalog.cjs.
const fs = require('node:fs');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../../desktopMain/native/windows/media_room.inc'), 'utf8');
const script = source.split('LR"CAT(')[1].split(')CAT"')[0];

function show(host, pathname, consent = false, live = false) {
    const origin = 'https://' + host;
    const row = {
        getClientRects: () => [1],
        closest: () => null,
        querySelector(selector) {
            if (selector.startsWith('a[')) return {href: '/watch?v=abcdefghijk&secret=never'};
            if (selector === 'img') return {src: 'https://i.ytimg.com/p.jpg?query=never'};
            if (selector.includes('overlay-style="LIVE"')) return live ? {} : null;
            return {textContent: 'Demo'};
        }
    };
    const document = { querySelector: () => consent, querySelectorAll: () => [row, row] };
    const location = { origin, pathname, href: origin + pathname };
    return vm.runInNewContext(script, {URL, document, location});
}

for (const host of ['www.youtube.com', 'music.youtube.com']) {
    const result = show(host, '/');
    assert.equal(result.cards.length, 1);
    assert.equal(result.cards[0].path, '/watch?v=abcdefghijk');
    assert.equal(result.cards[0].live, false);
    assert.ok(!JSON.stringify(result).includes('never'));
    assert.ok(show(host, '/watch').web);
    assert.ok(show(host, '/', true).web);
}
assert.equal(show('www.youtube.com', '/', false, true).cards[0].live, true);
assert.equal(show('music.youtube.com', '/', false, true).cards[0].live, false);
assert.ok(show('accounts.google.com', '/').web);
console.log('PASS both catalogues, consent, sign-in, playback, duplicate and query filtering');
