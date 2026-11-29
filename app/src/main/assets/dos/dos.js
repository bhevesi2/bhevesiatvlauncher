// The launcher's DOS player: DOSBox (js-dos emulators, WebAssembly) on a canvas.
// The game, its dosbox.conf and the changes saved last time come from the launcher
// (/game/...); keys come from the launcher too (dosKey), as DOSBox key codes.
(function () {
    "use strict";
    var host = window.Otthon || {
        ready: function () {}, failed: function (m) { console.error(m); }, exited: function () {},
        saved: function () {}, log: function (m) { console.log(m); }
    };

    // the sound starts without a touch on the screen: every AudioContext is remembered to be woken
    var contexts = [];
    var AC = window.AudioContext || window.webkitAudioContext;
    if (AC) {
        var Wrapped = function (o) {
            var c = new AC(o);
            contexts.push(c);
            return c;
        };
        Wrapped.prototype = AC.prototype;
        window.AudioContext = Wrapped;
    }
    function wake() {
        for (var i = 0; i < contexts.length; i++) {
            if (contexts[i].state === "suspended") contexts[i].resume().catch(function () {});
        }
    }

    var canvas = document.getElementById("screen");
    var g = canvas.getContext("2d");
    var fw = 0, fh = 0, rgba = new Uint8ClampedArray(0), image = null;

    function fit() {
        if (fw === 0 || fh === 0) return;
        var W = window.innerWidth, H = window.innerHeight;
        // DOS pictures were made for a 4:3 screen, whatever their pixels
        var aspect = 4 / 3;
        var w = W, h = W / aspect;
        if (h > H) { h = H; w = H * aspect; }
        canvas.style.width = Math.round(w) + "px";
        canvas.style.height = Math.round(h) + "px";
        canvas.style.left = Math.round((W - w) / 2) + "px";
        canvas.style.top = Math.round((H - h) / 2) + "px";
    }
    window.addEventListener("resize", fit);

    function size(w, h) {
        fw = w; fh = h;
        canvas.width = w; canvas.height = h;
        rgba = new Uint8ClampedArray(w * h * 4);
        image = new ImageData(rgba, w, h);
        fit();
    }

    function bytes(url) {
        return fetch(url).then(function (r) {
            if (!r.ok) return null;
            return r.arrayBuffer().then(function (b) { return b.byteLength ? new Uint8Array(b) : null; });
        }).catch(function () { return null; });
    }

    function text(url) {
        return fetch(url).then(function (r) { return r.ok ? r.text() : null; }).catch(function () { return null; });
    }

    function base64(u8) {
        var s = "", chunk = 0x8000;
        for (var i = 0; i < u8.length; i += chunk) s += String.fromCharCode.apply(null, u8.subarray(i, i + chunk));
        return btoa(s);
    }

    var ci = null;

    window.dosKey = function (code, down) {
        wake();
        if (ci) ci.sendKeyEvent(code, !!down);
    };
    window.dosPause = function (p) {
        if (!ci) return;
        if (p) ci.pause(); else { ci.resume(); wake(); }
    };
    window.dosMute = function (m) {
        if (!ci) return;
        if (m) ci.mute(); else ci.unmute();
    };
    // what the game wrote to its "disk" since it was unpacked: kept by the launcher for next time
    window.dosSave = function (tag) {
        if (!ci) { host.saved(tag || "", ""); return; }
        ci.persist(true).then(function (c) {
            host.saved(tag || "", c && c.length ? base64(c) : "");
        }).catch(function (e) {
            host.log("save: " + e);
            host.saved(tag || "", "");
        });
    };

    emulators.pathPrefix = location.origin + "/emulators/";

    Promise.all([bytes("/game/game.zip"), text("/game/dosbox.conf"), bytes("/game/changes.zip")]).then(function (got) {
        var game = got[0], conf = got[1], changes = got[2];
        if (!game) throw new Error("the game could not be read");
        var init = [game];
        if (conf) init.push({ dosboxConf: conf, jsdosConf: { version: "8" } });
        if (changes) init.push(changes);
        return emulators.dosboxDirect(init, { audioWorklet: true });
    }).then(function (c) {
        ci = c;
        var ev = ci.events();
        ev.onFrameSize(size);
        ev.onFrame(function (rgb, rgbaFrame) {
            var frame = rgb !== null ? rgb : rgbaFrame;
            if (frame === null || image === null) return;
            var step = frame.length === rgba.length ? 4 : 3;
            for (var o = 0, f = 0; o < rgba.length; o += 4, f += step) {
                rgba[o] = frame[f];
                rgba[o + 1] = frame[f + 1];
                rgba[o + 2] = frame[f + 2];
                rgba[o + 3] = 255;
            }
            g.putImageData(image, 0, 0);
        });
        ev.onExit(function () { host.exited(); });
        var ended = false;
        ev.onMessage(function () {
            var line = Array.prototype.slice.call(arguments).join(" ");
            if (!ended && line.indexOf("OTTHON-GAME-ENDED") >= 0) {
                ended = true;
                host.exited();
            } else if (line.indexOf("[LOG_") < 0) host.log(line);
        });
        size(ci.width() || 640, ci.height() || 400);
        wake();
        host.ready();
        // DOSBox does not say when the game has ended: the launcher's dosbox.conf runs a marker
        // line after the game, and DOSBox reports each line it runs (above)
    }).catch(function (e) {
        host.failed(String(e && e.message ? e.message : e));
    });
})();
