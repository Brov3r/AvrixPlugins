import { mkdtemp, mkdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

import { afterEach, beforeEach, expect, test, vi } from 'vitest';

let cache;
let directory;

beforeEach(async () => {
    const root = join(tmpdir(), 'opencode');
    await mkdir(root, { recursive: true });
    directory = await mkdtemp(join(root, 'catalog-http-test-'));
    vi.stubEnv('AVRIX_CACHE_DIR', directory);
    vi.stubGlobal('fetch', vi.fn(() => { throw new Error('Tests must never access the network'); }));
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    vi.resetModules();
    cache = await import('./cache.js');
});

afterEach(async () => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
    await rm(directory, { recursive: true, force: true });
});

function response(body = '{}', headers = {}) {
    return new Response(body, { headers: { 'content-type': 'application/json', ...headers } });
}

test('shares one concurrency limit across API and raw requests, holding slots until bodies complete', async () => {
    const controllers = [];
    const baseFetch = vi.fn(async () => new Response(new ReadableStream({
        start(controller) { controllers.push(controller); }
    }), { headers: { 'content-type': 'application/json' } }));
    cache.installFetchCache(baseFetch);
    const requests = Array.from({ length: 9 }, (_, index) => fetch(index % 2
        ? `https://raw.githubusercontent.com/Community/Plugins/HEAD/${index}.md`
        : `https://api.github.com/repos/Community/Plugins/releases?page=${index}`));
    // Both acquire() and the injected fetch resolve through microtasks, with no timers/network.
    await Promise.resolve();
    await Promise.resolve();
    expect(baseFetch).toHaveBeenCalledTimes(8);
    expect(controllers).toHaveLength(8);
    const finish = (controller) => {
        controller.enqueue(new TextEncoder().encode('{}'));
        controller.close();
    };
    // The ninth body is made finite too once its request is admitted.
    baseFetch.mockImplementation(async () => response());
    controllers.forEach(finish);
    await Promise.all(requests);
    expect(baseFetch).toHaveBeenCalledTimes(9);
    expect(cache.hasStaleCatalogData()).toBe(false);
});

test('bounds concurrent sources while preserving settled result order and failures', async () => {
    let active = 0;
    let peak = 0;
    let resume;
    const gate = new Promise((resolve) => { resume = resolve; });
    const result = cache.mapSettledLimit(Array.from({ length: 11 }, (_, index) => index),
        cache.CATALOG_SOURCE_CONCURRENCY, async (index) => {
            active += 1;
            peak = Math.max(peak, active);
            await gate;
            active -= 1;
            if (index === 3) throw new Error('One source failed');
            return index;
        });
    expect(active).toBe(4);
    resume();
    const settled = await result;
    expect(peak).toBe(4);
    expect(settled[3].status).toBe('rejected');
    expect(settled[10]).toEqual({ status: 'fulfilled', value: 10 });
});

test('revalidates cached bodies with ETag without marking a validated 304 stale', async () => {
    const url = 'https://api.github.com/repos/Community/Plugins/releases?per_page=100';
    const link = '<https://api.github.com/repos/Community/Plugins/releases?page=2>; rel="next"';
    const baseFetch = vi.fn()
        .mockResolvedValueOnce(response('[{"tag":"v1"}]', { etag: '"release-v1"', link }))
        .mockImplementationOnce(async (_, init) => {
            expect(init.headers.get('if-none-match')).toBe('"release-v1"');
            expect(init.headers.get('accept')).toBe('application/vnd.github+json');
            return new Response(null, { status: 304 });
        });
    cache.installFetchCache(baseFetch);
    await fetch(url);
    const revalidated = await fetch(url, { headers: new Headers({ Accept: 'application/vnd.github+json' }) });
    expect(await revalidated.json()).toEqual([{ tag: 'v1' }]);
    expect(revalidated.headers.get('link')).toBe(link);
    expect(cache.isStaleResponse(revalidated)).toBe(false);
    expect(cache.hasStaleCatalogData()).toBe(false);
});

test('marks raw HTTP outage fallback stale, but does not refresh its cache validators', async () => {
    const url = 'https://raw.githubusercontent.com/Community/Plugins/HEAD/README.md';
    const baseFetch = vi.fn()
        .mockResolvedValueOnce(new Response('Author README', { headers: { 'content-type': 'text/plain', etag: '"author-1"' } }))
        .mockResolvedValueOnce(new Response('Unavailable', { status: 503 }));
    cache.installFetchCache(baseFetch);
    await fetch(url);
    const fallback = await fetch(url);
    expect(await fallback.text()).toBe('Author README');
    expect(fallback.headers.get('etag')).toBe('"author-1"');
    expect(cache.isStaleResponse(fallback)).toBe(true);
    expect(cache.hasStaleCatalogData()).toBe(true);
});

test('follows the cached next-page Link through 304 revalidation without truncating release history', async () => {
    const stored = new Map();
    vi.stubGlobal('localStorage', {
        getItem: (key) => stored.get(key) ?? null,
        setItem: (key, value) => stored.set(key, value)
    });
    const endpoint = 'https://api.github.com/repos/Community/Plugins/releases';
    const baseFetch = vi.fn(async (url) => {
        const page = Number(new URL(url).searchParams.get('page') || 1);
        return response(JSON.stringify([{ tag_name: `sample/v1.0.${page}`, assets: [] }]), {
            etag: `"page-${page}"`,
            ...(page === 1 ? { link: `<${endpoint}?per_page=100&page=2>; rel="next"` } : {})
        });
    });
    cache.installFetchCache(baseFetch);
    const { fetchReleases } = await import('./github.js');
    const repo = { owner: 'Community', name: 'Plugins' };
    const original = await fetchReleases(repo, { force: true });
    baseFetch.mockImplementation(async (_, init) => {
        expect(init.headers.get('if-none-match')).toMatch(/^"page-[12]"$/);
        return new Response(null, { status: 304 });
    });
    expect(await fetchReleases(repo, { force: true })).toEqual(original);
    expect(original).toHaveLength(2);
    expect(baseFetch).toHaveBeenCalledTimes(4);
    expect(cache.hasStaleCatalogData()).toBe(false);
});

test('does not redate the release model cache when complete HTTP pagination used stale fallback pages', async () => {
    const stored = new Map();
    const setItem = vi.fn((key, value) => stored.set(key, value));
    vi.stubGlobal('localStorage', { getItem: (key) => stored.get(key) ?? null, setItem });
    const endpoint = 'https://api.github.com/repos/Community/Plugins/releases';
    const baseFetch = vi.fn(async (url) => {
        const page = Number(new URL(url).searchParams.get('page') || 1);
        return response(JSON.stringify([{ tag_name: `sample/v1.0.${page}`, assets: [] }]), {
            ...(page === 1 ? { link: `<${endpoint}?page=2>; rel="next"` } : {})
        });
    });
    cache.installFetchCache(baseFetch);
    const { fetchReleases } = await import('./github.js');
    const repo = { owner: 'Community', name: 'Plugins' };
    const original = await fetchReleases(repo, { force: true });
    const persisted = [...stored.values()];
    baseFetch.mockImplementation(async () => new Response('Unavailable', { status: 503 }));
    expect(await fetchReleases(repo, { force: true })).toEqual(original);
    expect(cache.hasStaleCatalogData()).toBe(true);
    expect(setItem).toHaveBeenCalledTimes(1);
    expect([...stored.values()]).toEqual(persisted);
});

test('stops queued and subsequent requests after a 429 instead of sending a rate-limit avalanche', async () => {
    let calls = 0;
    const baseFetch = vi.fn(async () => {
        calls += 1;
        return calls === 1
            ? new Response('Rate limited', { status: 429, headers: { 'retry-after': '60' } })
            : response();
    });
    cache.installFetchCache(baseFetch);
    const settled = await Promise.allSettled(Array.from({ length: 40 }, (_, index) => (
        fetch(`https://api.github.com/repos/Community/Plugins/releases?page=${index}`)
    )));
    expect(baseFetch.mock.calls.length).toBeLessThanOrEqual(8);
    expect(settled.some((entry) => entry.status === 'rejected')).toBe(true);
    const before = baseFetch.mock.calls.length;
    await expect(fetch('https://raw.githubusercontent.com/Community/Plugins/HEAD/new.md')).rejects.toThrow(/paused until/);
    expect(baseFetch).toHaveBeenCalledTimes(before);
    expect(cache.hasStaleCatalogData()).toBe(true);
});

test('a primary search limit does not block the independent core API and raw budgets', async () => {
    const baseFetch = vi.fn()
        .mockResolvedValueOnce(response('{"items":[]}', {
            'x-ratelimit-remaining': '0',
            'x-ratelimit-reset': String(Math.floor(Date.now() / 1000) + 60)
        }))
        .mockImplementation(async () => response());
    cache.installFetchCache(baseFetch);
    await fetch('https://api.github.com/search/repositories?q=topic:avrix-plugin');
    await fetch('https://api.github.com/repos/Community/Plugins/releases');
    await fetch('https://raw.githubusercontent.com/Community/Plugins/HEAD/README.md');
    expect(cache.hasStaleCatalogData()).toBe(false);
    await expect(fetch('https://api.github.com/search/repositories?q=topic:avrix-plugin&page=2')).rejects.toThrow(/search requests paused/);
    expect(baseFetch).toHaveBeenCalledTimes(3);
});

test('detects a secondary 403 limit from its body even when quota headers are absent', async () => {
    const baseFetch = vi.fn(async () => new Response(
        '{"message":"You have exceeded a secondary rate limit."}', { status: 403 }
    ));
    cache.installFetchCache(baseFetch);
    expect((await fetch('https://api.github.com/repos/Community/Plugins/releases')).status).toBe(403);
    await expect(fetch('https://api.github.com/repos/Community/Other/releases')).rejects.toThrow(/paused until/);
    expect(baseFetch).toHaveBeenCalledTimes(1);
});

test('does not mark ordinary optional-file 404s stale', async () => {
    cache.installFetchCache(vi.fn(async () => new Response('', { status: 404 })));
    await fetch('https://raw.githubusercontent.com/Community/Plugins/HEAD/categories.txt');
    expect(cache.hasStaleCatalogData()).toBe(false);
});
