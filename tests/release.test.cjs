const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const read = (file) => fs.readFileSync(file, 'utf8');
const manifest = JSON.parse(read('manifest.json'));
const release = read('.github/workflows/release.yml');
const build = read('.github/workflows/build-extension.yml');
const readme = read('README.md');
const changelog = read('CHANGELOG.md');

test('the changelog is the version source of truth', () => {
  const entries = [...changelog.matchAll(/^## (\S+) — (\d{4}-\d{2}-\d{2})$/gm)]
    .map((m) => ({ version: m[1], date: m[2] }));
  assert.ok(entries.length > 10, 'the history is kept');
  // The release notes and the manifest name the same version, or a release would ship the wrong
  // notes (or none at all).
  assert.equal(entries[0].version, manifest.version, 'the newest entry is the version in manifest.json');
  const seen = new Set();
  for (const [i, entry] of entries.entries()) {
    assert.equal(seen.has(entry.version), false, `${entry.version} appears once`);
    seen.add(entry.version);
    if (i) assert.ok(entry.date <= entries[i - 1].date, 'entries are in date order');
  }
});

test('releases are GitHub Releases of the signed build', () => {
  assert.equal(fs.existsSync('.github/workflows/publish-apt.yml'), false, 'no APT publishing');
  assert.equal(fs.existsSync('debian'), false, 'no Debian packaging');
  // A push to the default branch builds; a manual run does the same from any branch.
  assert.match(release, /on:\n {2}push:\n {4}branches: \[yousub\]\n {2}workflow_dispatch:/);
  assert.match(release, /permissions:\n {2}contents: write/);
  assert.match(release, /uses: \.\/\.github\/workflows\/build-extension\.yml/);
  assert.match(release, /secrets: inherit/);
  assert.match(release, /needs: build/);
  // The tag is the version in manifest.json, and an existing release is skipped, not failed.
  assert.match(release, /printf 'tag=v%s\\n'/);
  assert.match(release, /gh release view "\$\{\{ steps\.meta\.outputs\.tag \}\}"/);
  assert.match(release, /'released=false'/);
  assert.match(release, /gh release create "\$\{\{ steps\.meta\.outputs\.tag \}\}"/);
  assert.match(release, /--notes-file notes\.md/);
  // Notes come from the changelog and must describe this version.
  assert.match(release, /CHANGELOG\.md has no entry for/);
  // The files are the ones this run built, not a rebuild of another commit.
  assert.match(release, /gh run download "\$GITHUB_RUN_ID" --name yousub-extension --dir release/);
});

test('no workflow deploys to Pages or builds a package', () => {
  for (const file of ['.github/workflows/ci.yml', '.github/workflows/release.yml', '.github/workflows/build-extension.yml']) {
    const text = read(file);
    assert.doesNotMatch(text, /deploy-pages|upload-pages-artifact|configure-pages/, `Pages in ${file}`);
  }
  for (const [name, text] of [['release.yml', release], ['build-extension.yml', build], ['README.md', readme]]) {
    assert.doesNotMatch(text, /dpkg|lintian|\.deb\b/, `Debian packaging in ${name}`);
  }
  assert.doesNotMatch(readme, /yousub\.sources|archive-keyring|apt-key|gpgv --keyring/);
});

test('the build signs the CRX and uploads what a release needs', () => {
  assert.match(build, /YOUSUB_CRX_PRIVATE_KEY: \$\{\{ secrets\.YOUSUB_CRX_PRIVATE_KEY \}\}/);
  assert.match(build, /'dgst', '-sha256', '-sign'/);
  assert.match(build, /manifest\['key'\] = public_key/);
  assert.match(build, /unpacked\.zip/);
  assert.match(build, /sha256sum yousub-\*\.crx yousub-\*-unpacked\.zip yousub-public\.pem/);
  // The old Debian package carried the ID file; the release ships it directly.
  assert.match(build, /printf '%s' "\$EXTENSION_ID" > "\$RUNNER_TEMP\/yousub-id\.txt"/);
  assert.match(build, /name: yousub-extension/);
  // No signing key for a package repository is read anywhere.
  assert.doesNotMatch(build + release, /GPG_PRIVATE_KEY|GPG_PASSPHRASE/);
  // The build never publishes: only the release job does.
  assert.doesNotMatch(build, /gh release/);
});

test('CI runs the linter, the type-check and the coverage thresholds', () => {
  const ci = read('.github/workflows/ci.yml');
  assert.match(ci, /npm ci/);
  assert.match(ci, /npm run lint/);
  assert.match(ci, /npm run typecheck/);
  assert.match(ci, /npm run coverage/);
  assert.match(ci, /node:22/);
});
