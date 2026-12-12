import { afterEach, beforeEach, expect, test, vi } from 'vitest';

import { hasStaleCatalogData } from './cache.js';
import { RELEASES_CACHE_PREFIX } from './config.js';
import { mergeModels } from './catalog-model.js';
import { buildCatalog, fetchReleases, topicDiscoveryIncomplete } from './github.js';
import { recoverSourceModels } from './snapshot.js';

const repo = { owner: 'Community', name: 'History' };
const endpoint = 'https://api.github.com/repos/Community/History/releases';
let storage;

beforeEach(() => {
    storage = new Map();
    vi.stubGlobal('localStorage', {
        getItem: vi.fn((key) => storage.get(key) ?? null),
        setItem: vi.fn((key, value) => storage.set(key, value))
    });
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    vi.spyOn(console, 'log').mockImplementation(() => {});
});

afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
});

function rawRelease(number, downloads = number) {
    const tag = `sample/v1.0.${number}`;
    const name = `sample-1.0.${number}.jar`;
    return {
        tag_name: tag,
        published_at: '2026-01-01T00:00:00Z',
        draft: false,
        prerelease: false,
        assets: [{
            name, size: 10, download_count: downloads,
            browser_download_url: `https://github.com/Community/History/releases/download/${encodeURIComponent(tag)}/${name}`
        }]
    };
}

function jsonResponse(payload, next) {
    return new Response(JSON.stringify(payload), {
        headers: {
            'content-type': 'application/json',
            ...(next ? { link: `<${next}>; rel="next"` } : {})
        }
    });
}

test('reads more than 500 releases and counts real binary downloads including genuine zero', async () => {
    const fetchMock = vi.fn(async (url) => {
        const page = Number(new URL(url).searchParams.get('page') || 1);
        const start = (page - 1) * 100;
        const entries = Array.from({ length: Math.min(100, 601 - start) }, (_, index) => rawRelease(start + index));
        return jsonResponse(entries, page < 7 ? `${endpoint}?per_page=100&page=${page + 1}` : undefined);
    });
    vi.stubGlobal('fetch', fetchMock);
    const releases = await fetchReleases(repo, { force: true });
    const catalog = buildCatalog({ plugins: [{ id: 'sample', name: 'Sample', repo }] }, releases);
    expect(fetchMock).toHaveBeenCalledTimes(7);
    expect(releases).toHaveLength(601);
    expect(releases[0].assets[0].downloads).toBe(0);
    expect(catalog.items[0].latest.tag).toBe('sample/v1.0.600');
    expect(catalog.stats.downloads).toBe(600 * 601 / 2);
    expect(JSON.parse([...storage.values()][0]).complete).toBe(true);
});

test.each([
    ['cycle', `${endpoint}?per_page=100`],
    ['origin', 'https://attacker.example/releases?page=2'],
    ['endpoint', 'https://api.github.com/repos/Other/History/releases?page=2'],
    ['credentials', 'https://user:password@api.github.com/repos/Community/History/releases?page=2']
])('rejects pagination %s before following the unsafe/repeated link', async (_, next) => {
    const fetchMock = vi.fn(async () => jsonResponse([rawRelease(1)], next));
    vi.stubGlobal('fetch', fetchMock);
    await expect(fetchReleases(repo, { force: true })).rejects.toThrow(/pagination/);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(localStorage.setItem).not.toHaveBeenCalled();
});

test('accepts GitHub numeric repository pagination links while preserving the original source identity', async () => {
    const next = 'https://api.github.com/repositories/123456/releases?page=2&per_page=100';
    const fetchMock = vi.fn()
        .mockResolvedValueOnce(jsonResponse([rawRelease(1)], next))
        .mockResolvedValueOnce(jsonResponse([rawRelease(2)]));
    vi.stubGlobal('fetch', fetchMock);
    const releases = await fetchReleases(repo, { force: true });
    expect(releases).toHaveLength(2);
    expect(releases.every((release) => release.repo.owner === repo.owner && release.repo.name === repo.name)).toBe(true);
    expect(fetchMock.mock.calls[1][0]).toBe(next);
});

test('rejects a malformed later page and recovers the complete previous source snapshot', async () => {
    vi.stubGlobal('fetch', vi.fn()
        .mockResolvedValueOnce(jsonResponse([rawRelease(2)], `${endpoint}?page=2`))
        .mockResolvedValueOnce(jsonResponse({ message: 'Not a release array' })));
    const result = await Promise.allSettled([fetchReleases(repo, { force: true })]);
    expect(result[0].status).toBe('rejected');
    expect(localStorage.setItem).not.toHaveBeenCalled();
    const previousRelease = {
        tag: 'sample/v1.0.1', assets: [{ name: 'sample-1.0.1.jar', downloads: 17 }]
    };
    const previousItem = {
        id: 'sample', plugin: { id: 'sample', repo, metadataRef: previousRelease.tag },
        latest: previousRelease, releases: [previousRelease], downloads: 17, totalDownloads: 17
    };
    const models = recoverSourceModels([repo], result, { items: [previousItem] });
    const catalog = mergeModels(models);
    expect(catalog.items).toEqual([previousItem]);
    expect(catalog.stats.downloads).toBe(17);
    expect(catalog.stale).toBe(true);
});

test.each([undefined, null, -1, '0', 1.5])('does not turn unknown/invalid download_count %s into a real zero', async (count) => {
    const entry = rawRelease(1);
    entry.assets[0].download_count = count;
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse([entry])));
    await expect(fetchReleases(repo, { force: true })).rejects.toThrow(/download_count/);
    expect(localStorage.setItem).not.toHaveBeenCalled();
});

test('accepts a measured zero download count', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse([rawRelease(1, 0)])));
    const releases = await fetchReleases(repo, { force: true });
    expect(buildCatalog({ plugins: [] }, releases).stats.downloads).toBe(0);
});

test('sums only binary downloads across stable and prerelease history, not source artifacts', async () => {
    const stable = rawRelease(1, 2);
    const prerelease = { ...rawRelease(2, 3), prerelease: true };
    const source = { ...stable.assets[0], name: 'sample-1.0.1-sources.jar', download_count: 1000 };
    source.browser_download_url = stable.assets[0].browser_download_url.replace(/\.jar$/, '-sources.jar');
    stable.assets.unshift(source);
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse([prerelease, stable])));
    const catalog = buildCatalog({ plugins: [] }, await fetchReleases(repo, { force: true }));
    expect(catalog.items[0].latest.tag).toBe(stable.tag_name);
    expect(catalog.items[0].downloads).toBe(2);
    expect(catalog.items[0].totalDownloads).toBe(5);
    expect(catalog.stats.downloads).toBe(5);
});

test('rejects missing asset lists instead of publishing an apparently unreleased plugin', async () => {
    const entry = rawRelease(1);
    delete entry.assets;
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse([entry])));
    await expect(fetchReleases(repo, { force: true })).rejects.toThrow(/Incomplete/);
});

test('does not reuse a cache at the current prefix unless it can prove complete pagination', async () => {
    storage.set(`${RELEASES_CACHE_PREFIX}community/history`, JSON.stringify({
        at: Date.now(), releases: [{ tag: 'legacy/v9.0.0', assets: [] }]
    }));
    const fetchMock = vi.fn(async () => jsonResponse([rawRelease(1)]));
    vi.stubGlobal('fetch', fetchMock);
    const releases = await fetchReleases(repo);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(releases[0].tag).toBe('sample/v1.0.1');
});

test('uses only a previously complete release cache after a later network failure and marks it stale', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse([rawRelease(1)])));
    const complete = await fetchReleases(repo, { force: true });
    vi.stubGlobal('fetch', vi.fn()
        .mockResolvedValueOnce(jsonResponse([rawRelease(2)], `${endpoint}?page=2`))
        .mockRejectedValueOnce(new Error('Offline')));
    const fallback = await fetchReleases(repo, { force: true });
    expect(fallback).toEqual(complete);
    expect(hasStaleCatalogData()).toBe(true);
    expect(localStorage.setItem).toHaveBeenCalledTimes(1);
});

test('an ambiguous binary JAR does not silently contribute zero downloads', () => {
    const normalized = {
        tag: 'v1.0.0',
        assets: [
            { name: 'sample-1.0.0.jar', downloads: 12 },
            { name: 'other-1.0.0.jar', downloads: 34 }
        ]
    };
    // Both artifact names match this plugin's declared aliases; selecting one is unsafe.
    expect(() => buildCatalog({
        plugins: [{ id: 'sample', name: 'Other' }]
    }, [normalized])).toThrow(/reliable JAR download count/);
});

test.each([
    [1001, 10, 100, false, true],
    [1000, 10, 100, false, false],
    [100, 1, 99, false, true],
    [1, 1, 1, true, true]
])('reports discovery completeness for total=%s page=%s returned=%s incomplete=%s', (total, page, count, incomplete, expected) => {
    expect(topicDiscoveryIncomplete({
        total_count: total, items: Array.from({ length: count }, () => ({})), incomplete_results: incomplete
    }, { page, pageSize: 100, maxPages: 10 })).toBe(expected);
});
