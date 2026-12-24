/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
// The player's controls page as the small Guide preview, in a real browser.
// Run with node composeApp/src/desktopTest/js/guide-preview-click.cjs. Needs Playwright.
const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { chromium } = require('playwright');
const page_ = pathToFileURL(path.join(__dirname, '../../desktopMain/resources/player-ui/controls.html')).href;

(async () => {
    const browser = await chromium.launch();
    try {
        const page = await browser.newPage({ viewport: { width: 369, height: 208 } });
        await page.addInitScript(() => {
            window.sent = [];
            window.chrome = window.chrome || {};
            window.chrome.webview = { postMessage: message => window.sent.push(message), addEventListener() {} };
        });
        await page.goto(page_);
        const show = liveButtons => page.evaluate(buttons => window.playerControls(
            { title: 'Station', isPlaying: true, isLoading: false, controlsVisible: false, liveButtons: buttons }), liveButtons);
        const click = async (x, y) => {
            await page.evaluate(() => { window.sent.length = 0; });
            await page.mouse.click(x, y);
            await page.waitForTimeout(400); // a plain click pauses after a short wait
            return page.evaluate(() => window.sent.map(m => m.type).filter(type => type !== 'cursorActivity'));
        };

        await show(['guidePreview']);
        for (const x of [8, 184, 360]) for (const y of [8, 20, 60, 71, 90, 104, 150, 200]) {
            assert.deepEqual(await click(x, y), ['toggleChrome'], `a click at ${x},${y} goes full screen and nothing else`);
        }

        // Without it, as before: the picture pauses, and nothing asks for full screen.
        await page.setViewportSize({ width: 1280, height: 720 });
        await show([]);
        assert.deepEqual(await click(640, 300), ['setPlaybackStateQuiet']);
        console.log('guide preview clicks: ok');
    } finally {
        await browser.close();
    }
})().catch(error => { console.error(error); process.exit(1); });
