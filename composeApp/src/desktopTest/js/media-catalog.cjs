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

function show(host, pathname, consent = false, live = false, upcoming = false, byline = null) {
    const origin = 'https://' + host;
    const row = {
        getClientRects: () => [1],
        closest: selector => selector.includes('ytd-rich-section-renderer')
            ? {querySelector: () => ({textContent: ' Recommended   for you '})} : null,
        querySelector(selector) {
            if (selector.includes('#channel-name a')) return byline ? {href: byline} : null;
            if (selector.startsWith('a[')) return {href: '/watch?v=abcdefghijk&secret=never'};
            if (selector === 'img') return {src: 'https://i.ytimg.com/p.jpg?query=never'};
            if (selector.includes('overlay-style="LIVE"')) return live ? {} : null;
            if (selector.includes('overlay-style="UPCOMING"')) return upcoming ? {} : null;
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
const upcoming = show('www.youtube.com', '/results', false, false, true,
    'https://www.youtube.com/@Example/videos?private=never').cards[0];
assert.equal(upcoming.upcoming, true);
assert.equal(upcoming.channel, '/@Example');
assert.equal(show('www.youtube.com', '/', false, false, false,
    'https://example.org/@Example').cards[0].channel, '');
assert.ok(show('accounts.google.com', '/').web);
assert.equal(show('www.youtube.com', '/').cards[0].shelf, 'Recommended for you');
assert.equal(show('music.youtube.com', '/').cards[0].shelf, '');
assert.equal(show('www.youtube.com', '/results').cards[0].shelf, '');
console.log('PASS both catalogues, consent, sign-in, playback, duplicate and query filtering');
