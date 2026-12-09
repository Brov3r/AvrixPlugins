import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const CACHE_DIR = process.env.AVRIX_CACHE_DIR || join(process.cwd(), '.cache', 'catalog');
const HTTP_DIR = join(CACHE_DIR, 'http');
const MAX_CACHED_BODY = 2 * 1024 * 1024;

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

/**
 * Installs a small disk cache around GitHub API and raw-content requests.
 *
 * Responses are revalidated with ETag / Last-Modified. A stale cached body is
 * returned when GitHub is temporarily unavailable or rate limited.
 *
 * @param {typeof fetch} baseFetch fetch implementation to wrap
 */
export function installFetchCache(baseFetch = globalThis.fetch) {
    globalThis.fetch = async (input, init = {}) => {
        const url = requestUrl(input);

        if (!/^https:\/\/(api\.github\.com|raw\.githubusercontent\.com)\//i.test(url)) {
            return baseFetch(input, init);
        }

        const cached = readCache(url);
        const headers = new Headers(init.headers || {});

        if (cached?.etag) headers.set('If-None-Match', cached.etag);
        if (cached?.lastModified) headers.set('If-Modified-Since', cached.lastModified);

        try {
            const response = await baseFetch(input, { ...init, headers });

            if (response.status === 304 && cached) {
                return new Response(cached.body, {
                    status: 200,
                    headers: {
                        'content-type': cached.contentType || 'text/plain; charset=utf-8',
                        ...(cached.link ? { link: cached.link } : {})
                    }
                });
            }

            if (response.ok) {
                const contentType = response.headers.get('content-type') || '';
                const text = isCacheableContentType(contentType) && Number(response.headers.get('content-length') || 0) < MAX_CACHED_BODY
                    ? await response.clone().text()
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
            } else if ((response.status === 403 || response.status === 429 || response.status >= 500) && cached) {
                return new Response(cached.body, {
                    status: 200,
                    headers: {
                        'content-type': cached.contentType || 'text/plain; charset=utf-8',
                        ...(cached.link ? { link: cached.link } : {})
                    }
                });
            }

            return response;
        } catch (error) {
            if (cached) {
                return new Response(cached.body, {
                    status: 200,
                    headers: {
                        'content-type': cached.contentType || 'text/plain; charset=utf-8',
                        ...(cached.link ? { link: cached.link } : {})
                    }
                });
            }

            throw error;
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

export const CATALOG_CACHE_DIR = CACHE_DIR;
