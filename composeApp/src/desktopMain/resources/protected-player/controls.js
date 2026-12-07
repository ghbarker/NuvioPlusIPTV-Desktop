'use strict';

(() => {
    const bridge = window.chrome.webview;
    const video = document.querySelector('#video');
    const status = document.querySelector('#status');
    const send = (type, extras = {}) => bridge.postMessage(JSON.stringify({ type, ...extras }));
    const endpoint = name => new URL(name, document.baseURI).href;
    const knownSystems = new Set(['com.widevine.alpha', 'com.microsoft.playready.recommendation']);
    let player;
    let generation = 0;
    let playingRequested = false;
    let seekRequested = 0;
    let opened = false;

    document.querySelector('#back').addEventListener('click', () => send('back'));
    document.addEventListener('keydown', event => {
        if (event.key === 'Escape') {
            event.preventDefault();
            send('back');
        }
    });

    function publishSnapshot() {
        const buffered = video.buffered;
        const finite = value => Number.isFinite(value) && value >= 0 ? value : 0;
        send('snapshot', {
            opening: !opened,
            loading: video.readyState < 3 && !video.ended,
            playing: !video.paused && !video.ended && video.readyState >= 3,
            ended: video.ended,
            durationMs: Math.floor(finite(video.duration) * 1000),
            positionMs: Math.floor(finite(video.currentTime) * 1000),
            bufferedMs: Math.floor(finite(buffered.length ? buffered.end(buffered.length - 1) : video.currentTime) * 1000),
            speed: finite(video.playbackRate),
            width: video.videoWidth,
            height: video.videoHeight,
            seekable: video.seekable.length > 0
        });
    }

    function announceError() {
        opened = false;
        status.hidden = false;
        status.textContent = 'Protected playback could not start.';
        send('error');
        publishSnapshot();
    }

    function applyRequestedPlayback() {
        if (!opened) return;
        if (playingRequested) {
            video.play().catch(() => {
                // The user can exercise autoplay consent through the video control.
                status.hidden = false;
                status.textContent = 'Press Play to start the protected stream.';
            });
        } else {
            video.pause();
        }
    }

    function installRoutes(net, licenseUrl) {
        net.registerRequestFilter((type, request) => {
            request.allowCrossSiteCredentials = false;
            if (type === shaka.net.NetworkingEngine.RequestType.LICENSE) {
                if (request.uris.length !== 1 || request.uris[0] !== licenseUrl || request.method !== 'POST') {
                    throw new Error();
                }
                return;
            }
            // Media requests only reach the private relay. Provider URI resolution remains in
            // memory and untrusted playlists cannot create outbound requests from WebView2.
            if (!request.uris.length || !['GET', 'HEAD'].includes(request.method)) throw new Error();
            const range = Object.entries(request.headers || {}).find(([name]) => name.toLowerCase() === 'range')?.[1];
            request.body = new TextEncoder().encode(JSON.stringify({ url: request.uris[0], method: request.method, range }));
            request.uris = [endpoint('media')];
            request.method = 'POST';
            request.headers = { 'Content-Type': 'application/json' };
        });
        net.registerResponseFilter((type, response) => {
            if (type === shaka.net.NetworkingEngine.RequestType.LICENSE) return;
            const effective = response.headers['x-nuvio-effective-source'];
            if (!effective) throw new Error();
            response.uri = effective;
            response.originalUri = effective;
        });
    }

    async function start() {
        const owner = ++generation;
        opened = false;
        status.hidden = false;
        status.textContent = 'Opening protected stream…';
        try {
            const response = await fetch(endpoint('bootstrap'), { credentials: 'omit', cache: 'no-store' });
            if (!response.ok) throw new Error();
            const options = await response.json();
            if (owner !== generation) return;
            if (!knownSystems.has(options.keySystem)) throw new Error();
            shaka.polyfill.installAll();
            if (!shaka.Player.isBrowserSupported()) throw new Error();
            if (player) await player.destroy();
            if (owner !== generation) return;
            player = new shaka.Player();
            const currentPlayer = player;
            currentPlayer.addEventListener('error', () => {
                if (owner === generation) announceError();
            });
            await currentPlayer.attach(video);
            if (owner !== generation) return;
            const licenseUrl = endpoint('license');
            installRoutes(currentPlayer.getNetworkingEngine(), licenseUrl);
            currentPlayer.configure({
                drm: {
                    servers: { [options.keySystem]: licenseUrl },
                    keySystemsMapping: {
                        'com.microsoft.playready': 'com.microsoft.playready.recommendation'
                    },
                    advanced: {
                        [options.keySystem]: {
                            persistentStateRequired: false,
                            distinctiveIdentifierRequired: false
                        }
                    }
                }
            });
            await currentPlayer.load(options.manifest);
            if (owner !== generation) return;
            opened = true;
            status.hidden = true;
            if (seekRequested > 0 && video.seekable.length) video.currentTime = seekRequested;
            seekRequested = 0;
            applyRequestedPlayback();
            publishSnapshot();
        } catch (_) {
            if (owner === generation) announceError();
        }
    }

    bridge.addEventListener('message', event => {
        const command = event.data;
        if (typeof command !== 'object' || command === null) return;
        switch (command.type) {
            case 'start':
                playingRequested = command.play === true;
                seekRequested = Number.isFinite(command.positionMs) ? Math.max(0, command.positionMs) / 1000 : 0;
                void start();
                break;
            case 'play':
            case 'pause':
                playingRequested = command.type === 'play';
                applyRequestedPlayback();
                break;
            case 'seek':
                if (opened && video.seekable.length && Number.isFinite(command.positionMs)) {
                    video.currentTime = Math.max(0, command.positionMs) / 1000;
                }
                break;
            case 'speed':
                if (Number.isFinite(command.speed) && command.speed >= 0.25 && command.speed <= 4) {
                    video.playbackRate = command.speed;
                }
                break;
            case 'volume':
                if (Number.isFinite(command.volume)) {
                    video.volume = Math.min(1, Math.max(0, command.volume));
                }
                break;
            case 'muted':
                video.muted = command.muted === true;
                break;
        }
    });
    for (const type of ['timeupdate', 'durationchange', 'playing', 'waiting', 'pause', 'ended', 'ratechange', 'seeked']) {
        video.addEventListener(type, publishSnapshot);
    }
    video.addEventListener('playing', () => { status.hidden = true; });
    video.addEventListener('error', announceError);
    send('ready');
})();
