"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("../app/src/main/assets/youtv-adblock/video-core.js");

test("isYouTubeHost and isWatchPath match expected domains and routes", () => {
  assert.equal(core.isYouTubeHost("youtube.com"), true);
  assert.equal(core.isYouTubeHost("www.youtube.com"), true);
  assert.equal(core.isYouTubeHost("m.youtube.com"), true);
  assert.equal(core.isYouTubeHost("www.youtube-nocookie.com"), true);
  assert.equal(core.isYouTubeHost("notyoutube.com"), false);
  assert.equal(core.isYouTubeHost(""), false);

  assert.equal(core.isWatchPath("/watch"), true);
  assert.equal(core.isWatchPath("/shorts/abc123XYZ"), true);
  assert.equal(core.isWatchPath("/"), false);
  assert.equal(core.isWatchPath("/results"), false);
});

test("extractVideoId handles www, bare domain, shorts, and query params", () => {
  assert.equal(core.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"), "dQw4w9WgXcQ");
  assert.equal(core.extractVideoId("https://youtube.com/watch?v=AbCdEf12345&pp=yg"), "AbCdEf12345");
  assert.equal(core.extractVideoId("/watch?v=xyz_987-654", "https://www.youtube.com/watch?v=current123"), "xyz_987-654");
  assert.equal(core.extractVideoId("https://www.youtube.com/shorts/shortId_123"), "shortId_123");
  assert.equal(core.extractVideoId("https://example.com/watch?v=dQw4w9WgXcQ"), null);
  assert.equal(core.extractVideoId("https://www.youtube.com/"), null);
});

test("dedupeRecommendations deduplicates by video ID, omits current video, and enforces limit", () => {
  const items = [
    { href: "https://www.youtube.com/watch?v=CURRENT_VID", title: "Currently Playing" },
    { href: "https://www.youtube.com/watch?v=VIDEO_00001&pp=abc", title: "  First   Video ", channel: "Chan A", duration: "10:05" },
    { href: "https://youtube.com/watch?v=VIDEO_00001&t=30s", title: "Duplicate Video" },
    { href: "https://youtube.com/watch?v=VIDEO_00002", title: "Bare Domain Video", channel: "Chan B" },
    { href: "https://www.youtube.com/watch?v=VIDEO_00003", title: "   " },
    { href: "https://www.youtube.com/watch?v=VIDEO_00004", title: "Third Video" }
  ];

  const deduped = core.dedupeRecommendations(items, "CURRENT_VID", 2);
  assert.equal(deduped.length, 2);
  assert.equal(deduped[0].id, "VIDEO_00001");
  assert.equal(deduped[0].title, "First Video");
  assert.equal(deduped[0].channel, "Chan A");
  assert.equal(deduped[0].duration, "10:05");
  assert.equal(deduped[1].id, "VIDEO_00002");
  assert.equal(deduped[1].title, "Bare Domain Video");
});

test("formatRecommendationMeta joins present metadata fields cleanly", () => {
  assert.equal(core.formatRecommendationMeta("Channel A", "12:34"), "Channel A · 12:34");
  assert.equal(core.formatRecommendationMeta("Channel A", ""), "Channel A");
  assert.equal(core.formatRecommendationMeta("", "05:00"), "05:00");
  assert.equal(core.formatRecommendationMeta(" ", ""), "");
});

test("isEditableElement and shouldOpenDrawerOnKey guard ArrowDown properly", () => {
  assert.equal(core.isEditableElement({ tagName: "input" }), true);
  assert.equal(core.isEditableElement({ tagName: "TEXTAREA" }), true);
  assert.equal(core.isEditableElement({ tagName: "DIV", isContentEditable: true }), true);
  assert.equal(core.isEditableElement({ tagName: "DIV", isContentEditable: false }), false);

  const base = {
    key: "ArrowDown",
    keyCode: 40,
    pathname: "/watch",
    hasActiveVideo: true,
    videoPaused: false,
    videoEnded: false,
    drawerOpen: false,
    isEditable: false
  };

  assert.equal(core.shouldOpenDrawerOnKey(base), true);
  assert.equal(core.shouldOpenDrawerOnKey({ ...base, pathname: "/" }), false);
  assert.equal(core.shouldOpenDrawerOnKey({ ...base, pathname: "/results" }), false);
  assert.equal(core.shouldOpenDrawerOnKey({ ...base, isEditable: true }), false);
  assert.equal(core.shouldOpenDrawerOnKey({ ...base, drawerOpen: true }), false);
  assert.equal(core.shouldOpenDrawerOnKey({ ...base, videoPaused: true }), false);
  assert.equal(core.shouldOpenDrawerOnKey({ ...base, videoEnded: true }), false);
  assert.equal(core.shouldOpenDrawerOnKey({ ...base, key: "ArrowUp", keyCode: 38 }), false);
});
