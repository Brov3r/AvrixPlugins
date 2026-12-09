/**
 * Builds and merges catalog models for one or more repositories.
 */

import { buildCatalog, fetchReleases } from './github.js';
import { loadPlugins } from './plugins.js';

/**
 * Loads modules and releases for a single repository.
 *
 * @param {{owner: string, name: string}} repo repository
 * @param {{force?: boolean}} options pass force to bypass caches
 * @returns {Promise<{items: Array<object>, stats: object}>} catalog model
 */
export async function loadSourceModel(repo, { force = false } = {}) {
    const [plugins, releases] = await Promise.all([
        loadPlugins(repo, { force }),
        fetchReleases(repo, { force })
    ]);

    return buildCatalog({ plugins }, releases);
}

/**
 * Merges catalog models from several repositories.
 *
 * @param {Array<{items: Array<object>, stats: object}>} models models to merge
 * @returns {{items: Array<object>, stats: {plugins: number, releases: number, downloads: number}}}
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

    return {
        items: merged,
        stats: {
            plugins: merged.length,
            releases: merged.reduce((total, item) => total + item.releases.length, 0),
            downloads: merged.reduce((total, item) => total + (item.totalDownloads || 0), 0)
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
    const results = await Promise.allSettled(
        sources.map((repo) => loadSourceModel(repo, { force }))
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

    return { ...mergeModels(models), errors };
}
