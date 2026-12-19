const LIST_URLS = [
  "https://easylist.to/easylist/easylist.txt",
  "https://easylist.to/easylist/easyprivacy.txt"
];
const REFRESH_INTERVAL_MS = 24 * 60 * 60 * 1000;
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
let blockedHosts = new Set(BASE_BLOCKED_HOSTS);

function isAtOrBelow(host, domain) {
  return host === domain || host.endsWith("." + domain);
}

function isProtectedVideoHost(host) {
  return PROTECTED_VIDEO_HOSTS.some((domain) => isAtOrBelow(host, domain));
}

function parseHostRule(line) {
  const rule = line.trim();
  if (!rule || rule.startsWith("!") || rule.startsWith("[") ||
      rule.startsWith("@@") || rule.includes("##") || rule.includes("#@#")) return null;

  // Host-only network rules are safe to implement without a full ABP parser.
  // Path, regex, exception and scriptlet syntax is deliberately left to Gecko's ETP.
  const match = rule.split("$")[0].match(/^\|\|([a-z0-9.-]+)\^$/i);
  if (!match) return null;
  const host = match[1].toLowerCase().replace(/^\.+|\.+$/g, "");
  if (!host || host.includes("..") || isProtectedVideoHost(host)) return null;
  return host;
}

function blockedByVideoRule(url) {
  if (url.hostname === "youtube.com" || url.hostname.endsWith(".youtube.com")) {
    return url.pathname.startsWith("/pagead/") ||
      url.pathname.startsWith("/api/stats/ads") ||
      url.pathname.startsWith("/ptracking");
  }
  return false;
}

function shouldBlock(rawUrl) {
  let url;
  try {
    url = new URL(rawUrl);
  } catch (_) {
    return false;
  }

  const host = url.hostname.toLowerCase();
  if (blockedByVideoRule(url)) return true;
  if (isProtectedVideoHost(host)) return false;

  let candidate = host;
  while (candidate) {
    if (blockedHosts.has(candidate)) return true;
    const dot = candidate.indexOf(".");
    if (dot < 0) break;
    candidate = candidate.slice(dot + 1);
  }
  return false;
}

browser.webRequest.onBeforeRequest.addListener(
  (details) => shouldBlock(details.url) ? { cancel: true } : {},
  { urls: ["<all_urls>"] },
  ["blocking"]
);

async function refreshLists() {
  const updatedHosts = new Set(BASE_BLOCKED_HOSTS);
  let successfulLists = 0;

  for (const listUrl of LIST_URLS) {
    try {
      const response = await fetch(listUrl, { cache: "no-cache" });
      if (!response.ok) continue;
      const text = await response.text();
      for (const line of text.split(/\r?\n/)) {
        const host = parseHostRule(line);
        if (host) updatedHosts.add(host);
      }
      successfulLists++;
    } catch (_) {
      // Retain built-in rules and any previously cached list when offline.
    }
  }

  if (successfulLists > 0) {
    blockedHosts = updatedHosts;
    await browser.storage.local.set({
      easyListHosts: Array.from(updatedHosts),
      easyListUpdatedAt: Date.now()
    });
  }
}

async function initializeLists() {
  try {
    const saved = await browser.storage.local.get(["easyListHosts", "easyListUpdatedAt"]);
    if (Array.isArray(saved.easyListHosts)) {
      blockedHosts = new Set([...BASE_BLOCKED_HOSTS, ...saved.easyListHosts]);
    }
    if (!saved.easyListUpdatedAt || Date.now() - saved.easyListUpdatedAt > REFRESH_INTERVAL_MS) {
      await refreshLists();
    }
  } catch (_) {
    await refreshLists();
  }
}

browser.alarms.create("youtv-filter-refresh", { periodInMinutes: 1440 });
browser.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === "youtv-filter-refresh") refreshLists();
});
initializeLists();
