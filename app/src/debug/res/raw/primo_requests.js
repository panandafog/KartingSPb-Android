(function () {
    "use strict";
    const channel = window.primoNetwork;
    if (!channel || window !== window.top || location.origin !== "https://www.apex-timing.com" ||
        !location.pathname.startsWith("/gokarts/")) return;
    const entries = new WeakMap();
    function route(input) {
        const url = new URL(input, location.href);
        if (url.origin !== location.origin ||
            !/^\/gokarts\/(?:[A-Za-z_-]+\/)*[A-Za-z_-]+\.php$/.test(url.pathname) ||
            /login|logout|password|token|forgot|register|kiosk/i.test(url.pathname)) return;
        return {path: url.pathname, query: keys(url.searchParams.keys())};
    }
    function keys(items) {
        const names = [];
        for (const name of items) {
            if (/^[A-Za-z][A-Za-z0-9_]{0,39}$/.test(name) &&
                !/pass|pwd|token|secret|auth|cookie|session|mail|phone|credential|sid|qr|pin|key|address|birth|login|code/i.test(name))
                names.push(name);
            if (names.length === 30) break;
        }
        return names;
    }
    function form(body) {
        try {
            if (body instanceof FormData || body instanceof URLSearchParams) return keys(body.keys());
            if (typeof body !== "string" || body.length > 65536) return [];
            if (body.trim().startsWith("{")) return keys(Object.keys(JSON.parse(body)));
            if (body.includes("=")) return keys(new URLSearchParams(body).keys());
        } catch (_) {}
        return [];
    }
    function shape(xhr) {
        try {
            let item;
            if (xhr.responseType === "json") item = xhr.response;
            else if ((!xhr.responseType || xhr.responseType === "text") &&
                     /json/i.test(xhr.getResponseHeader("Content-Type")) && xhr.responseText.length <= 262144)
                item = JSON.parse(xhr.responseText);
            if (Array.isArray(item)) item = item[0];
            if (item && typeof item === "object") return keys(Object.keys(item));
        } catch (_) {}
        return [];
    }
    function send(event, status, start, response) {
        try {
            event.response = response;
            event.status = status;
            event.ms = Math.round(performance.now() - start);
            channel.postMessage(JSON.stringify(event));
        } catch (_) {}
    }
    const open = XMLHttpRequest.prototype.open;
    const post = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (method, input) {
        const result = open.apply(this, arguments);
        entries.delete(this);
        try {
            const event = route(input);
            if (event) {
                event.kind = "XHR";
                event.method = String(method).toUpperCase();
                entries.set(this, event);
            }
        } catch (_) {}
        return result;
    };
    XMLHttpRequest.prototype.send = function (body) {
        const event = entries.get(this);
        if (event) {
            entries.delete(this);
            const start = performance.now();
            event.fields = form(body);
            this.addEventListener("loadend", () => send(event, this.status, start, shape(this)), {once: true});
        }
        return post.apply(this, arguments);
    };
    const fetch = window.fetch;
    if (fetch) window.fetch = function (input, options) {
        const promise = fetch.apply(this, arguments);
        try {
            const request = input instanceof Request ? input : null;
            const event = route(request ? request.url : input);
            if (event) {
                event.kind = "Fetch";
                event.method = String(options && options.method || request && request.method || "GET").toUpperCase();
                event.fields = form(options && options.body);
                const start = performance.now();
                promise.then(result => send(event, result.status, start), () => send(event, 0, start));
            }
        } catch (_) {}
        return promise;
    };
})();
