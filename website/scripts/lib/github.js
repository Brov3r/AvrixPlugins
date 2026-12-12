/**
 * GitHub Releases access, caching and catalog model construction.
 */

import { API_VERSION, RELEASES_CACHE_PREFIX, RELEASES_CACHE_TTL, TREE_CACHE_PREFIX } from './config.js';
import { isStaleResponse, markCatalogStale } from './cache.js';
import { colorForKey, norm, titleize } from './util.js';

function repoApi(repo) {
    return `https://api.github.com/repos/${repo.owner}/${repo.name}`;
}

function repoKey(repo) {
    return `${repo.owner}/${repo.name}`.toLowerCase();
}

function nextPageUrl(linkHeader) {
    if (!linkHeader) return '';

    let next = '';
    for (const part of linkHeader.split(',')) {
        const relation = /;\s*rel\s*=\s*(?:"([^"]*)"|([^;"\s]+))/i.exec(part);
        if (!relation && /;\s*rel\s*=.*\bnext\b/i.test(part)) {
            throw new Error('Malformed GitHub pagination Link');
        }
        if (!(relation?.[1] ?? relation?.[2] ?? '').toLowerCase().split(/\s+/).includes('next')) continue;
        const match = /^\s*<([^>]+)>/.exec(part);
        if (!match || next) throw new Error('Invalid or ambiguous GitHub pagination Link');
        next = match[1];
    }
    return next;
}

async function fetchPaged(url, init, validatePage = (payload) => payload) {
    const pages = [];
    const endpoint = new URL(url);
    const repositorySuffix = /^\/repos\/[^/]+\/[^/]+(\/.*)$/.exec(endpoint.pathname)?.[1];
    const visited = new Set();
    let repositoryAlias = '';
    let stale = false;
    let next = url;

    while (next) {
        const current = new URL(next, endpoint);
        const numericRepository = /^\/repositories\/[1-9]\d*(\/.*)$/.exec(current.pathname);
        const samePath = current.pathname === endpoint.pathname;
        const validAlias = numericRepository && repositorySuffix && numericRepository[1] === repositorySuffix
            && (!repositoryAlias || repositoryAlias === current.pathname);
        if (current.origin !== 'https://api.github.com' || current.origin !== endpoint.origin
            || (!samePath && !validAlias) || current.username || current.password || current.hash) {
            throw new Error('GitHub pagination left the expected API endpoint');
        }
        // GitHub may canonicalize /repos/owner/name links to /repositories/<numeric-id>.
        if (!samePath) repositoryAlias = current.pathname;
        const identity = new URL(current);
        identity.searchParams.sort();
        const key = identity.href;
        if (visited.has(key)) throw new Error('GitHub pagination cycle detected');
        visited.add(key);
        const response = await fetch(current.href, { ...init, redirect: 'error' });
        if (!response.ok) {
            throw new Error(`GitHub API responded with ${response.status}`);
        }

        next = nextPageUrl(response.headers.get('Link'));
        const payload = await response.json();
        if (next && Array.isArray(payload) && !payload.length) throw new Error('Empty GitHub page still advertises a next page');
        stale ||= isStaleResponse(response);
        if (stale) markCatalogStale();
        pages.push(validatePage(payload));
    }

    return { pages, stale };
}

/**
 * Detects incomplete topic search, including GitHub's first-1000-result window.
 *
 * @param {object} data GitHub repository search payload
 * @param {{page: number, pageSize: number, maxPages: number}} paging requested search window
 * @returns {boolean} whether discovery cannot establish a complete source list
 */
export function topicDiscoveryIncomplete(data, { page, pageSize, maxPages }) {
    return !Array.isArray(data?.items) || !Number.isSafeInteger(data.total_count) || data.total_count < 0
        || data.incomplete_results !== false || data.total_count > pageSize * maxPages
        || (data.items.length < pageSize && data.total_count > (page - 1) * pageSize + data.items.length);
}

const releasesInFlight = new Map();

function normalizeRelease(raw, repo) {
    if (!raw || typeof raw.tag_name !== 'string' || !raw.tag_name || !Array.isArray(raw.assets)) {
        throw new Error('Incomplete GitHub release payload');
    }
    return {
        tag: raw.tag_name || '',
        name: raw.name || raw.tag_name || '',
        body: raw.body || '',
        publishedAt: raw.published_at || raw.created_at || '',
        prerelease: Boolean(raw.prerelease),
        draft: Boolean(raw.draft),
        htmlUrl: raw.html_url || '',
        repo: repo ? { owner: repo.owner, name: repo.name } : null,
        assets: raw.assets.map((asset) => {
            if (!asset || typeof asset.name !== 'string' || !asset.name
                || !Number.isSafeInteger(asset.download_count) || asset.download_count < 0) {
                throw new Error(`Unknown or invalid GitHub download_count for ${raw.tag_name}`);
            }
            if (!Number.isSafeInteger(asset.size) || asset.size < 0) {
                throw new Error(`Unknown or invalid GitHub asset.size for ${raw.tag_name}`);
            }
            const normalized = {
                name: asset.name,
                size: asset.size,
                downloads: asset.download_count,
                url: asset.browser_download_url || '',
                digest: asset.digest || '',
                updatedAt: asset.updated_at || ''
            };
            if (!isReleaseAsset({ repo, tag: raw.tag_name }, normalized)) {
                throw new Error(`Asset URL does not match the GitHub release ${raw.tag_name}`);
            }
            return normalized;
        })
    };
}

function readCache(repo) {
    try {
        const raw = localStorage.getItem(RELEASES_CACHE_PREFIX + repoKey(repo));
        if (!raw) return null;

        const parsed = JSON.parse(raw);
        // Old caches may contain a silently truncated five-page history or fabricated zeroes.
        if (parsed?.complete !== true || !Array.isArray(parsed.releases)
            || !parsed.releases.every((release) => Array.isArray(release.assets)
                && release.assets.every((asset) => Number.isSafeInteger(asset.downloads) && asset.downloads >= 0))) return null;
        return parsed;
    } catch (error) {
        return null;
    }
}

function writeCache(repo, releases) {
    try {
        localStorage.setItem(RELEASES_CACHE_PREFIX + repoKey(repo), JSON.stringify({
            at: Date.now(),
            complete: true,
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
            const tags = new Set();
            const { pages, stale } = await fetchPaged(`${repoApi(repo)}/releases?per_page=100`, {
                headers: {
                    Accept: 'application/vnd.github+json',
                    'X-GitHub-Api-Version': API_VERSION
                },
                cache: 'no-cache'
            }, (payload) => {
                if (!Array.isArray(payload)) throw new Error('Unexpected GitHub releases payload');
                return payload.map((raw) => {
                    const release = normalizeRelease(raw, repo);
                    if (tags.has(release.tag)) throw new Error(`Duplicate GitHub release across pages: ${release.tag}`);
                    tags.add(release.tag);
                    return release;
                });
            });

            const releases = pages.flat();
            if (!stale) writeCache(repo, releases);
            return releases;
        } catch (error) {
            markCatalogStale();
            if (cache) {
                console.warn(`Using cached releases for ${repoKey(repo)} after a GitHub error`, error);
                return cache.releases;
            }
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
        const { pages, stale } = await fetchPaged(`${repoApi(repo)}/git/trees/HEAD?recursive=1`, {
            headers: {
                Accept: 'application/vnd.github+json',
                'X-GitHub-Api-Version': API_VERSION
            },
            cache: 'no-cache'
        });

        const tree = pages.flatMap((payload) => {
            if (!Array.isArray(payload.tree) || payload.truncated) {
                throw new Error('Unexpected GitHub tree payload');
            }
            return payload.tree;
        });

        const paths = tree
            .filter((entry) => entry.type === 'blob')
            .map((entry) => entry.path);
        if (!stale) writeTreeCache(repo, paths);
        return paths;
    } catch (error) {
        markCatalogStale();
        if (cache) {
            console.warn(`Using cached repository tree for ${repoKey(repo)} after a GitHub error`, error);
            return cache.paths;
        }
        throw error;
    }
}

/**
 * Recognizes binary JAR names, excluding documentation and test artifacts.
 *
 * @param {object} asset release asset
 * @returns {boolean} whether the name identifies a binary JAR
 */
export function isJarAsset(asset) {
    return typeof asset?.name === 'string'
        && !/[/\\\x00-\x1f]/.test(asset.name)
        && /\.jar$/i.test(asset.name)
        && !/-(sources|javadoc|tests|test-fixtures)\.jar$/i.test(asset.name);
}

/**
 * Verifies that an asset URL belongs to its repository, tag and exact filename.
 *
 * Releases without repository information retain support for in-memory manifests.
 *
 * @param {object} release normalized release
 * @param {object} asset release asset
 * @returns {boolean} whether the URL matches the GitHub release
 */
export function isReleaseAsset(release, asset) {
    if (!release.repo) return true;
    try {
        const url = new URL(asset.url);
        const expected = `/${release.repo.owner}/${release.repo.name}/releases/download/${release.tag}/${asset.name}`;
        const actual = decodeURIComponent(url.pathname);
        const prefix = `/${release.repo.owner}/${release.repo.name}/releases/download/`;
        return url.protocol === 'https:' && url.hostname === 'github.com'
            && !url.port && !url.username && !url.password && !url.search && !url.hash
            && actual.slice(0, prefix.length).toLowerCase() === prefix.toLowerCase()
            && actual.slice(prefix.length) === expected.slice(prefix.length);
    } catch (error) {
        return false;
    }
}

function artifactStem(name) {
    return String(name).replace(/\.jar$/i, '')
        .replace(/[-_]v?\d+(?:\.\d+)*(?:[-+][0-9A-Za-z.-]+)?$/i, '');
}

/**
 * Selects an unambiguous plugin JAR from a release.
 *
 * @param {object} release normalized release
 * @param {object|null} plugin optional plugin identity used for multi-JAR releases
 * @returns {object|null} JAR asset or null when the release has none
 */
export function pickJar(release, plugin = null) {
    const jars = (release.assets || []).filter((asset) => (
        isJarAsset(asset) && isReleaseAsset(release, asset)
    ));
    if (jars.length === 1) return jars[0];
    if (!jars.length) return null;

    const tagPrefix = String(release.tag || '').replace(/\/v?\d[^/]*$/, '');
    const identities = plugin
        ? [plugin.id, plugin.name, String(plugin.source || '').split('/').at(-1)]
        : [tagPrefix, artifactStem(String(release.tag || '').split('/').at(-1))];
    const keys = new Set(identities.map(norm).filter(Boolean));
    const matches = jars.filter((asset) => keys.has(norm(artifactStem(asset.name))));
    return matches.length === 1 ? matches[0] : null;
}

/**
 * Extracts a version string from a tag or a JAR name.
 *
 * @param {object} release normalized release
 * @returns {string} version without a leading "v", or an empty string
 */
export function versionOf(release) {
    if (!release) return '';

    const pattern = /(?:^|[-_])v?(\d+(?:\.\d+){0,3}(?:-[0-9A-Za-z][0-9A-Za-z.-]*)?(?:\+[0-9A-Za-z.-]+)?)$/;
    const tag = String(release.tag || '').split('/').filter(Boolean).pop() || '';
    const fromTag = pattern.exec(tag);
    if (fromTag) return fromTag[1];

    const jar = pickJar(release);
    const fromJar = jar ? pattern.exec(jar.name.replace(/\.jar$/i, '')) : null;
    return fromJar ? fromJar[1] : '';
}

/**
 * Selects the newest release that ships a JAR asset.
 *
 * Stable releases win; prereleases are used only when no stable release has
 * a JAR. Draft releases are ignored.
 *
 * @param {Array<object>} releases normalized releases
 * @param {object|null} plugin optional plugin identity used for multi-JAR releases
 * @returns {{release: object, jar: object}|null} release and its JAR asset
 */
export function latestReleaseWithJar(releases, plugin = null) {
    const candidates = releases.filter((release) => !release.draft && pickJar(release, plugin));
    const stable = candidates.filter((release) => !release.prerelease);
    const pool = stable.length ? stable : candidates;
    if (!pool.length) return null;

    const release = [...pool].sort((left, right) => (
        compareVersions(versionOf(right), versionOf(left))
        || String(right.publishedAt).localeCompare(String(left.publishedAt))
    ))[0];

    return { release, jar: pickJar(release, plugin) };
}

function splitVersion(value) {
    const version = String(value).split('+', 1)[0];
    const separator = version.indexOf('-');
    const core = separator < 0 ? version : version.slice(0, separator);
    const prerelease = separator < 0 ? '' : version.slice(separator + 1);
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
    const aParts = a.prerelease.split('.');
    const bParts = b.prerelease.split('.');
    for (let index = 0; index < Math.max(aParts.length, bParts.length); index += 1) {
        if (aParts[index] === undefined) return -1;
        if (bParts[index] === undefined) return 1;
        if (aParts[index] === bParts[index]) continue;
        const aNumeric = /^\d+$/.test(aParts[index]);
        const bNumeric = /^\d+$/.test(bParts[index]);
        if (aNumeric && bNumeric) return Number(aParts[index]) - Number(bParts[index]);
        if (aNumeric !== bNumeric) return aNumeric ? -1 : 1;
        return aParts[index] < bParts[index] ? -1 : 1;
    }
    return 0;
}

function candidatesFor(release) {
    const result = [];
    const parts = release.tag.split('/').filter(Boolean);
    const versionIndex = parts.findIndex((part) => /^v?\d/.test(part));

    if (versionIndex > 0) {
        result.push(parts[versionIndex - 1]);
    } else if (versionIndex === -1 && parts.length) {
        result.push(artifactStem(parts.at(-1)));
    }

    for (const asset of release.assets || []) {
        if (!isJarAsset(asset) || !isReleaseAsset(release, asset)) continue;
        result.push(artifactStem(asset.name));
    }

    const tail = String(release.tag || '').split('/').at(-1);
    if (!/^v?\d[\w.+-]*$/i.test(tail)) result.push(artifactStem(tail));

    const seen = new Set();
    return result.filter((candidate) => {
        const key = norm(candidate);
        if (!key || seen.has(key)) return false;
        seen.add(key);
        return true;
    });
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

    return {
        id,
        name,
        side: 'other',
        glyph: name.charAt(0).toUpperCase() || '?',
        color: colorForKey(id),
        tagline: '',
        description: '',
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
    const selected = latestReleaseWithJar(sorted, plugin);
    const latest = selected?.release || null;
    const jar = selected?.jar || null;
    const totalDownloads = sorted.reduce((total, release) => {
        const releaseJar = pickJar(release, plugin);
        if (!releaseJar || !Number.isSafeInteger(releaseJar.downloads) || releaseJar.downloads < 0) {
            throw new Error(`Cannot determine a reliable JAR download count for ${plugin.id}:${release.tag}`);
        }
        const sum = total + releaseJar.downloads;
        if (!Number.isSafeInteger(sum)) throw new Error(`JAR download count overflow for ${plugin.id}`);
        return sum;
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
        if (!release || release.draft || !(release.assets || []).some((asset) => (
            isJarAsset(asset) && isReleaseAsset(release, asset)
        ))) continue;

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

    const downloads = items.reduce((total, item) => {
        const sum = total + item.totalDownloads;
        if (!Number.isSafeInteger(sum)) throw new Error('Catalog download count overflow');
        return sum;
    }, 0);
    return {
        items,
        stats: {
            plugins: items.length,
            releases: items.reduce((total, item) => total + item.releases.length, 0),
            downloads
        }
    };
}
