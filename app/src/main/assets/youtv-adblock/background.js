(() => {
  "use strict";

  const core = globalThis.YouTVFilterCore;
  if (!core) {
    console.error("[YouTV Adblock] YouTVFilterCore failed to load.");
    return;
  }

  const LIST_URLS = [
    "https://easylist.to/easylist/easylist.txt",
    "https://easylist.to/easylist/easyprivacy.txt"
  ];
  const CACHE_SCHEMA_VERSION = 2;
  const REFRESH_INTERVAL_MS = 24 * 60 * 60 * 1000;
  const FETCH_TIMEOUT_MS = 15000;
  const REFRESH_ALARM = "youtv-filter-refresh";
  const RETRY_ALARM = "youtv-filter-retry";
  const RETRY_DELAYS_MINUTES = [15, 60];

  let blockedHosts = new Set(core.BASE_BLOCKED_HOSTS);
  let allowHosts = new Set();
  let refreshInFlight = null;
  let retryAttempt = 0;

  async function fetchWithTimeout(url, timeoutMs) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      return await fetch(url, { cache: "no-cache", signal: controller.signal });
    } finally {
      clearTimeout(timer);
    }
  }

  function scheduleRetry() {
    const delayMinutes = RETRY_DELAYS_MINUTES[Math.min(retryAttempt, RETRY_DELAYS_MINUTES.length - 1)];
    retryAttempt += 1;
    browser.alarms.create(RETRY_ALARM, { delayInMinutes: delayMinutes });
  }

  function clearRetry() {
    retryAttempt = 0;
    browser.alarms.clear(RETRY_ALARM);
  }

  async function performRefresh() {
    const listTexts = [];
    for (const listUrl of LIST_URLS) {
      try {
        const response = await fetchWithTimeout(listUrl, FETCH_TIMEOUT_MS);
        if (!response.ok) {
          console.warn("[YouTV Adblock] Filter list returned HTTP", response.status, listUrl);
          continue;
        }
        listTexts.push(await response.text());
      } catch (err) {
        console.warn("[YouTV Adblock] Failed to fetch filter list:", listUrl, err && err.message ? err.message : err);
      }
    }

    if (listTexts.length === 0) {
      scheduleRetry();
      return;
    }

    const nextState = core.buildFilterState(listTexts, core.BASE_BLOCKED_HOSTS);
    blockedHosts = new Set(nextState.blockedHosts);
    allowHosts = new Set(nextState.allowHosts);

    try {
      await browser.storage.local.set({
        easyListSchema: CACHE_SCHEMA_VERSION,
        easyListHosts: nextState.blockedHosts,
        easyListAllowHosts: nextState.allowHosts,
        easyListUpdatedAt: Date.now()
      });
    } catch (err) {
      console.warn("[YouTV Adblock] Failed to persist filter cache:", err && err.message ? err.message : err);
    }

    if (listTexts.length < LIST_URLS.length) {
      scheduleRetry();
    } else {
      clearRetry();
    }
  }

  function refreshLists() {
    if (!refreshInFlight) {
      refreshInFlight = performRefresh().finally(() => {
        refreshInFlight = null;
      });
    }
    return refreshInFlight;
  }

  async function initializeLists() {
    try {
      const saved = await browser.storage.local.get([
        "easyListSchema",
        "easyListHosts",
        "easyListAllowHosts",
        "easyListUpdatedAt"
      ]);

      const schemaMatches = saved.easyListSchema === CACHE_SCHEMA_VERSION;
      if (schemaMatches && Array.isArray(saved.easyListHosts)) {
        blockedHosts = new Set([...core.BASE_BLOCKED_HOSTS, ...saved.easyListHosts]);
      }
      if (schemaMatches && Array.isArray(saved.easyListAllowHosts)) {
        allowHosts = new Set(saved.easyListAllowHosts);
      }

      const stale = !schemaMatches ||
        !saved.easyListUpdatedAt ||
        Date.now() - saved.easyListUpdatedAt > REFRESH_INTERVAL_MS;
      if (stale) {
        await refreshLists();
      }
    } catch (err) {
      console.warn("[YouTV Adblock] Failed to load cached filters:", err && err.message ? err.message : err);
      await refreshLists();
    }
  }

  browser.webRequest.onBeforeRequest.addListener(
    (details) => core.shouldBlockUrl(details.url, blockedHosts, allowHosts) ? { cancel: true } : {},
    { urls: ["<all_urls>"] },
    ["blocking"]
  );

  browser.alarms.create(REFRESH_ALARM, { periodInMinutes: 1440 });
  browser.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name === REFRESH_ALARM || alarm.name === RETRY_ALARM) {
      refreshLists();
    }
  });

  initializeLists();
})();
