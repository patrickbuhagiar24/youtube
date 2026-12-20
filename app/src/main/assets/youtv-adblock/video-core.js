(function (globalScope) {
  "use strict";

  const YOUTUBE_HOSTS = ["youtube.com", "youtube-nocookie.com"];

  function isYouTubeHost(hostname) {
    if (typeof hostname !== "string" || !hostname) return false;
    const host = hostname.toLowerCase();
    return YOUTUBE_HOSTS.some((domain) => host === domain || host.endsWith("." + domain));
  }

  function isWatchPath(pathname) {
    if (typeof pathname !== "string") return false;
    return pathname === "/watch" || pathname.startsWith("/shorts/");
  }

  function extractVideoId(rawUrl, baseUrl) {
    if (typeof rawUrl !== "string" || !rawUrl) return null;
    let url;
    try {
      url = baseUrl ? new URL(rawUrl, baseUrl) : new URL(rawUrl);
    } catch (_) {
      return null;
    }
    if (!isYouTubeHost(url.hostname)) return null;
    if (url.pathname === "/watch") {
      const id = url.searchParams.get("v");
      return id && /^[a-zA-Z0-9_-]{6,20}$/.test(id) ? id : null;
    }
    if (url.pathname.startsWith("/shorts/")) {
      const id = url.pathname.slice("/shorts/".length).split("/")[0];
      return id && /^[a-zA-Z0-9_-]{6,20}$/.test(id) ? id : null;
    }
    return null;
  }

  function normalizeRecommendationKey(rawUrl, baseUrl) {
    return extractVideoId(rawUrl, baseUrl);
  }

  function dedupeRecommendations(rawItems, currentVideoId, limit = 16) {
    if (!Array.isArray(rawItems) || limit <= 0) return [];
    const results = [];
    const seen = new Set();
    if (currentVideoId) seen.add(currentVideoId);

    for (const item of rawItems) {
      if (!item || typeof item.href !== "string") continue;
      const videoId = normalizeRecommendationKey(item.href);
      if (!videoId || seen.has(videoId)) continue;
      const title = typeof item.title === "string" ? item.title.trim().replace(/\s+/g, " ") : "";
      if (!title) continue;

      seen.add(videoId);
      results.push({
        id: videoId,
        href: item.href,
        title,
        channel: typeof item.channel === "string" ? item.channel.trim().replace(/\s+/g, " ") : "",
        duration: typeof item.duration === "string" ? item.duration.trim().replace(/\s+/g, " ") : "",
        image: typeof item.image === "string" ? item.image : ""
      });
      if (results.length >= limit) break;
    }
    return results;
  }

  function formatRecommendationMeta(channel, duration) {
    const parts = [];
    if (typeof channel === "string" && channel.trim()) parts.push(channel.trim());
    if (typeof duration === "string" && duration.trim()) parts.push(duration.trim());
    return parts.join(" · ");
  }

  function isEditableElement(target) {
    if (!target) return false;
    const tag = typeof target.tagName === "string" ? target.tagName.toUpperCase() : "";
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return true;
    return Boolean(target.isContentEditable);
  }

  function shouldOpenDrawerOnKey(state) {
    if (!state) return false;
    const isDown = state.key === "ArrowDown" || state.keyCode === 40;
    if (!isDown) return false;
    if (state.drawerOpen || state.isEditable) return false;
    if (!isWatchPath(state.pathname)) return false;
    return Boolean(state.hasActiveVideo && !state.videoPaused && !state.videoEnded);
  }

  const api = {
    YOUTUBE_HOSTS,
    isYouTubeHost,
    isWatchPath,
    extractVideoId,
    normalizeRecommendationKey,
    dedupeRecommendations,
    formatRecommendationMeta,
    isEditableElement,
    shouldOpenDrawerOnKey
  };

  globalScope.YouTVVideoCore = api;
  if (typeof module !== "undefined" && module.exports) {
    module.exports = api;
  }
})(typeof globalThis !== "undefined" ? globalThis : self);
