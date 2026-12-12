import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const CACHE_DIR = process.env.AVRIX_CACHE_DIR || join(process.cwd(), '.cache', 'catalog');
const HTTP_DIR = join(CACHE_DIR, 'http');
const MAX_CACHED_BODY = 2 * 1024 * 1024;
const GITHUB_CONCURRENCY = 8;
const STALE_HEADER = 'x-avrix-catalog-stale';
let staleCatalogData = false;

export const CATALOG_SOURCE_CONCURRENCY = 4;

/**
 * Marks the current catalog run as using old data or missing required data.
 */
export function markCatalogStale() {
    staleCatalogData = true;
}

/**
 * Reports whether this catalog run encountered a stale fallback or incomplete data.
 *
 * @returns {boolean} whether a fresh complete snapshot could not be obtained
 */
export function hasStaleCatalogData() {
    return staleCatalogData;
}

/**
 * Recognizes responses restored from an unvalidated HTTP cache.
 *
 * @param {Response} response HTTP response to inspect
 * @returns {boolean} whether the response is an outage fallback, not a validated 304
 */
export function isStaleResponse(response) {
    return response.headers.get(STALE_HEADER) === '1';
}

function cachePath(url) {
    return join(HTTP_DIR, `${createHash('sha256').update(url).digest('hex')}.json`);
}

function readCache(url) {
    try {
        const parsed = JSON.parse(readFileSync(cachePath(url), 'utf8'));
        return parsed && typeof parsed.body === 'string' ? parsed : null;
    } catch (error) {
        return null;
    }
}

function writeCache(url, entry) {
    try {
        mkdirSync(HTTP_DIR, { recursive: true });
        writeFileSync(cachePath(url), JSON.stringify(entry), 'utf8');
    } catch (error) {
        // Cache is an optimisation; a read-only workspace should not fail a build.
    }
}

function isCacheableContentType(value) {
    return /json|text|xml|yaml|x-www-form-urlencoded/i.test(String(value ?? ''));
}

function requestUrl(input) {
    if (typeof input === 'string') return input;
    if (input instanceof URL) return input.href;
    return input?.url ?? '';
}

function cachedResponse(cached, stale) {
    if (stale) markCatalogStale();
    return new Response(cached.body, {
        status: 200,
        headers: {
            'content-type': cached.contentType || 'text/plain; charset=utf-8',
            ...(cached.link ? { link: cached.link } : {}),
            ...(cached.etag ? { etag: cached.etag } : {}),
            ...(cached.lastModified ? { 'last-modified': cached.lastModified } : {}),
            ...(stale ? { [STALE_HEADER]: '1' } : {})
        }
    });
}

function retryAt(headers) {
    const now = Date.now();
    const retry = headers.get('retry-after');
    const delay = retry && /^\d+(?:\.\d+)?$/.test(retry.trim())
        ? now + Number(retry) * 1000 : Date.parse(retry || '');
    const reset = headers.get('x-ratelimit-remaining') === '0'
        ? Number(headers.get('x-ratelimit-reset')) * 1000 : NaN;
    const deadlines = [delay, reset].filter((value) => Number.isFinite(value) && value > now);
    return deadlines.length ? Math.max(...deadlines) : now + 60_000;
}

/**
 * Installs a small disk cache around GitHub API and raw-content requests.
 *
 * Responses are revalidated with ETag / Last-Modified. A stale cached body is
 * returned when GitHub is temporarily unavailable or rate limited.
 *
 * @param {typeof fetch} baseFetch fetch implementation to wrap
 */
export function installFetchCache(baseFetch = globalThis.fetch) {
    staleCatalogData = false;
    let active = 0;
    const blockedUntil = new Map();
    const waiting = [];
    const deadline = (scope) => Math.max(blockedUntil.get('all') || 0, blockedUntil.get(scope) || 0);
    const blockedError = (scope) => new Error(`GitHub ${scope} requests paused until ${new Date(deadline(scope)).toISOString()} after rate limiting`);

    const acquire = (scope) => {
        if (Date.now() < deadline(scope)) return Promise.reject(blockedError(scope));
        if (active < GITHUB_CONCURRENCY) {
            active += 1;
            return Promise.resolve();
        }
        return new Promise((resolve, reject) => waiting.push({ resolve, reject, scope }));
    };
    const release = () => {
        active -= 1;
        while (waiting.length) {
            const next = waiting.shift();
            if (Date.now() < deadline(next.scope)) {
                next.reject(blockedError(next.scope));
                continue;
            }
            active += 1;
            next.resolve();
            break;
        }
    };
    const pause = (headers, scope) => {
        blockedUntil.set(scope, Math.max(blockedUntil.get(scope) || 0, retryAt(headers)));
        // Queued and future requests must fall back locally, not each provoke another 429.
        for (let index = waiting.length - 1; index >= 0; index -= 1) {
            if (Date.now() < deadline(waiting[index].scope)) {
                const [entry] = waiting.splice(index, 1);
                entry.reject(blockedError(entry.scope));
            }
        }
    };

    globalThis.fetch = async (input, init = {}) => {
        const url = requestUrl(input);

        if (!/^https:\/\/(api\.github\.com|raw\.githubusercontent\.com)\//i.test(url)) {
            return baseFetch(input, init);
        }

        const cached = readCache(url);
        const address = new URL(url);
        const scope = address.hostname === 'api.github.com'
            ? (address.pathname.startsWith('/search/') ? 'search' : 'core') : 'raw';
        const headers = new Headers(init.headers || input?.headers);

        if (cached?.etag) headers.set('If-None-Match', cached.etag);
        if (cached?.lastModified) headers.set('If-Modified-Since', cached.lastModified);

        let acquired = false;
        try {
            await acquire(scope);
            acquired = true;
            // A concurrent request may exhaust the quota after this slot was granted.
            if (Date.now() < deadline(scope)) throw blockedError(scope);
            const response = await baseFetch(input, { ...init, headers });
            const rateHeaders = response.headers.get('x-ratelimit-remaining') === '0'
                || response.headers.has('retry-after');
            if (response.status === 429 || response.headers.has('retry-after')) pause(response.headers, 'all');
            else if (rateHeaders) pause(response.headers, scope);

            if (response.status === 304 && cached) {
                return cachedResponse({
                    ...cached,
                    link: response.headers.get('link') ?? cached.link
                }, false);
            }

            // Hold the shared slot through body transfer, not only until headers arrive.
            const buffer = await response.clone().arrayBuffer();
            if (response.status === 403) {
                const reason = new TextDecoder().decode(buffer);
                if (/secondary rate|abuse detection/i.test(reason)) pause(response.headers, 'all');
                else if (!rateHeaders && /rate.?limit/i.test(reason)) pause(response.headers, scope);
            }
            if (response.ok) {
                const contentType = response.headers.get('content-type') || '';
                const text = isCacheableContentType(contentType) && buffer.byteLength <= MAX_CACHED_BODY
                    ? new TextDecoder().decode(buffer)
                    : '';

                if (text) {
                    writeCache(url, {
                        etag: response.headers.get('etag') || '',
                        lastModified: response.headers.get('last-modified') || '',
                        contentType,
                        link: response.headers.get('link') || '',
                        body: text
                    });
                }
            } else if (response.status === 403 || response.status === 429 || response.status >= 500) {
                markCatalogStale();
                if (cached) {
                    console.warn(`GitHub returned ${response.status} for ${url}; using the cached response.`);
                    return cachedResponse(cached, true);
                }
            }

            return response;
        } catch (error) {
            markCatalogStale();
            if (cached) {
                console.warn(`Could not fetch ${url}; using the cached response.`, error.message);
                return cachedResponse(cached, true);
            }

            throw error;
        } finally {
            if (acquired) release();
        }
    };
}

/**
 * Runs async tasks with a bounded concurrency.
 *
 * @template T, R
 * @param {Array<T>} items input items
 * @param {number} limit maximum parallel tasks
 * @param {(item: T, index: number) => Promise<R>} task task function
 * @returns {Promise<Array<R>>} results in input order
 */
export async function mapLimit(items, limit, task) {
    const results = new Array(items.length);
    let cursor = 0;

    const worker = async () => {
        while (true) {
            const index = cursor;
            cursor += 1;
            if (index >= items.length) return;
            results[index] = await task(items[index], index);
        }
    };

    await Promise.all(
        Array.from({ length: Math.min(Math.max(limit, 1), items.length) }, worker)
    );

    return results;
}

/**
 * Settles bounded asynchronous tasks without aborting healthy catalog sources.
 *
 * @template T, R
 * @param {Array<T>} items input items
 * @param {number} limit maximum concurrent tasks
 * @param {(item: T, index: number) => Promise<R>} task task function
 * @returns {Promise<Array<PromiseSettledResult<R>>>} settled results in input order
 */
export async function mapSettledLimit(items, limit, task) {
    return mapLimit(items, limit, async (item, index) => {
        try {
            return { status: 'fulfilled', value: await task(item, index) };
        } catch (reason) {
            return { status: 'rejected', reason };
        }
    });
}

export const CATALOG_CACHE_DIR = CACHE_DIR;
