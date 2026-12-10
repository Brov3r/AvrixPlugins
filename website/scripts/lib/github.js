/**
 * GitHub Releases access, caching and catalog model construction.
 */

import { API_VERSION, RELEASES_CACHE_PREFIX, RELEASES_CACHE_TTL, TREE_CACHE_PREFIX } from './config.js';
import { colorForKey, norm, titleize } from './util.js';

function repoApi(repo) {
    return `https://api.github.com/repos/${repo.owner}/${repo.name}`;
}

function repoKey(repo) {
    return `${repo.owner}/${repo.name}`.toLowerCase();
}

const MAX_PAGES = 5;

function nextPageUrl(linkHeader) {
    if (!linkHeader) return '';

    for (const part of linkHeader.split(',')) {
        const match = /<([^>]+)>\s*;\s*rel="?next"?/i.exec(part);
        if (match) return match[1];
    }

    return '';
}

async function fetchPaged(url, init) {
    const pages = [];
    let next = url;

    for (let page = 0; next && page < MAX_PAGES; page += 1) {
        const response = await fetch(next, init);
        if (!response.ok) {
            throw new Error(`GitHub API responded with ${response.status}`);
        }

        pages.push(await response.json());
        next = nextPageUrl(response.headers.get('Link'));
    }

    return pages;
}

const releasesInFlight = new Map();

function normalizeRelease(raw, repo) {
    return {
        tag: raw.tag_name || '',
        name: raw.name || raw.tag_name || '',
        body: raw.body || '',
        publishedAt: raw.published_at || raw.created_at || '',
        prerelease: Boolean(raw.prerelease),
        draft: Boolean(raw.draft),
        htmlUrl: raw.html_url || '',
        repo: repo ? { owner: repo.owner, name: repo.name } : null,
        assets: (raw.assets || []).map((asset) => ({
            name: asset.name || '',
            size: asset.size || 0,
            downloads: asset.download_count || 0,
            url: asset.browser_download_url || '',
            digest: asset.digest || ''
        }))
    };
}

function readCache(repo) {
    try {
        const raw = localStorage.getItem(RELEASES_CACHE_PREFIX + repoKey(repo));
        if (!raw) return null;

        const parsed = JSON.parse(raw);
        if (!parsed || !Array.isArray(parsed.releases)) return null;
        return parsed;
    } catch (error) {
        return null;
    }
}

function writeCache(repo, releases) {
    try {
        localStorage.setItem(RELEASES_CACHE_PREFIX + repoKey(repo), JSON.stringify({
            at: Date.now(),
            releases
        }));
    } catch (error) {
        // Caching is an optimisation only; quota or privacy errors are harmless.
    }
}

/**
 * Fetches repository releases, preferring a fresh local cache.
 *
 * A stale cache is returned when the network request fails, so the catalog
 * keeps working during rate limiting or an offline visit.
 *
 * @param {{owner: string, name: string}} repo repository to read
 * @param {{force?: boolean}} options pass force to bypass a fresh cache
 * @returns {Promise<Array<object>>} normalized releases
 */
export async function fetchReleases(repo, { force = false } = {}) {
    const cache = readCache(repo);
    if (!force && cache && Date.now() - cache.at < RELEASES_CACHE_TTL) {
        return cache.releases;
    }

    const key = `${repoKey(repo)}:${force ? 'force' : 'cached'}`;
    const running = releasesInFlight.get(key);
    if (running) return running;

    const request = (async () => {
        try {
            const pages = await fetchPaged(`${repoApi(repo)}/releases?per_page=100`, {
                headers: {
                    Accept: 'application/vnd.github+json',
                    'X-GitHub-Api-Version': API_VERSION
                },
                cache: 'no-cache'
            });

            const payload = pages.flat();
            if (!payload.every((entry) => entry && typeof entry === 'object')) {
                throw new Error('Unexpected GitHub releases payload');
            }

            const releases = payload.map((raw) => normalizeRelease(raw, repo));
            writeCache(repo, releases);
            return releases;
        } catch (error) {
            if (cache) return cache.releases;
            throw error;
        }
    })();

    releasesInFlight.set(key, request);

    try {
        return await request;
    } finally {
        releasesInFlight.delete(key);
    }
}

function readTreeCache(repo) {
    try {
        const raw = localStorage.getItem(TREE_CACHE_PREFIX + repoKey(repo));
        if (!raw) return null;

        const parsed = JSON.parse(raw);
        if (!parsed || !Array.isArray(parsed.paths)) return null;
        return parsed;
    } catch (error) {
        return null;
    }
}

function writeTreeCache(repo, paths) {
    try {
        localStorage.setItem(TREE_CACHE_PREFIX + repoKey(repo), JSON.stringify({
            at: Date.now(),
            paths
        }));
    } catch (error) {
        // Caching is an optimisation only.
    }
}

/**
 * Fetches the file paths of the repository tree.
 *
 * Used to discover plugin modules without a hand-maintained manifest.
 * A stale cache is returned when GitHub is unavailable.
 *
 * @param {{owner: string, name: string}} repo repository to inspect
 * @param {{force?: boolean}} options pass force to bypass a fresh cache
 * @returns {Promise<Array<string>>} blob paths
 */
export async function fetchRepoTree(repo, { force = false } = {}) {
    const cache = readTreeCache(repo);
    if (!force && cache && Date.now() - cache.at < RELEASES_CACHE_TTL) {
        return cache.paths;
    }

    try {
        const pages = await fetchPaged(`${repoApi(repo)}/git/trees/HEAD?recursive=1`, {
            headers: {
                Accept: 'application/vnd.github+json',
                'X-GitHub-Api-Version': API_VERSION
            },
            cache: 'no-cache'
        });

        const tree = pages.flatMap((payload) => {
            if (!Array.isArray(payload.tree)) {
                throw new Error('Unexpected GitHub tree payload');
            }
            return payload.tree;
        });

        const paths = tree
            .filter((entry) => entry.type === 'blob')
            .map((entry) => entry.path);
        writeTreeCache(repo, paths);
        return paths;
    } catch (error) {
        if (cache) return cache.paths;
        throw error;
    }
}

/**
 * Selects the plugin JAR from a release.
 *
 * @param {object} release normalized release
 * @returns {object|null} JAR asset or null when the release has none
 */
export function pickJar(release) {
    const jars = (release.assets || []).filter((asset) => (
        /\.jar$/i.test(asset.name) && !/-(sources|javadoc)\.jar$/i.test(asset.name)
    ));
    return jars[0] || null;
}

/**
 * Extracts a version string from a tag or a JAR name.
 *
 * @param {object} release normalized release
 * @returns {string} version without a leading "v", or an empty string
 */
export function versionOf(release) {
    if (!release) return '';

    const pattern = /(\d+(?:\.\d+){0,3}(?:-[0-9A-Za-z][0-9A-Za-z.-]*)?)/;
    const tag = release.tag.split('/').filter(Boolean).pop() || '';
    const fromTag = pattern.exec(tag);
    if (fromTag) return fromTag[1];

    const jar = pickJar(release);
    const fromJar = jar ? pattern.exec(jar.name) : null;
    return fromJar ? fromJar[1] : '';
}

/**
 * Selects the newest release that ships a JAR asset.
 *
 * Stable releases win; prereleases are used only when no stable release has
 * a JAR. Draft releases are ignored.
 *
 * @param {Array<object>} releases normalized releases
 * @returns {{release: object, jar: object}|null} release and its JAR asset
 */
export function latestReleaseWithJar(releases) {
    const candidates = releases.filter((release) => !release.draft && pickJar(release));
    const stable = candidates.filter((release) => !release.prerelease);
    const pool = stable.length ? stable : candidates;
    if (!pool.length) return null;

    const release = [...pool].sort((left, right) => (
        compareVersions(versionOf(right), versionOf(left))
        || String(right.publishedAt).localeCompare(String(left.publishedAt))
    ))[0];

    return { release, jar: pickJar(release) };
}

function splitVersion(value) {
    const [core = '', prerelease = ''] = String(value).split('-', 2);
    return {
        parts: core.split('.').map((part) => Number.parseInt(part, 10) || 0),
        prerelease
    };
}

function compareVersions(left, right) {
    if (!left && !right) return 0;
    if (!left) return -1;
    if (!right) return 1;

    const a = splitVersion(left);
    const b = splitVersion(right);
    const length = Math.max(a.parts.length, b.parts.length);

    for (let index = 0; index < length; index += 1) {
        const diff = (a.parts[index] || 0) - (b.parts[index] || 0);
        if (diff !== 0) return diff;
    }

    if (a.prerelease === b.prerelease) return 0;
    if (!a.prerelease) return 1;
    if (!b.prerelease) return -1;
    return a.prerelease.localeCompare(b.prerelease);
}

function candidatesFor(release) {
    const result = [];
    const parts = release.tag.split('/').filter(Boolean);
    const versionIndex = parts.findIndex((part) => /^v?\d/.test(part));

    if (versionIndex > 0) {
        result.push(parts[versionIndex - 1]);
    } else if (versionIndex === -1 && parts.length) {
        result.push(parts.at(-1).replace(/[-_.]?v?\d[\w.+-]*$/i, ''));
    }

    for (const asset of release.assets) {
        if (!/\.jar$/i.test(asset.name) || /-(sources|javadoc)\.jar$/i.test(asset.name)) continue;
        result.push(asset.name.replace(/\.jar$/i, '').replace(/[-_.]?v?\d[\w.+-]*$/i, ''));
    }

    result.push(release.tag.replace(/^.*\//, '').replace(/^v?\d[\w.+-]*$/i, ''));

    const seen = new Set();
    return result.filter((candidate) => {
        const key = norm(candidate);
        if (!key || seen.has(key)) return false;
        seen.add(key);
        return true;
    });
}

function excerpt(body) {
    const line = String(body || '')
        .split(/\r?\n/)
        .map((part) => part.trim())
        .find((part) => part && !part.startsWith('#') && !part.startsWith('![') && !part.startsWith('<!--'));

    return line
        ? line.replace(/^[-*+]\s+/, '').replace(/[*_`]/g, '').slice(0, 160)
        : '';
}

function normalizePluginEntry(entry) {
    if (typeof entry === 'string') entry = { source: entry };
    if (!entry?.source) return entry;

    const source = String(entry.source);
    const id = entry.id || source.split('/').filter(Boolean).at(-1);
    const name = entry.name || titleize(id);

    return {
        ...entry,
        id,
        name,
        side: entry.side || 'other',
        glyph: entry.glyph || name.charAt(0).toUpperCase(),
        color: entry.color || colorForKey(id),
        images: Array.isArray(entry.images) ? entry.images : []
    };
}

function autoPlugin(rawName, release) {
    const id = norm(rawName);
    const name = titleize(rawName) || id;
    const summary = excerpt(release.body);

    return {
        id,
        name,
        side: 'other',
        glyph: name.charAt(0).toUpperCase() || '?',
        color: colorForKey(id),
        tagline: summary,
        description: summary,
        repo: release.repo || null,
        requirements: null,
        source: null,
        images: []
    };
}

function makeItem(plugin, releases) {
    const sorted = [...releases].sort((left, right) => (
        compareVersions(versionOf(right), versionOf(left))
        || String(right.publishedAt).localeCompare(String(left.publishedAt))
    ));
    const stable = sorted.filter((release) => !release.prerelease);
    const latest = stable[0] || sorted[0] || null;
    const jar = latest ? pickJar(latest) : null;
    const totalDownloads = sorted.reduce((total, release) => {
        const releaseJar = pickJar(release);
        return total + (releaseJar ? releaseJar.downloads : 0);
    }, 0);

    return {
        id: plugin.id,
        plugin,
        releases: sorted,
        latest,
        jar,
        downloads: jar ? jar.downloads : 0,
        totalDownloads
    };
}

function compareByUpdate(left, right) {
    const leftDate = left.latest?.publishedAt || '';
    const rightDate = right.latest?.publishedAt || '';

    if (leftDate && rightDate) return rightDate.localeCompare(leftDate);
    if (leftDate) return -1;
    if (rightDate) return 1;
    return 0;
}

/**
 * Merges manifest metadata with releases from the GitHub API.
 *
 * Manifest plugins keep their order when they have no release. Plugins with
 * releases are sorted by their latest update, newest first. Releases of
 * unknown plugins are added automatically as long as they ship a JAR asset,
 * which keeps the catalog current without editing the site.
 *
 * @param {object} manifest parsed plugin manifest
 * @param {Array<object>} releases normalized releases
 * @returns {{items: Array<object>, stats: {plugins: number, releases: number, downloads: number}}}
 *     catalog items and aggregate counters
 */
export function buildCatalog(manifest, releases) {
    const declared = (Array.isArray(manifest?.plugins) ? manifest.plugins : [])
        .map(normalizePluginEntry)
        .filter(Boolean);
    const alias = new Map();

    const register = (value, plugin) => {
        const key = norm(value);
        if (key) alias.set(key, plugin);
    };

    for (const plugin of declared) {
        register(plugin.id, plugin);
        register(plugin.name, plugin);
        const sourceTail = String(plugin.source || '').split('/').filter(Boolean).at(-1);
        register(sourceTail, plugin);
    }

    const groups = new Map();

    for (const release of releases) {
        if (!release || release.draft || !pickJar(release)) continue;

        const candidates = candidatesFor(release);
        let plugin = null;
        for (const candidate of candidates) {
            const match = alias.get(norm(candidate));
            if (match) {
                plugin = match;
                break;
            }
        }

        const fallbackKey = norm(candidates[0]);
        if (!plugin && !fallbackKey) continue;

        const key = plugin ? `manifest:${plugin.id}` : `auto:${fallbackKey}`;
        let group = groups.get(key);
        if (!group) {
            group = {
                plugin: plugin || autoPlugin(candidates[0], release),
                releases: []
            };
            groups.set(key, group);
        }
        group.releases.push(release);
    }

    const items = [];
    const claimed = new Set();

    for (const plugin of declared) {
        const group = groups.get(`manifest:${plugin.id}`);
        if (group) claimed.add(group);
        items.push(makeItem(plugin, group ? group.releases : []));
    }

    const discovered = [...groups.values()]
        .filter((group) => !claimed.has(group))
        .map((group) => makeItem(group.plugin, group.releases));

    items.push(...discovered);
    items.sort(compareByUpdate);

    return {
        items,
        stats: {
            plugins: items.length,
            releases: items.reduce((total, item) => total + item.releases.length, 0),
            downloads: items.reduce((total, item) => total + (item.totalDownloads || 0), 0)
        }
    };
}
