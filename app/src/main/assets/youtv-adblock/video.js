(() => {
  const videoHost = location.hostname.toLowerCase();
  const onYouTube = videoHost === "youtube.com" || videoHost.endsWith(".youtube.com");

  function removeVideoAdCards() {
    if (!onYouTube) return;
    document.querySelectorAll(
      "ytd-display-ad-renderer, ytd-promoted-sparkles-web-renderer, " +
      "ytd-action-companion-ad-renderer, ytd-in-feed-ad-layout-renderer, ytd-ad-slot-renderer"
    ).forEach((node) => node.remove());
  }

  function skipSkippablePlayerAd() {
    if (!onYouTube) return;
    const button = document.querySelector(
      ".ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button"
    );
    if (button && !button.disabled && button.getClientRects().length) button.click();
  }

  function cleanPage() {
    removeVideoAdCards();
    skipSkippablePlayerAd();
  }

  cleanPage();
  new MutationObserver(cleanPage).observe(document.documentElement, {
    childList: true,
    subtree: true
  });
  window.addEventListener("yt-navigate-finish", cleanPage, true);
  window.setInterval(cleanPage, 1200);
})();
