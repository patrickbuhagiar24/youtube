(() => {
  "use strict";

  const core = globalThis.YouTVVideoCore;
  if (!core || !core.isYouTubeHost(location.hostname)) return;

  const NATIVE_APP_NAME = "youtv";
  const AD_SELECTORS = [
    "ytd-display-ad-renderer",
    "ytd-promoted-sparkles-web-renderer",
    "ytd-action-companion-ad-renderer",
    "ytd-in-feed-ad-layout-renderer",
    "ytd-ad-slot-renderer"
  ].join(",");
  const SKIP_BUTTON_SELECTORS = [
    ".ytp-ad-skip-button",
    ".ytp-ad-skip-button-modern",
    ".ytp-skip-ad-button"
  ].join(",");
  const CLEANUP_DEBOUNCE_MS = 250;
  const MAX_RECOMMENDATIONS = 16;

  let drawer = null;
  let nativePort = null;
  let cleanupTimer = null;
  let adSkipTimer = null;
  let domObserver = null;
  let playerObserver = null;
  let observedPlayer = null;
  let lastReportedDrawerOpen = false;

  function msg(key, fallback) {
    try {
      if (typeof browser !== "undefined" && browser.i18n && browser.i18n.getMessage) {
        const localized = browser.i18n.getMessage(key);
        if (localized) return localized;
      }
    } catch (_) {}
    return fallback;
  }

  function ensureNativePort() {
    if (nativePort) return nativePort;
    try {
      if (typeof browser === "undefined" || !browser.runtime || !browser.runtime.connectNative) {
        return null;
      }
      const port = browser.runtime.connectNative(NATIVE_APP_NAME);
      port.onMessage.addListener((message) => {
        if (message && message.type === "closeDrawer") {
          closeDrawer();
        }
      });
      port.onDisconnect.addListener(() => {
        if (nativePort === port) {
          nativePort = null;
        }
      });
      nativePort = port;
      return port;
    } catch (_) {
      return null;
    }
  }

  function notifyDrawerState(open) {
    const normalized = Boolean(open);
    if (normalized === lastReportedDrawerOpen) return;
    lastReportedDrawerOpen = normalized;

    const port = ensureNativePort();
    if (port) {
      try {
        port.postMessage({ type: "drawerState", open: normalized });
        return;
      } catch (_) {
        nativePort = null;
      }
    }
    try {
      if (typeof browser !== "undefined" && browser.runtime && browser.runtime.sendNativeMessage) {
        browser.runtime.sendNativeMessage(NATIVE_APP_NAME, { type: "drawerState", open: normalized });
      }
    } catch (_) {}
  }

  function getPlayer() {
    return document.querySelector("#movie_player") || document.querySelector(".html5-video-player");
  }

  function getVideo() {
    const player = getPlayer();
    if (player) {
      const innerVideo = player.querySelector("video.html5-main-video") || player.querySelector("video");
      if (innerVideo) return innerVideo;
    }
    return document.querySelector("video.html5-main-video") || document.querySelector("video");
  }

  function isElementClickable(el) {
    if (!el || el.disabled) return false;
    if (el.getAttribute("aria-hidden") === "true" || el.hidden) return false;
    try {
      const style = window.getComputedStyle(el);
      return style.display !== "none" && style.visibility !== "hidden" && style.pointerEvents !== "none";
    } catch (_) {
      return true;
    }
  }

  function stopAdSkipPolling() {
    if (adSkipTimer !== null) {
      window.clearInterval(adSkipTimer);
      adSkipTimer = null;
    }
  }

  function syncAdSkipPolling(player) {
    if (!player || document.hidden) {
      stopAdSkipPolling();
      return;
    }
    const adActive = player.classList.contains("ad-showing") || player.classList.contains("ad-interrupting");
    if (!adActive) {
      stopAdSkipPolling();
      return;
    }
    if (adSkipTimer === null) {
      adSkipTimer = window.setInterval(() => {
        if (document.hidden || !observedPlayer) {
          stopAdSkipPolling();
          return;
        }
        const stillShowing = observedPlayer.classList.contains("ad-showing") ||
          observedPlayer.classList.contains("ad-interrupting");
        if (!stillShowing) {
          stopAdSkipPolling();
          return;
        }
        trySkipAd();
      }, 500);
    }
  }

  function trySkipAd() {
    const player = getPlayer();
    if (!player) return;
    // Always inspect skip buttons inside #movie_player without hiding the parent ad module.
    const skip = player.querySelector(SKIP_BUTTON_SELECTORS);
    if (skip && isElementClickable(skip)) {
      skip.click();
    }
    syncAdSkipPolling(player);
  }

  function observePlayerClasses() {
    const player = getPlayer();
    if (!player || player === observedPlayer) return;
    if (playerObserver) {
      playerObserver.disconnect();
      playerObserver = null;
    }
    stopAdSkipPolling();
    observedPlayer = player;
    playerObserver = new MutationObserver(() => {
      if (document.hidden) {
        stopAdSkipPolling();
        return;
      }
      trySkipAd();
    });
    playerObserver.observe(player, { attributes: true, attributeFilter: ["class"] });
    syncAdSkipPolling(player);
  }

  function removeAdCards() {
    if (document.hidden) return;
    const cards = document.querySelectorAll(AD_SELECTORS);
    for (let i = 0; i < cards.length; i++) {
      cards[i].remove();
    }
    trySkipAd();
    observePlayerClasses();
  }

  function scheduleCleanup() {
    if (document.hidden || cleanupTimer !== null) return;
    cleanupTimer = window.setTimeout(() => {
      cleanupTimer = null;
      removeAdCards();
    }, CLEANUP_DEBOUNCE_MS);
  }

  function startObservers() {
    if (domObserver) return;
    const root = document.documentElement;
    if (!root) return;
    domObserver = new MutationObserver((mutations) => {
      if (document.hidden) return;
      // YouTube mutates the document continuously. Only run the expensive cleanup
      // query when an inserted element could contain one of our ad renderers.
      for (let i = 0; i < mutations.length; i++) {
        const addedNodes = mutations[i].addedNodes;
        for (let j = 0; j < addedNodes.length; j++) {
          const node = addedNodes[j];
          if (node.nodeType !== Node.ELEMENT_NODE) continue;
          if (node.matches(AD_SELECTORS) || node.querySelector(AD_SELECTORS)) {
            scheduleCleanup();
            return;
          }
        }
      }
    });
    domObserver.observe(root, { childList: true, subtree: true });
  }

  function createDrawer() {
    if (drawer) return drawer;
    drawer = document.createElement("aside");
    drawer.id = "youtv-video-list";
    drawer.setAttribute("role", "dialog");
    drawer.setAttribute("aria-modal", "true");
    drawer.setAttribute("aria-label", msg("drawerAriaLabel", "Recommended videos drawer"));
    drawer.hidden = true;

    const header = document.createElement("div");
    header.className = "youtv-list-header";

    const heading = document.createElement("h2");
    heading.className = "youtv-list-title";
    heading.textContent = msg("drawerTitle", "More videos");

    const hint = document.createElement("p");
    hint.className = "youtv-list-hint";
    hint.textContent = msg("drawerHint", "▲▼ Select  ·  OK Play  ·  ◀ / Back Close");

    header.append(heading, hint);
    drawer.appendChild(header);
    (document.body || document.documentElement).appendChild(drawer);
    return drawer;
  }

  function collectRecommendations() {
    const rawItems = [];
    const fallbackTitle = msg("fallbackVideoTitle", "YouTube video");
    const links = document.querySelectorAll('a[href*="/watch?v="], a[href*="/shorts/"]');

    for (let i = 0; i < links.length; i++) {
      const link = links[i];
      if (drawer && drawer.contains(link)) continue;

      let url;
      try {
        url = new URL(link.href, location.href);
      } catch (_) {
        continue;
      }

      const card = link.closest(
        "ytd-compact-video-renderer, ytd-video-renderer, ytd-rich-item-renderer, yt-lockup-view-model"
      ) || link;

      const titleNode = card.querySelector("#video-title, .title, h3") || link;
      const imageNode = card.querySelector("img");
      const channelNode = card.querySelector(
        "ytd-channel-name #text, #channel-name #text, .ytd-channel-name, .yt-content-metadata-view-model-wiz__metadata-text"
      );
      const durationNode = card.querySelector(
        "span.ytd-thumbnail-overlay-time-status-renderer, badge-shape .badge-shape-wiz__text, ytd-thumbnail-overlay-time-status-renderer"
      );

      const title = (
        titleNode.getAttribute("title") ||
        titleNode.textContent ||
        link.getAttribute("aria-label") ||
        fallbackTitle
      );

      rawItems.push({
        href: url.href,
        title,
        channel: channelNode ? channelNode.textContent || "" : "",
        duration: durationNode ? durationNode.textContent || "" : "",
        image: imageNode ? (imageNode.currentSrc || imageNode.src || imageNode.getAttribute("data-thumb") || "") : ""
      });
    }

    const currentVideoId = core.extractVideoId(location.href);
    return core.dedupeRecommendations(rawItems, currentVideoId, MAX_RECOMMENDATIONS);
  }

  function renderDrawerItems(panel) {
    const header = panel.querySelector(".youtv-list-header");
    panel.replaceChildren(header);

    const items = collectRecommendations();
    if (!items.length) {
      const empty = document.createElement("div");
      empty.className = "youtv-empty";
      empty.textContent = msg("drawerEmpty", "No video recommendations yet.");
      panel.appendChild(empty);
      return;
    }

    for (const item of items) {
      const link = document.createElement("a");
      link.className = "youtv-video-item";
      link.href = item.href;
      link.tabIndex = 0;
      link.addEventListener("click", () => {
        closeDrawer({ restoreFocus: false });
      });

      const thumbWrap = document.createElement("div");
      thumbWrap.className = "youtv-thumb-wrap";

      const thumb = document.createElement("img");
      thumb.className = "youtv-video-thumb";
      thumb.alt = "";
      thumb.loading = "lazy";
      if (item.image) thumb.src = item.image;
      thumbWrap.appendChild(thumb);

      if (item.duration) {
        const badge = document.createElement("span");
        badge.className = "youtv-video-duration";
        badge.textContent = item.duration;
        thumbWrap.appendChild(badge);
      }

      const info = document.createElement("div");
      info.className = "youtv-video-info";

      const title = document.createElement("span");
      title.className = "youtv-video-title";
      title.textContent = item.title;
      info.appendChild(title);

      const metaText = core.formatRecommendationMeta(item.channel, "");
      if (metaText) {
        const meta = document.createElement("span");
        meta.className = "youtv-video-meta";
        meta.textContent = metaText;
        info.appendChild(meta);
      }

      link.append(thumbWrap, info);
      panel.appendChild(link);
    }
  }

  function closeDrawer(options) {
    const restoreFocus = !options || options.restoreFocus !== false;
    if (!drawer || drawer.hidden) {
      notifyDrawerState(false);
      return;
    }
    drawer.hidden = true;
    notifyDrawerState(false);
    if (restoreFocus) {
      const player = getPlayer() || getVideo();
      if (player && typeof player.focus === "function") {
        player.focus();
      }
    }
  }

  function openDrawer() {
    const panel = createDrawer();
    const header = panel.querySelector(".youtv-list-header");
    panel.replaceChildren(header);

    const loading = document.createElement("div");
    loading.className = "youtv-empty";
    loading.textContent = msg("drawerLoading", "Loading video recommendations…");
    panel.appendChild(loading);

    panel.hidden = false;
    notifyDrawerState(true);

    renderDrawerItems(panel);
    const firstLink = panel.querySelector(".youtv-video-item");
    if (firstLink) firstLink.focus();
  }

  function moveDrawerFocus(direction) {
    if (!drawer) return;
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
    const code = event.keyCode;
    const down = key === "ArrowDown" || code === 40;
    const up = key === "ArrowUp" || code === 38;
    const left = key === "ArrowLeft" || code === 37;
    const right = key === "ArrowRight" || code === 39;
    const escape = key === "Escape" || key === "Backspace" || code === 27;

    if (drawer && !drawer.hidden) {
      if (down || up) {
        event.preventDefault();
        event.stopImmediatePropagation();
        moveDrawerFocus(down ? 1 : -1);
      } else if (escape || left) {
        event.preventDefault();
        event.stopImmediatePropagation();
        closeDrawer();
      } else if (right) {
        // Prevent horizontal arrows from seeking the video behind the drawer.
        event.preventDefault();
        event.stopImmediatePropagation();
      }
      return;
    }

    const video = getVideo();
    const shouldOpen = core.shouldOpenDrawerOnKey({
      key,
      keyCode: code,
      pathname: location.pathname,
      hasActiveVideo: Boolean(video),
      videoPaused: video ? video.paused : true,
      videoEnded: video ? video.ended : true,
      drawerOpen: Boolean(drawer && !drawer.hidden),
      isEditable: core.isEditableElement(event.target) || core.isEditableElement(document.activeElement)
    });

    if (shouldOpen) {
      event.preventDefault();
      event.stopImmediatePropagation();
      openDrawer();
    }
  }

  function routeChanged() {
    if (!core.isWatchPath(location.pathname)) {
      closeDrawer({ restoreFocus: false });
    } else if (drawer && !drawer.hidden) {
      closeDrawer({ restoreFocus: false });
    }
    scheduleCleanup();
  }

  function onVisibilityChange() {
    if (document.hidden) {
      stopAdSkipPolling();
    } else {
      scheduleCleanup();
    }
  }

  ensureNativePort();
  document.addEventListener("keydown", onRemoteKey, true);
  document.addEventListener("yt-navigate-finish", routeChanged, true);
  document.addEventListener("visibilitychange", onVisibilityChange, true);
  window.addEventListener("popstate", routeChanged, true);

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => {
      startObservers();
      removeAdCards();
    }, { once: true });
  } else {
    startObservers();
    removeAdCards();
  }
})();
