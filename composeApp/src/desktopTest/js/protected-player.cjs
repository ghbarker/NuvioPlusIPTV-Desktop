/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
// Run with node composeApp/src/desktopTest/js/protected-player.cjs. No browser, account or external requests.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const script = fs.readFileSync(path.join(__dirname,
    '../../desktopMain/resources/protected-player/controls.js'), 'utf8');
const playReady = 'com.microsoft.playready.recommendation';
const legacy = 'com.microsoft.playready';
const widevine = 'com.widevine.alpha';

async function exercise(requested, supported, error = null) {
    const messages = [], probes = [], selected = [];
    const elements = new Map();
    const document = {
        baseURI: 'http://127.0.0.1/fixture/',
        addEventListener() {},
        querySelector(key) {
            if (!elements.has(key)) elements.set(key, {
                addEventListener() {}, dataset: {}, parentElement: {}, replaceChildren() {}, add() {},
                seekable: { length: 1 }, buffered: { length: 0 }, readyState: 4,
                play: async () => {}, pause() {}
            });
            return elements.get(key);
        }
    };
    let receive, configured;
    const webview = {
        postMessage: json => messages.push(JSON.parse(json)),
        addEventListener: (_, fn) => { receive = data => fn({data}); }
    };
    class Player {
        static isBrowserSupported() { return true; }
        addEventListener(key, fn) { if (key === 'error') this.error = fn; }
        async attach() {}
        configure(config) { configured = config; }
        getNetworkingEngine() { return {registerRequestFilter() {}, registerResponseFilter() {}}; }
        async load() { if (error) this.error({ detail: { category: error, severity: 2 } }); }
        getAudioTracks() { return [{ language: 'en', active: true }, { language: 'fr' }]; }
        getTextTracks() { return [{ language: 'es' }]; }
        selectAudioTrack(track) { selected.push(track.language); }
        selectTextTrack(track) { selected.push(track?.language ?? 'off'); }
    }
    const navigator = {
        async requestMediaKeySystemAccess(name) {
            probes.push(name);
            if (name !== supported) throw Object.assign(new Error(), {name: 'NotSupportedError'});
            return {keySystem: name};
        }
    };
    vm.runInNewContext(script, {
        window: {chrome: {webview}}, URL, document, navigator, Option: class {},
        shaka: {polyfill: {installAll() {}}, Player,
            util: {Error: {Severity: {RECOVERABLE: 1}, Category: {DRM: 6, NETWORK: 1}}}},
        fetch: async () => ({ok: true, json: async () => ({keySystem: requested, manifest: 'demo.mpd'})})
    });
    receive({type: 'start', play: true});
    await new Promise(resolve => setImmediate(resolve));
    const reason = messages.find(m => m.type === 'error')?.reason;
    return {reason, probes, configured, selected, receive, messages};
}

(async () => {
    const denied = await exercise(widevine, legacy);
    assert.equal(denied.reason, 'widevine');
    assert.deepEqual(denied.probes, [widevine]);
    assert.equal(denied.configured, undefined);
    assert.equal((await exercise(playReady, null)).reason, 'playready');
    assert.equal((await exercise('unknown', null)).probes.length, 0);
    assert.equal((await exercise(widevine, widevine, 6)).reason, 'license');
    assert.equal((await exercise(playReady, playReady, 1)).reason, 'network');
    for (const system of [widevine, playReady, legacy]) {
        const run = await exercise(system === legacy ? playReady : system, system);
        assert.equal(run.reason, undefined);
        assert.deepEqual(Object.keys(run.configured.drm.servers), [system]);
        assert.equal(run.configured.drm.servers[system], 'http://127.0.0.1/fixture/license');
        assert.equal(run.messages.filter(m => m.type === 'tracks').length, 2);
        for (const [type, index] of [['audio', 1], ['audio', 99], ['text', 0], ['text', -1]]) {
            run.receive({type, index});
        }
        assert.deepEqual(run.selected, ['fr', 'es', 'off']);
    }
    console.log('PASS Windows player system selection, track changes and error paths');
})();
