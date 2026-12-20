(() => {
  const YOUTUBE_HOSTS = ["youtube.com", "youtube-nocookie.com"];
  if (!YOUTUBE_HOSTS.some((host) => location.hostname === host || location.hostname.endsWith("." + host))) return;

  const AD_SELECTORS = [
    "ytd-display-ad-renderer",
    "ytd-promoted-sparkles-web-renderer",
    "ytd-action-companion-ad-renderer",
    "ytd-in-feed-ad-layout-renderer",
    "ytd-ad-slot-renderer"
  ].join(",");
  let observedVideo = null;
  let drawer = null;
  let playerMode = false;
  let originalDocumentTitle = null;
  const DRAWER_TITLE_MARKER = "__YOUTV_VIDEO_LIST_OPEN__ ";

  function deepFind(selector, root = document) {
    try {
      const found = root.querySelector(selector);
      if (found) return found;
      for (const element of root.querySelectorAll("*")) {
        if (element.shadowRoot) {
          const nested = deepFind(selector, element.shadowRoot);
          if (nested) return nested;
        }
      }
    } catch (_) {}
    return null;
  }

  function deepFindAll(selector, root = document, output = []) {
    try {
      output.push(...root.querySelectorAll(selector));
      for (const element of root.querySelectorAll("*")) {
        if (element.shadowRoot) deepFindAll(selector, element.shadowRoot, output);
      }
    } catch (_) {}
    return output;
  }

  function getVideo() {
    return deepFind("video.html5-main-video") || deepFind("#movie_player video") || deepFind("video");
  }

  function getPlayer() {
    return deepFind("#movie_player") || deepFind(".html5-video-player") || getVideo();
  }

  function applyPlayerMode() {
    const player = getPlayer();
    const video = getVideo();
    if (!player || !video) return false;

    playerMode = true;
    document.documentElement.classList.add("youtv-playback");
    player.style.setProperty("position", "fixed", "important");
    player.style.setProperty("inset", "0", "important");
    player.style.setProperty("width", "100vw", "important");
    player.style.setProperty("height", "100vh", "important");
    player.style.setProperty("max-width", "none", "important");
    player.style.setProperty("margin", "0", "important");
    player.style.setProperty("z-index", "2147483000", "important");
    player.style.setProperty("background", "#000", "important");
    player.setAttribute("tabindex", "-1");
    video.style.setProperty("width", "100%", "important");
    video.style.setProperty("height", "100%", "important");
    video.style.setProperty("object-fit", "contain", "important");
    return true;
  }

  function tryNativeFullscreen() {
    const player = getPlayer();
    if (!player || document.fullscreenElement) return;
    try {
      const request = player.requestFullscreen || player.webkitRequestFullscreen;
      if (request) {
        const result = request.call(player);
        if (result && typeof result.catch === "function") result.catch(() => {});
      }
    } catch (_) {
      // The player remains edge-to-edge using the in-page fullscreen fallback.
    }
  }

  function onVideoPlay() {
    applyPlayerMode();
    tryNativeFullscreen();
  }

  function attachVideo() {
    const video = getVideo();
    if (!video || video === observedVideo) return;
    observedVideo = video;
    video.addEventListener("play", onVideoPlay);
    video.addEventListener("playing", applyPlayerMode);
    if (!video.paused) onVideoPlay();
  }

  function removeAdCards() {
    deepFindAll(AD_SELECTORS).forEach((node) => node.remove());
    const skip = deepFind(".ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button");
    if (skip && !skip.disabled && skip.getClientRects().length) skip.click();
  }

  function createDrawer() {
    if (drawer) return drawer;
    drawer = document.createElement("aside");
    drawer.id = "youtv-video-list";
    drawer.setAttribute("role", "dialog");
    drawer.setAttribute("aria-label", "Video-video lainnya");
    drawer.hidden = true;
    const heading = document.createElement("h2");
    heading.className = "youtv-list-title";
    heading.textContent = "Video lainnya";
    drawer.appendChild(heading);
    (document.body || document.documentElement).appendChild(drawer);
    return drawer;
  }

  function collectRecommendations() {
    const results = [];
    const seen = new Set();
    const links = deepFindAll('a[href*="/watch?v="]');

    for (const link of links) {
      let url;
      try { url = new URL(link.href, location.href); } catch (_) { continue; }
      if (url.hostname !== "www.youtube.com" && !url.hostname.endsWith(".youtube.com")) continue;
      if (url.pathname !== "/watch" || !url.searchParams.get("v")) continue;
      const key = url.pathname + url.search;
      if (seen.has(key)) continue;

      const card = link.closest("ytd-compact-video-renderer, ytd-video-renderer, ytd-rich-item-renderer") || link;
      const titleNode = card.querySelector("#video-title, .title") || link;
      const image = card.querySelector("img");
      const title = (titleNode.getAttribute("title") || titleNode.textContent || link.getAttribute("aria-label") || "Video YouTube")
        .trim().replace(/\s+/g, " ");
      if (!title) continue;

      seen.add(key);
      results.push({ href: url.href, title, image: image ? (image.currentSrc || image.src || image.getAttribute("data-thumb") || "") : "" });
      if (results.length >= 16) break;
    }
    return results;
  }

  function refreshDrawer() {
    const panel = createDrawer();
    const heading = panel.querySelector(".youtv-list-title");
    panel.replaceChildren(heading);
    const items = collectRecommendations();
    if (!items.length) {
      const empty = document.createElement("div");
      empty.className = "youtv-empty";
      empty.textContent = "Belum ada rekomendasi video.";
      panel.appendChild(empty);
      return;
    }

    for (const item of items) {
      const link = document.createElement("a");
      link.className = "youtv-video-item";
      link.href = item.href;
      link.tabIndex = 0;
      const thumb = document.createElement("img");
      thumb.className = "youtv-video-thumb";
      thumb.alt = "";
      thumb.loading = "lazy";
      if (item.image) thumb.src = item.image;
      const title = document.createElement("span");
      title.className = "youtv-video-title";
      title.textContent = item.title;
      link.append(thumb, title);
      panel.appendChild(link);
    }
  }

  function closeDrawer() {
    if (!drawer || drawer.hidden) return;
    drawer.hidden = true;
    if (originalDocumentTitle !== null) {
      document.title = originalDocumentTitle;
      originalDocumentTitle = null;
    }
    const player = getPlayer();
    if (player) player.focus();
  }

  function resetPlayerMode() {
    document.documentElement.classList.remove("youtv-playback");
    const player = getPlayer();
    const video = getVideo();
    [player, video].filter(Boolean).forEach((element) => {
      ["position", "inset", "width", "height", "max-width", "margin", "z-index", "background", "object-fit"]
        .forEach((property) => element.style.removeProperty(property));
    });
    playerMode = false;
  }

  function openDrawer() {
    const panel = createDrawer();
    refreshDrawer();
    originalDocumentTitle = document.title.startsWith(DRAWER_TITLE_MARKER)
      ? document.title.slice(DRAWER_TITLE_MARKER.length)
      : document.title;
    document.title = DRAWER_TITLE_MARKER + originalDocumentTitle;
    panel.hidden = false;
    const firstLink = panel.querySelector(".youtv-video-item");
    if (firstLink) firstLink.focus();
  }

  function moveDrawerFocus(direction) {
    const items = Array.from(drawer.querySelectorAll(".youtv-video-item"));
    if (!items.length) return;
    const index = items.indexOf(document.activeElement);
    const next = direction > 0
      ? Math.min(index < 0 ? 0 : index + 1, items.length - 1)
      : Math.max(index < 0 ? 0 : index - 1, 0);
    items[next].focus();
    items[next].scrollIntoView({ block: "nearest" });
  }

  function onRemoteKey(event) {
    const key = event.key;
    const down = key === "ArrowDown" || event.keyCode === 40;
    const up = key === "ArrowUp" || event.keyCode === 38;
    const escape = key === "Escape" || key === "Backspace" || event.keyCode === 27;

    if (drawer && !drawer.hidden) {
      if (down || up) {
        event.preventDefault();
        event.stopImmediatePropagation();
        moveDrawerFocus(down ? 1 : -1);
      } else if (escape) {
        event.preventDefault();
        event.stopImmediatePropagation();
        closeDrawer();
      }
      return;
    }

    const video = getVideo();
    if (down && video && !video.paused && !video.ended) {
      event.preventDefault();
      event.stopImmediatePropagation();
      openDrawer();
    }
  }

  function routeChanged() {
    const isWatchPage = location.pathname === "/watch" || location.pathname.startsWith("/shorts/");
    if (!isWatchPage) {
      closeDrawer();
      resetPlayerMode();
    }
    attachVideo();
    removeAdCards();
  }

  document.addEventListener("keydown", onRemoteKey, true);
  document.addEventListener("click", (event) => {
    const path = typeof event.composedPath === "function" ? event.composedPath() : [event.target];
    const playControl = path.some((node) => node && node.classList &&
      (node.classList.contains("ytp-play-button") || node.classList.contains("ytp-large-play-button")));
    if (playControl) tryNativeFullscreen();
  }, true);
  document.addEventListener("yt-navigate-finish", routeChanged, true);
  window.addEventListener("popstate", routeChanged, true);
  window.setInterval(() => {
    attachVideo();
    removeAdCards();
    if (playerMode) applyPlayerMode();
  }, 1200);
  routeChanged();
})();
