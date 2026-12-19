/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

// Run with Node, playwright-core and CHROMIUM_PATH pointing at Chrome or Edge.
// The stub records the WebView2 bridge messages. No account or media source is used.
const { chromium } = require("playwright-core");
const assert = require("node:assert/strict");
const { pathToFileURL } = require("node:url");
const path = require("node:path");
const fixtures = path.join(__dirname, "../../desktopMain/resources/player-ui");
(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH, headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 1120, height: 640 } });
    const errors = [];
    page.on("pageerror", (e) => {
      console.error(e.message);
      errors.push(e.message);
    });
    await page.addInitScript(() => {
      window.actions = [];
      window.webkit = {
        messageHandlers: { player: { postMessage: (msg) => window.actions.push(msg.type) } },
      };
    });
    await page.goto(
      pathToFileURL(path.resolve(process.argv[2] || path.join(fixtures, "controls.html"))).href,
    );
    await page.evaluate(() =>
      window.playerControls({
        windowsTvMode: true,
        controlsVisible: true,
        title: "Rivers of the World",
        positionMs: 1500000,
        bufferedPositionMs: 1600000,
        durationMs: 7200000,
        showSources: true,
        showEpisodes: true,
        isPlaying: true,
        isLoading: false,
        themeAccentColor: "#eb174c",
      }),
    );
    const visible = (sel) => page.locator(sel).isVisible();
    const click = (sel) => page.locator(sel).click({ timeout: 2500 });
    await page.evaluate(() =>
      window.playerUpdate({ position: 1500, duration: 7200, bufferedPosition: 1600, paused: false }),
    );

    assert((await visible("#tvClock")) && (await visible("#tvMore")));
    assert(!(await visible('.action[data-command="speed"]')));
    await click('.action[data-command="seekBack"]');
    await click('.action[data-command="seekForward"]');
    const actions = await page.evaluate(() => window.actions);
    assert(actions.includes("seekBack") && actions.includes("seekForward"), JSON.stringify(actions));
    await click("#tvMore");
    assert(await visible('.action[data-command="speed"]'));
    await page.keyboard.press("ArrowRight");
    assert.equal(await page.evaluate(() => document.activeElement.dataset.command), "speed");
    await page.evaluate(() =>
      window.playerUpdate({ position: 1500, duration: 7200, bufferedPosition: 1600, paused: true }),
    );

    await page.keyboard.press("Escape");
    assert(!(await visible('.action[data-command="speed"]')));
    assert.equal(await page.evaluate(() => document.activeElement.id), "tvMore");
    for (const [width, height] of [
      [860, 480],
      [1120, 640],
      [1920, 1080],
      [800, 600],
      [1150, 440],
    ]) {
      await page.setViewportSize({ width, height });
      await page.waitForFunction(
        (expected) =>
          document.getElementById("playerRoot").classList.contains("tv-layout") === expected,
        width >= 860 && height >= 480,
        { timeout: 3000 },
      );
      assert.equal(await visible("#tvMore"), width >= 860 && height >= 480);
      if (width >= 860 && height >= 480) {
        await click("#tvMore");
        const bounds = await page.evaluate(() =>
          Array.from(document.querySelectorAll(".action, .header-button, .volume-control"))
            .filter((n) => n.offsetWidth)
            .map((n) => n.getBoundingClientRect().toJSON()),
        );
        assert(
          bounds.every(
            (r) => r.left >= 0 && r.right <= width + 1 && r.top >= 0 && r.bottom <= height + 1,
          ),
          JSON.stringify(bounds),
        );
        await click("#tvMore");
      }
    }
    await page.setViewportSize({ width: 1120, height: 640 });
    await page.evaluate(() =>
      window.playerControls({ windowsTvMode: true, controlsVisible: true, live: true, durationMs: 0 }),
    );
    await page.waitForSelector("#tvMore", { timeout: 3000 });
    assert(
      !(await visible('.action[data-command="seekBack"]')) &&
        !(await visible('.action[data-command="seekForward"]')),
    );
    await page.evaluate(() =>
      window.playerControls({ windowsTvMode: true, controlsVisible: true, isInPip: true }),
    );
    assert(!(await visible("#tvMore")));
    await page.evaluate(() =>
      window.playerControls({ windowsTvMode: false, controlsVisible: true, isInPip: false }),
    );
    assert(!(await visible("#tvClock")) && (await visible('.action[data-command="speed"]')));
    assert.deepEqual(errors, []);
    console.log(
      "PASS native controls fixture, clock, both commands, More, arrows, Escape, bounds across 5 sizes, live, PiP, compact",
    );
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
