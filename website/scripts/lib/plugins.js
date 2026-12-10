/**
 * Discovers plugin modules directly from the repository tree.
 *
 * A module is any directory with src/main/resources/metadata.yml located at
 * the repository root or inside avrix-both / avrix-client / avrix-server.
 * Everything shown on the site is derived from metadata.yml and README.md, so
 * adding a module requires no changes in the website sources.
 */

import { mapLimit } from './cache.js';
import { fetchRepoTree } from './github.js';
import { PLUGINS_CACHE_PREFIX, RELEASES_CACHE_TTL } from './config.js';
import { fetchPluginInfo, resolveImages, resolveVideos, sideFromEnvironment } from './plugin-info.js';
import { colorForKey, titleize } from './util.js';

const MODULE_METADATA = /^(?:src\/main\/resources\/metadata\.yml|(?:(?:avrix-both|avrix-client|avrix-server)\/[^/]+|[^/]+)\/src\/main\/resources\/metadata\.yml)$/;

function sourceForPath(path) {
    return path === 'src/main/resources/metadata.yml'
        ? ''
        : path.replace(/\/src\/main\/resources\/metadata\.yml$/, '');
}

function cacheKey(repo) {
    return `${PLUGINS_CACHE_PREFIX}${repo.owner}/${repo.name}`.toLowerCase();
}

function readCache(repo) {
    try {
        const raw = localStorage.getItem(cacheKey(repo));
        if (!raw) return null;

        const parsed = JSON.parse(raw);
        if (!parsed || !Array.isArray(parsed.plugins)) return null;
        return parsed;
    } catch (error) {
        return null;
    }
}

function writeCache(repo, plugins) {
    try {
        localStorage.setItem(cacheKey(repo), JSON.stringify({
            at: Date.now(),
            plugins
        }));
    } catch (error) {
        // Caching is an optimisation only.
    }
}

/**
 * Loads all plugin modules found in the repository.
 *
 * Returns an empty array when the tree API is unavailable; the catalog then
 * falls back to release-based discovery.
 *
 * @param {{owner: string, name: string}} repo repository to inspect
 * @param {{force?: boolean}} options pass force to bypass the tree cache
 * @returns {Promise<Array<object>>} discovered plugin entries
 */
export async function loadPlugins(repo, { force = false } = {}) {
    const cache = readCache(repo);
    if (!force && cache && Date.now() - cache.at < RELEASES_CACHE_TTL) {
        return cache.plugins;
    }

    let paths;

    try {
        paths = await fetchRepoTree(repo, { force });
    } catch (error) {
        if (cache) return cache.plugins;
        console.warn('Could not read the repository tree, falling back to releases', error);
        return [];
    }

    const sources = [...new Set(paths
        .filter((path) => MODULE_METADATA.test(path))
        .map(sourceForPath))];

    const plugins = await mapLimit(sources, 6, (source) => loadPlugin(repo, source, paths));
    const result = plugins.filter(Boolean);
    // README bodies can be large; keep only the compact plugin index in storage.
    writeCache(repo, result.map(({ info, ...plugin }) => plugin));

    return result;
}

async function loadPlugin(repo, source, paths) {
    const info = await fetchPluginInfo(repo, { source }, paths);
    if (!info?.metadata) return null;

    const metadata = info.metadata;
    const id = metadata.id || source.split('/').filter(Boolean).at(-1);
    const name = metadata.name || titleize(id);

    const plugin = {
        repo: { owner: repo.owner, name: repo.name },
        id,
        name,
        source,
        side: sideFromEnvironment(metadata.environment)
            || (source.startsWith('avrix-both/') ? 'both' : 'other'),
        glyph: name.charAt(0).toUpperCase(),
        color: colorForKey(id),
        tagline: metadata.description || info.intro || '',
        description: metadata.description || info.intro || '',
        images: resolveImages(source, info.images),
        videos: resolveVideos(source, info.videos),
        categories: Array.isArray(info.categories) ? info.categories : [],
        metadata,
        info
    };

    if (info.icon) plugin.icon = info.icon;

    return plugin;
}
