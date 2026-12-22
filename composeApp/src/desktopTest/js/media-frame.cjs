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
    let video = path.split('/')[1];
    const player = {
        loadVideoById: (id, start) => events.push(["load", id, start]),
        cueVideoById: (id, start) => events.push(["cue", id, start]),
        getDuration: () => duration, getCurrentTime: () => 4, getPlayerState: () => 1,
        getVideoUrl: () => "https://www.youtube.com/watch?v=" + video,
        isMuted: () => false, mute: () => events.push("mute"), unMute: () => events.push("unmute"),
        pauseVideo: () => events.push("pause"), playVideo: () => events.push("play"),
        seekTo: position => events.push(position)
    };
    const window = {};
    const document = { hidden: false, addEventListener(name, handler) { this[name] = handler; } };
    let config;
    vm.runInNewContext(script, {
        window, document, URL, location: { pathname: path, origin: "https://app.invalid" },
        YT: { Player: function (_, options) { config = options; return player; } }
    });
    window.onYouTubeIframeAPIReady();
    return { window, document, events, config, live() { duration = 0; }, video(id) { video = id; } };
}

assert.equal(frame("/unexpected/path").config, undefined);
const {window, document, config, events, live, video} = frame("/abc123_4-56/7/41");
assert.ok(config, "the official player must open the app's resume route");
assert.equal(config.videoId, "abc123_4-56");
assert.equal(config.playerVars.start, 41);
assert.equal(config.playerVars.controls, 1);
assert.equal(config.playerVars.origin, "https://app.invalid");
assert.equal(window.selectItem("98765432101"), false);
window.transport(120);
assert.equal(events.length, 0);
config.events.onReady();
assert.equal(window.readPlayer().ticket, 7);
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
assert.equal(window.selectItem("98765432101", 8, 62), true);
assert.equal(window.readPlayer().ready, false, "must wait for the newly selected video");
assert.equal(window.selectItem("abc123_4-56", 9, 30), false,
    "an overlapping switch needs a fresh player so an old A event cannot confirm the new A");
assert.equal(window.readPlayer().ticket, 8);
config.events.onError({data: 150});
assert.equal(window.readPlayer().error, 0, "a late error from the previous video must not fail the next one");
video("98765432101");
config.events.onAutoplayBlocked();
assert.equal(window.readPlayer().id, "98765432101");
assert.equal(window.readPlayer().ready, true, "play controls stay available when autoplay is blocked");
assert.equal(window.readPlayer().ticket, 8);
assert.equal(window.readPlayer().error, 0);
window.setActive(false);
assert.equal(window.selectItem("12345678901", 9, 15), true);
assert.deepEqual(events, ["pause", ["load", "98765432101", 62], "pause", ["cue", "12345678901", 15]]);
assert.equal(frame("/abc123_4-56/7/-4").config, undefined);
assert.equal(frame("/abc123_4-56/7/9999999999").config, undefined);
const captioned = frame("/abc123_4-56/7/41/1/fr-CA").config;
assert.equal(captioned?.playerVars.cc_load_policy, 1);
assert.equal(captioned?.playerVars.cc_lang_pref, "fr-CA");
const preferred = frame("/abc123_4-56/7/41/0/pt-BR").config;
assert.equal(preferred?.playerVars.cc_lang_pref, "pt-BR");
assert.equal(preferred?.playerVars.cc_load_policy, undefined);
assert.equal(frame("/abc123_4-56/7/41/1/-").config?.playerVars.cc_lang_pref, undefined);
assert.equal(frame("/abc123_4-56/7/41/7/fr-CA").config, undefined);
assert.equal(frame("/abc123_4-56/7/41/1/<src>").config, undefined);
console.log("PASS provider transport, queue handoff, live playback, visibility and errors");
