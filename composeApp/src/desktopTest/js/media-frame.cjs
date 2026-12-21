/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const source = fs.readFileSync(require.resolve("../../desktopMain/native/windows/media_player.inc"), "utf8");
const script = source.split("<script>")[1].split("</script>")[0];

function frame(path) {
    const events = [];
    let duration = 90;
    const player = {
        loadVideoById: (id, start) => events.push(["load", id, start]),
        cueVideoById: (id, start) => events.push(["cue", id, start]),
        getDuration: () => duration, getCurrentTime: () => 4, getPlayerState: () => 1,
        isMuted: () => false, mute: () => events.push("mute"), unMute: () => events.push("unmute"),
        pauseVideo: () => events.push("pause"), playVideo: () => events.push("play"),
        seekTo: position => events.push(position)
    };
    const window = {};
    const document = { hidden: false, addEventListener(name, handler) { this[name] = handler; } };
    let config;
    vm.runInNewContext(script, {
        window, document, location: { pathname: path, origin: "https://app.invalid" },
        YT: { Player: function (_, options) { config = options; return player; } }
    });
    window.onYouTubeIframeAPIReady();
    return { window, document, events, config, live() { duration = 0; } };
}

assert.equal(frame("/unexpected/path").config, undefined);
const {window, document, config, events, live} = frame("/abc123_4-56");
assert.equal(config.videoId, "abc123_4-56");
assert.equal(config.playerVars.controls, 1);
assert.equal(config.playerVars.origin, "https://app.invalid");
assert.equal(window.selectItem("98765432101"), false);
window.transport(120);
assert.equal(events.length, 0);
config.events.onReady();
for (const action of [121, 120, 122, 123, 124, 125, 135000, 140001]) window.transport(action);
assert.deepEqual(events, ["play", "pause", "play", 0, 34, "mute", "unmute", 45]);
events.length = 0;
live();
window.transport(123);
window.transport(136000);
document.hidden = true;
document.visibilitychange();
window.transport(120);
document.hidden = false;
document.visibilitychange();
assert.deepEqual(events, ["pause"]);
config.events.onError({data: 150});
window.transport(120);
assert.deepEqual(events, ["pause"]);
assert.equal(window.readPlayer().error, 150);
assert.equal(window.selectItem("bad/id"), false);
assert.equal(window.selectItem("98765432101"), true);
assert.equal(window.readPlayer().id, "98765432101");
assert.equal(window.readPlayer().error, 0);
window.setActive(false);
assert.equal(window.selectItem("12345678901"), true);
assert.deepEqual(events, ["pause", ["load", "98765432101", 0], "pause", ["cue", "12345678901", 0]]);
console.log("PASS provider transport, queue handoff, live playback, visibility and errors");
