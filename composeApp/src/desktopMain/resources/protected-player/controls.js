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
        if (event.target?.tagName === 'SELECT') return;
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

    const messages = {
        widevine: 'This Windows runtime did not offer Widevine for this stream.',
        playready: 'This Windows runtime did not offer PlayReady for this stream.',
        license: 'The provider could not authorize protected playback.',
        network: 'The protected manifest or a media segment could not load.',
        stream: 'Protected playback could not start.'
    };
    let failed = false;
    function announceError(reason = 'stream') {
        if (failed) return;
        failed = true;
        opened = false;
        status.hidden = false;
        status.textContent = messages[reason] || messages.stream;
        send('error', { reason });
        publishSnapshot();
    }

    async function chooseSystem(requested) {
        const widevine = requested === 'com.widevine.alpha';
        const names = widevine ? [requested] : [requested, 'com.microsoft.playready'];
        const configs = ['avc1.42E01E', 'hvc1.1.6.L93.B0', 'vp09.00.10.08'].map(codec => ({
            initDataTypes: ['cenc'], sessionTypes: ['temporary'],
            videoCapabilities: [{contentType: 'video/mp4; codecs="' + codec + '"'}]
        }));
        configs.push({ initDataTypes: ['cenc'], sessionTypes: ['temporary'],
            audioCapabilities: [{contentType: 'audio/mp4; codecs="mp4a.40.2"'}] });
        for (const name of names) {
            try {
                const access = await navigator.requestMediaKeySystemAccess(name, configs);
                if (access.keySystem === name) return name;
            } catch (err) {
                if (err.name !== 'NotSupportedError') break;
            }
        }
        return null;
    }

    const selects = { audio: document.querySelector('#audio'), text: document.querySelector('#text') };
    const tracks = { audio: [], text: [] };
    function changeTrack(kind, index) {
        if (!opened || !Number.isInteger(index) || !Object.hasOwn(tracks, kind)) return;
        if (kind === 'text' && index === -1) player.selectTextTrack(null);
        else if (tracks[kind][index]) {
            if (kind === 'text') player.selectTextTrack(tracks.text[index]);
            else player.selectAudioTrack(tracks.audio[index]);
        }
    }
    function refreshTracks() {
        if (!opened) return;
        for (const kind of ['audio','text']) {
            const select = selects[kind];
            const list = (kind === 'audio' ? player.getAudioTracks() : player.getTextTracks()).slice(0, 64);
            tracks[kind] = list;
            const values = list.map((t, i) => ({
                label: String(t.label || t.language || (kind === 'text' ? 'Subtitles' : 'Audio') + ' ' + (i+1)).slice(0,64),
                language: String(t.language || '').slice(0,16), selected: !!t.active, forced: !!t.forced
            }));
            const signature = JSON.stringify(values);
            if (signature === select.dataset.rows) continue;
            select.dataset.rows = signature;
            select.replaceChildren();
            if (kind === 'text') select.add(new Option('Off', '-1'));
            values.forEach((v,i) => select.add(new Option(v.label, String(i), false, v.selected)));
            select.parentElement.hidden = list.length < (kind === 'audio' ? 2 : 1);
            // Send bounded messages even for multilingual channels.
            const visible = values.slice(0,12);
            while (JSON.stringify(visible).length > 1900) visible.pop();
            send('tracks', {kind, values: visible});
        }
    }
    for (const [kind,select] of Object.entries(selects)) {
        select.onchange = () => changeTrack(kind, Number(select.value));
    }
    let idle;
    const wake = () => {
        const host = document.querySelector('main');
        host.classList.remove('idle');
        clearTimeout(idle);
        if (!video.paused) idle = setTimeout(() => host.classList.add('idle'), 3200);
    };
    for (const key of ['pointermove','keydown','focusin']) document.addEventListener(key, wake);
    for (const key of ['playing','pause']) video.addEventListener(key,wake);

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

    function installRoutes(net, licenseUrl, system) {
        net.registerRequestFilter((type, request) => {
            request.allowCrossSiteCredentials = false;
            if (type === shaka.net.NetworkingEngine.RequestType.LICENSE) {
                if (request.uris.length !== 1 || request.method !== 'POST') throw new Error();
                // PlayReady can supply its own destination in the license message. Never
                // contact that address or expose saved headers to it. Only the private
                // relay can send this request to the provider the playlist configured.
                if (request.uris[0] !== licenseUrl && !system.startsWith('com.microsoft.playready')) {
                    throw new Error();
                }
                request.uris = [licenseUrl];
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

    function failureReason(error, system) {
        const category = shaka.util.Error.Category;
        const code = shaka.util.Error.Code;
        if (error?.category === category.NETWORK) return 'network';
        if (error?.category !== category.DRM) return 'stream';
        if (code && Number.isInteger(error.code) && [code.REQUESTED_KEY_SYSTEM_CONFIG_UNAVAILABLE, code.FAILED_TO_CREATE_CDM,
            code.FAILED_TO_ATTACH_TO_VIDEO].includes(error.code)) {
            return system === 'com.widevine.alpha' ? 'widevine' : 'playready';
        }
        return 'license';
    }

    async function start() {
        const owner = ++generation;
        let system;
        opened = false;
        failed = false;
        for (const s of Object.values(selects)) { s.parentElement.hidden = true; delete s.dataset.rows; }
        status.hidden = false;
        status.textContent = 'Opening protected stream…';
        try {
            if (player) {
                const old = player;
                player = undefined;
                await old.destroy();
                if (owner !== generation) return;
            }
            const response = await fetch(endpoint('bootstrap'), { credentials: 'omit', cache: 'no-store' });
            if (!response.ok) throw new Error();
            const options = await response.json();
            if (owner !== generation) return;
            if (!knownSystems.has(options.keySystem)) throw new Error();
            shaka.polyfill.installAll();
            if (!shaka.Player.isBrowserSupported()) throw new Error();
            system = await chooseSystem(options.keySystem);
            if (owner !== generation) return;
            if (!system) {
                announceError(options.keySystem === 'com.widevine.alpha' ? 'widevine' : 'playready');
                return;
            }
            player = new shaka.Player();
            const currentPlayer = player;
            currentPlayer.addEventListener('error', event => {
                if (owner !== generation || event.detail?.severity === shaka.util.Error.Severity.RECOVERABLE) return;
                announceError(failureReason(event.detail, system));
            });
            for (const event of ['trackschanged','textchanged','variantchanged','audiotrackschanged']) {
                currentPlayer.addEventListener(event, () => { if (owner === generation) refreshTracks(); });
            }
            await currentPlayer.attach(video);
            if (owner !== generation) return;
            const licenseUrl = endpoint('license');
            installRoutes(currentPlayer.getNetworkingEngine(), licenseUrl, system);
            currentPlayer.configure({
                drm: {
                    servers: { [system]: licenseUrl },
                    preferredKeySystems: [system],
                    keySystemsMapping: system === 'com.microsoft.playready.recommendation'
                        ? { 'com.microsoft.playready': system } : {},
                    advanced: {
                        [system]: {
                            persistentStateRequired: false,
                            distinctiveIdentifierRequired: false
                        }
                    }
                }
            });
            // Let Shaka start at the requested position even before the media element
            // exposes a seekable range. A late seekable range must not discard resume.
            await currentPlayer.load(options.manifest, seekRequested > 0 ? seekRequested : null);
            if (owner !== generation) return;
            if (failed) return;
            opened = true;
            status.hidden = true;
            refreshTracks();
            seekRequested = 0;
            applyRequestedPlayback();
            publishSnapshot();
        } catch (error) {
            if (owner === generation) announceError(system ? failureReason(error, system) : 'stream');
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
            case 'audio':
            case 'text':
                changeTrack(command.type, command.index);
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
    video.addEventListener('error', () => { if (opened) announceError(); });
    send('ready');
})();
