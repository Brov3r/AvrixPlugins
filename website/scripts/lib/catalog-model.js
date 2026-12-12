/**
 * Builds and merges catalog models for one or more repositories.
 */

import { buildCatalog, fetchReleases } from './github.js';
import {
    CATALOG_SOURCE_CONCURRENCY, mapLimit, mapSettledLimit, markCatalogStale
} from './cache.js';
import { loadPlugins, loadReleasedPlugin } from './plugins.js';

/**
 * Loads modules and releases for a single repository.
 *
 * @param {{owner: string, name: string}} repo repository
 * @param {{force?: boolean}} options pass force to bypass caches
 * @returns {Promise<{items: Array<object>, stats: object, incomplete: boolean, stale?: boolean}>} catalog model and discovery status
 */
export async function loadSourceModel(repo, { force = false } = {}) {
    const [pluginResult, releaseResult] = await Promise.allSettled([
        loadPlugins(repo, { force }),
        fetchReleases(repo, { force })
    ]);
    if (releaseResult.status === 'rejected') throw releaseResult.reason;
    const incomplete = pluginResult.status === 'rejected';
    if (incomplete) {
        markCatalogStale();
        console.warn(`Module discovery failed for ${repo.owner}/${repo.name}; using release-based discovery`, pluginResult.reason);
    }
    const plugins = incomplete ? [] : pluginResult.value;
    const releases = releaseResult.value;

    const catalog = buildCatalog({ plugins }, releases);
    await mapLimit(catalog.items.filter((item) => item.latest), 6, async (item) => {
        item.plugin = await loadReleasedPlugin(repo, item.plugin, item.latest);
    });
    const stale = incomplete || catalog.items.some((item) => item.latest && item.plugin.metadataRef !== item.latest.tag);
    if (stale) markCatalogStale();
    return { ...catalog, incomplete, ...(stale ? { stale: true } : {}) };
}

/**
 * Merges catalog models from several repositories.
 *
 * @param {Array<{items: Array<object>, stats?: object, stale?: boolean, incomplete?: boolean}>} models models to merge
 * @returns {{items: Array<object>, stale?: boolean, stats: {plugins: number, releases: number, downloads: number}}}
 *     merged catalog
 */
export function mergeModels(models) {
    const items = models.flatMap((model) => model.items);
    const unique = new Map();
    const usedIds = new Map();

    for (const item of items) {
        const repo = item.plugin.repo;
        const key = `${repo?.owner || ''}/${repo?.name || ''}/${item.id}`.toLowerCase();
        if (unique.has(key)) continue;

        if (usedIds.has(String(item.id).toLowerCase()) && usedIds.get(String(item.id).toLowerCase()) !== key) {
            const suffix = `${repo?.owner || 'source'}-${repo?.name || 'repo'}`.toLowerCase();
            let candidate = `${item.id}-${suffix}`;
            let counter = 2;

            while (usedIds.has(candidate.toLowerCase())) {
                candidate = `${item.id}-${suffix}-${counter}`;
                counter += 1;
            }

            item.id = candidate;
            if (item.plugin) item.plugin.id = candidate;
        }

        usedIds.set(String(item.id).toLowerCase(), key);
        unique.set(key, item);
    }

    const merged = [...unique.values()].sort((left, right) => {
        const leftDate = left.latest?.publishedAt || '';
        const rightDate = right.latest?.publishedAt || '';
        if (leftDate && rightDate) return rightDate.localeCompare(leftDate);
        if (leftDate) return -1;
        if (rightDate) return 1;
        return 0;
    });

    const downloads = merged.reduce((total, item) => {
        if (!Number.isSafeInteger(item.totalDownloads) || item.totalDownloads < 0) {
            throw new Error(`Unknown catalog download total for ${item.id}; refusing to replace it with zero`);
        }
        const sum = total + item.totalDownloads;
        if (!Number.isSafeInteger(sum)) throw new Error('Merged catalog download count overflow');
        return sum;
    }, 0);
    return {
        items: merged,
        ...(models.some((model) => model.stale || model.incomplete) ? { stale: true } : {}),
        stats: {
            plugins: merged.length,
            releases: merged.reduce((total, item) => total + item.releases.length, 0),
            downloads
        }
    };
}

/**
 * Loads the live catalog from all sources.
 *
 * @param {Array<{owner: string, name: string}>} sources repositories
 * @param {{force?: boolean}} options pass force to bypass caches
 * @returns {Promise<{items: Array<object>, stats: object, errors: Array<object>}>} catalog
 */
export async function loadLiveCatalog(sources, { force = false } = {}) {
    const results = await mapSettledLimit(
        sources, CATALOG_SOURCE_CONCURRENCY, (repo) => loadSourceModel(repo, { force })
    );

    const models = [];
    const errors = [];

    results.forEach((result, index) => {
        if (result.status === 'fulfilled') {
            models.push(result.value);
        } else {
            errors.push({ repo: sources[index], error: result.reason });
        }
    });

    if (errors.length) markCatalogStale();
    return { ...mergeModels(models), ...(errors.length ? { stale: true } : {}), errors };
}
