/**
 * Reads a previous snapshot for per-source recovery during GitHub outages.
 */

import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { isDeepStrictEqual } from 'node:util';

import { withoutReleaseMetadata } from './plugin-info.js';
import { markCatalogStale } from './cache.js';

/**
 * Reads the split snapshot, with support for the older full catalog format.
 *
 * @param {string} dataDir catalog data directory
 * @returns {Promise<object|null>} previous snapshot, or null when unavailable
 */
export async function readPreviousSnapshot(dataDir) {
    for (const filename of ['catalog-index.json', 'catalog.json']) {
        try {
            const snapshot = JSON.parse(await readFile(join(dataDir, filename), 'utf8'));
            if (!Array.isArray(snapshot.items) || !snapshot.items.length) continue;

            if (filename === 'catalog-index.json') {
                snapshot.items = await Promise.all(snapshot.items.map(async (item) => {
                    try {
                        const detail = JSON.parse(await readFile(
                            join(dataDir, 'plugins', `${encodeURIComponent(item.id)}.json`), 'utf8'
                        ));
                        if (detail.id === item.id && detail.plugin?.id === item.id
                            && isDeepStrictEqual(detail.plugin.repo, item.plugin?.repo)
                            && (detail.latest?.tag ?? null) === (item.latest?.tag ?? null)) return detail;
                        console.warn(`Previous detail identity or release tag does not match the index for ${item.id}; keeping its index entry.`);
                    } catch (error) {
                        console.warn(`Previous detail unavailable for ${item.id}; keeping its index entry`, error.message);
                    }
                    return item;
                }));
            }

            return snapshot;
        } catch (error) {
            if (error.code !== 'ENOENT') console.warn(`Could not read previous ${filename}`, error.message);
        }
    }

    return null;
}

/**
 * Keeps previous entries for sources that failed or unexpectedly returned no plugins.
 *
 * @param {Array<object>} sources requested repositories, in result order
 * @param {Array<PromiseSettledResult<object>>} results source load results
 * @param {object|null} previous previous snapshot
 * @returns {Array<object>} models ready to merge
 */
export function recoverSourceModels(sources, results, previous) {
    return results.flatMap((result, index) => {
        const repo = sources[index];
        const slug = `${repo.owner}/${repo.name}`;
        const items = (previous?.items || []).filter((item) => {
            const source = item.plugin?.repo;
            return source && `${source.owner}/${source.name}`.toLowerCase() === slug.toLowerCase();
        });
        if (result.status === 'fulfilled' && result.value.items.length
            && (!result.value.incomplete || !items.length)) {
            console.log(`  ${slug}: ${result.value.items.length} plugins`);
            return [result.value];
        }

        console.warn(`  ${slug} failed or returned an incomplete/empty catalog`, result.status === 'rejected' ? result.reason : '');
        markCatalogStale();
        if (!items.length) return [];
        console.warn(`  Keeping ${items.length} previous plugin entries for ${slug}.`);
        const recovered = items.map((item) => {
            if (!item.latest || item.plugin.metadataRef === item.latest.tag) return item;
            console.warn(`  Previous metadata for ${item.id} has no matching release-tag provenance; keeping its release but marking compatibility unknown.`);
            return { ...item, plugin: withoutReleaseMetadata(item.plugin) };
        });
        return [{ items: recovered, stale: true }];
    });
}

/**
 * Verifies both published indexes and every referenced detail before a build.
 *
 * Formatting differences between indexes are allowed; their parsed data must
 * be identical. Staged snapshots can use a suffix for detail filenames.
 * Selected JARs require reliable sizes and download counts matching the detail.
 *
 * @param {{indexPath: string, publicIndexPath: string, pluginsDir: string, detailSuffix?: string}} paths snapshot paths
 * @returns {Promise<void>} resolves only for a complete, consistent snapshot
 * @throws {Error} when an index or detail is missing, invalid or inconsistent
 */
export async function verifyCatalogFiles({ indexPath, publicIndexPath, pluginsDir, detailSuffix = '' }) {
    try {
        const [index, published] = await Promise.all([indexPath, publicIndexPath].map(async (path) => (
            JSON.parse(await readFile(path, 'utf8'))
        )));
        if (!isDeepStrictEqual(index, published)) {
            throw new Error(`${indexPath} and ${publicIndexPath} contain different catalog data`);
        }
        if (!Array.isArray(index.items) || !index.items.length) {
            throw new Error(`${indexPath} has no catalog items`);
        }

        const ids = new Set();
        for (const item of index.items) {
            if (typeof item.id !== 'string' || !item.id || item.plugin?.id !== item.id) {
                throw new Error(`Invalid plugin identity in ${indexPath}: ${String(item.id)}`);
            }
            if (ids.has(item.id.toLowerCase())) throw new Error(`Duplicate plugin id: ${item.id}`);
            ids.add(item.id.toLowerCase());
            const path = join(pluginsDir, `${encodeURIComponent(item.id)}.json${detailSuffix}`);
            const detail = JSON.parse(await readFile(path, 'utf8'));
            if (detail.id !== item.id || detail.plugin?.id !== item.id
                || !isDeepStrictEqual(detail.plugin?.repo, item.plugin.repo)) {
                throw new Error(`Plugin identity does not match the index in ${path}`);
            }
            const tag = item.latest?.tag ?? null;
            if ((item.latest && (typeof tag !== 'string' || !tag))
                || (detail.latest?.tag ?? null) !== tag) {
                throw new Error(`Latest release tag does not match the index for ${item.id} in ${path}`);
            }
            const metadataRef = item.plugin.metadataRef ?? null;
            if ((detail.plugin.metadataRef ?? null) !== metadataRef || (metadataRef && metadataRef !== tag)) {
                throw new Error(`Metadata revision does not match the selected release for ${item.id} in ${path}`);
            }
            const tags = (item.releases || []).map((release) => release.tag);
            const detailTags = (detail.releases || []).map((release) => release.tag);
            if (!isDeepStrictEqual(tags, detailTags) || (tag && !tags.includes(tag))) {
                throw new Error(`Release tags do not match the index for ${item.id} in ${path}`);
            }
            if (!isDeepStrictEqual(item.jar ?? null, detail.jar ?? null) || (!tag && item.jar)) {
                throw new Error(`Selected JAR does not match the index for ${item.id} in ${path}`);
            }
            if (item.jar) {
                const metrics = [
                    ['JAR size', item.jar.size],
                    ['JAR downloads', item.jar.downloads],
                    ['totalDownloads', item.totalDownloads],
                    ['detail totalDownloads', detail.totalDownloads]
                ];
                for (const [label, value] of metrics) {
                    if (!Number.isSafeInteger(value) || value < 0) {
                        throw new Error(`Unknown or invalid ${label} for ${item.id} in ${path}`);
                    }
                }
                if (item.totalDownloads !== detail.totalDownloads) {
                    throw new Error(`totalDownloads does not match the index for ${item.id} in ${path}`);
                }
                if (item.totalDownloads < item.jar.downloads) {
                    throw new Error(`totalDownloads is less than selected JAR downloads for ${item.id} in ${path}`);
                }
            }
        }
    } catch (error) {
        throw new Error(`Catalog snapshot is inconsistent: ${error.message}. Run "npm run catalog" in website to regenerate both indexes and plugin details.`, { cause: error });
    }
}
