"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const core = require("../app/src/main/assets/youtv-adblock/filter-core.js");

test("parseFilterLine parses host block rules and ignores unsupported syntax", () => {
  assert.deepEqual(core.parseFilterLine("||ads.example.com^"), {
    type: "block",
    host: "ads.example.com"
  });
  assert.deepEqual(core.parseFilterLine("||tracker.example.net^$important"), {
    type: "block",
    host: "tracker.example.net"
  });
  assert.deepEqual(core.parseFilterLine("||allow.example.com^"), {
    type: "block",
    host: "allow.example.com"
  });
  assert.equal(core.parseFilterLine("! comment"), null);
  assert.equal(core.parseFilterLine("[Adblock Plus 2.0]"), null);
  assert.equal(core.parseFilterLine("example.com##.ad-banner"), null);
  assert.equal(core.parseFilterLine("example.com#@#.ad-banner"), null);
  assert.equal(core.parseFilterLine("||example.com/ad.js^"), null);
  assert.equal(core.parseFilterLine("||cdn.example.com^$image"), null);
  assert.equal(core.parseFilterLine("||tracker.example.com^$third-party"), null);
  assert.equal(core.parseFilterLine("||localhost^"), null);
  assert.equal(core.parseFilterLine("||youtube.com^"), null);
  assert.equal(core.parseFilterLine("||r1---sn.googlevideo.com^"), null);
});

test("parseFilterLine supports @@ exception rules safely", () => {
  assert.deepEqual(core.parseFilterLine("@@||safe.ads.example.com^"), {
    type: "allow",
    host: "safe.ads.example.com"
  });
  assert.deepEqual(core.parseFilterLine("@@||safe.example.com^$important"), {
    type: "allow",
    host: "safe.example.com"
  });
  assert.equal(core.parseFilterLine("@@||example.com^$document"), null);
});

test("buildFilterState merges lists and removes exact exempted hosts", () => {
  const listA = [
    "! EasyList",
    "||evil.example.com^",
    "||both.example.com^",
    "||youtube.com^"
  ].join("\n");
  const listB = [
    "@@||both.example.com^",
    "@@||good.evil.example.com^"
  ].join("\n");

  const state = core.buildFilterState([listA, listB], ["doubleclick.net"]);
  const blocked = new Set(state.blockedHosts);
  const allowed = new Set(state.allowHosts);

  assert.equal(blocked.has("doubleclick.net"), true);
  assert.equal(blocked.has("evil.example.com"), true);
  assert.equal(blocked.has("both.example.com"), false);
  assert.equal(blocked.has("youtube.com"), false);
  assert.equal(allowed.has("both.example.com"), true);
  assert.equal(allowed.has("good.evil.example.com"), true);
});

test("shouldBlockUrl enforces video rules, protected hosts, allowlists, and subdomains", () => {
  const blocked = new Set(["doubleclick.net", "ads.example.com"]);
  const allowed = new Set(["ok.ads.example.com"]);

  // YouTube first-party ad endpoints are blocked.
  assert.equal(core.shouldBlockUrl("https://www.youtube.com/pagead/viewthroughconversion", blocked, allowed), true);
  assert.equal(core.shouldBlockUrl("https://youtube.com/api/stats/ads?ns=yt", blocked, allowed), true);
  assert.equal(core.shouldBlockUrl("https://m.youtube.com/ptracking?eid=1", blocked, allowed), true);

  // Legitimate video hosts remain unblocked.
  assert.equal(core.shouldBlockUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ", blocked, allowed), false);
  assert.equal(core.shouldBlockUrl("https://rr1---sn.googlevideo.com/videoplayback", blocked, allowed), false);
  assert.equal(core.shouldBlockUrl("https://i.ytimg.com/vi/abc/hqdefault.jpg", blocked, allowed), false);

  // Subdomain blocking and @@ allowlist override.
  assert.equal(core.shouldBlockUrl("https://pixel.doubleclick.net/imp", blocked, allowed), true);
  assert.equal(core.shouldBlockUrl("https://sub.ads.example.com/script.js", blocked, allowed), true);
  assert.equal(core.shouldBlockUrl("https://ok.ads.example.com/needed.js", blocked, allowed), false);
  assert.equal(core.shouldBlockUrl("https://cdn.ok.ads.example.com/needed.js", blocked, allowed), false);

  // Invalid or non-HTTP(S) URLs are never blocked.
  assert.equal(core.shouldBlockUrl("not a url", blocked, allowed), false);
  assert.equal(core.shouldBlockUrl("chrome-extension://abc/test.js", blocked, allowed), false);
});
