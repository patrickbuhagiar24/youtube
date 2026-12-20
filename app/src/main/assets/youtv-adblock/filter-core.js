(function (globalScope) {
  "use strict";

  const BASE_BLOCKED_HOSTS = [
    "doubleclick.net", "googlesyndication.com", "googleadservices.com",
    "adservice.google.com", "adnxs.com", "adsrvr.org", "taboola.com",
    "outbrain.com", "criteo.com", "scorecardresearch.com", "adform.net",
    "pubmatic.com", "openx.net", "rubiconproject.com", "yieldmo.com",
    "smartadserver.com", "moatads.com", "amazon-adsystem.com",
    "casalemedia.com", "adsafeprotected.com", "advertising.com",
    "bidswitch.net", "sharethrough.com", "sovrn.com", "lijit.com",
    "quantserve.com", "hotjar.com", "adroll.com", "teads.tv"
  ];

  const PROTECTED_VIDEO_HOSTS = [
    "youtube.com", "youtube-nocookie.com", "googlevideo.com", "ytimg.com",
    "twitch.tv", "ttvnw.net", "vimeo.com", "vimeocdn.com",
    "dailymotion.com", "dmcdn.net", "vidio.com", "netflix.com",
    "nflxvideo.net", "nflximg.net", "primevideo.com", "amazonvideo.com"
  ];

  // Only modifiers that safely apply unconditionally to whole-host network rules.
  const SAFE_WHOLE_HOST_MODIFIERS = new Set(["all", "important"]);
  const VIDEO_AD_PATH_PREFIXES = ["/pagead/", "/api/stats/ads", "/ptracking"];

  function isAtOrBelow(host, domain) {
    return host === domain || host.endsWith("." + domain);
  }

  function isProtectedVideoHost(host) {
    return PROTECTED_VIDEO_HOSTS.some((domain) => isAtOrBelow(host, domain));
  }

  function normalizeHost(rawHost) {
    const host = rawHost.toLowerCase().replace(/^\.+|\.+$/g, "");
    if (!host || host.includes("..") || !host.includes(".")) return null;
    if (!/^[a-z0-9.-]+$/.test(host)) return null;
    return host;
  }

  function hasSafeModifiers(optionsPart) {
    if (!optionsPart) return true;
    const tokens = optionsPart.split(",").map((t) => t.trim().toLowerCase()).filter(Boolean);
    if (!tokens.length) return true;
    return tokens.every((token) => SAFE_WHOLE_HOST_MODIFIERS.has(token));
  }

  function parseFilterLine(line) {
    if (typeof line !== "string") return null;
    const rule = line.trim();
    if (!rule || rule.startsWith("!") || rule.startsWith("[")) return null;
    if (rule.includes("##") || rule.includes("#@#") || rule.includes("#?#") || rule.includes("#$#")) {
      return null;
    }

    const isException = rule.startsWith("@@");
    const body = isException ? rule.slice(2) : rule;
    const dollarIndex = body.indexOf("$");
    const patternPart = dollarIndex >= 0 ? body.slice(0, dollarIndex) : body;
    const optionsPart = dollarIndex >= 0 ? body.slice(dollarIndex + 1) : "";

    if (!hasSafeModifiers(optionsPart)) return null;

    const match = patternPart.match(/^\|\|([a-z0-9.-]+)\^$/i);
    if (!match) return null;

    const host = normalizeHost(match[1]);
    if (!host) return null;

    if (!isException && isProtectedVideoHost(host)) return null;
    return { type: isException ? "allow" : "block", host };
  }

  // Backward-compatible helper returning only host-block entries.
  function parseHostRule(line) {
    const parsed = parseFilterLine(line);
    return parsed && parsed.type === "block" ? parsed.host : null;
  }

  function buildFilterState(listTexts, baseHosts = BASE_BLOCKED_HOSTS) {
    const blocked = new Set(baseHosts);
    const allowed = new Set();

    for (const text of listTexts) {
      if (typeof text !== "string") continue;
      for (const line of text.split(/\r?\n/)) {
        const parsed = parseFilterLine(line);
        if (!parsed) continue;
        if (parsed.type === "allow") {
          allowed.add(parsed.host);
        } else {
          blocked.add(parsed.host);
        }
      }
    }

    // Remove exact hosts explicitly exempted by @@ rules so lookups stay clean.
    for (const allowHost of allowed) {
      blocked.delete(allowHost);
    }

    return {
      blockedHosts: Array.from(blocked),
      allowHosts: Array.from(allowed)
    };
  }

  function blockedByVideoRule(url) {
    const host = url.hostname.toLowerCase();
    if (isAtOrBelow(host, "youtube.com") || isAtOrBelow(host, "youtube-nocookie.com")) {
      return VIDEO_AD_PATH_PREFIXES.some((prefix) => url.pathname.startsWith(prefix));
    }
    return false;
  }

  function matchesDomainSet(host, domainSet) {
    if (!domainSet || domainSet.size === 0) return false;
    let candidate = host;
    while (candidate) {
      if (domainSet.has(candidate)) return true;
      const dot = candidate.indexOf(".");
      if (dot < 0) break;
      candidate = candidate.slice(dot + 1);
    }
    return false;
  }

  function shouldBlockUrl(rawUrl, blockedSet, allowSet) {
    let url;
    try {
      url = new URL(rawUrl);
    } catch (_) {
      return false;
    }

    if (url.protocol !== "http:" && url.protocol !== "https:") return false;

    const host = url.hostname.toLowerCase();
    if (blockedByVideoRule(url)) return true;
    if (isProtectedVideoHost(host)) return false;
    if (matchesDomainSet(host, allowSet)) return false;
    return matchesDomainSet(host, blockedSet);
  }

  const api = {
    BASE_BLOCKED_HOSTS,
    PROTECTED_VIDEO_HOSTS,
    isAtOrBelow,
    isProtectedVideoHost,
    parseFilterLine,
    parseHostRule,
    buildFilterState,
    blockedByVideoRule,
    matchesDomainSet,
    shouldBlockUrl
  };

  globalScope.YouTVFilterCore = api;
  if (typeof module !== "undefined" && module.exports) {
    module.exports = api;
  }
})(typeof globalThis !== "undefined" ? globalThis : self);
