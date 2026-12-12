/**
 * Discovers plugin modules directly from the repository tree.
 *
 * A module is any directory with src/main/resources/metadata.yml located at
 * the repository root or inside avrix-both / avrix-client / avrix-server.
 * Everything shown on the site is derived from metadata.yml and README.md, so
 * adding a module requires no changes in the website sources.
 */

import { mapLimit } from './cache.js';
import { fetchRepoTree, versionOf } from './github.js';
import { PLUGINS_CACHE_PREFIX, RELEASES_CACHE_TTL } from './config.js';
import {
    applyPluginInfo, fetchPluginInfo, fetchPluginMetadata, fetchPluginReadme, resolveImages, resolveVideos,
    sideFromEnvironment, withoutReleaseMetadata
} from './plugin-info.js';
import { colorForKey, norm, titleize } from './util.js';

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
 * The caller can fall back to release-based discovery when the tree or module
 * metadata is unavailable and there is no previous module cache.
 *
 * @param {{owner: string, name: string}} repo repository to inspect
 * @param {{force?: boolean}} options pass force to bypass the tree cache
 * @returns {Promise<Array<object>>} discovered plugin entries
 * @throws {Error} when discovery is incomplete and no cached module index exists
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
        if (cache) {
            console.warn(`Could not read the tree for ${repo.owner}/${repo.name}; using cached modules`, error);
            return cache.plugins;
        }
        throw error;
    }

    const sources = [...new Set(paths
        .filter((path) => MODULE_METADATA.test(path))
        .map(sourceForPath))];

    const plugins = await mapLimit(sources, 6, (source) => loadPlugin(repo, source, paths));
    const result = plugins.filter(Boolean);
    if (result.length !== sources.length) {
        console.warn(`Only ${result.length}/${sources.length} plugin metadata files loaded for ${repo.owner}/${repo.name}.`);
        if (cache) {
            console.warn('Using the previous module index instead of caching an incomplete discovery result.');
            return cache.plugins;
        }
        throw new Error(`Incomplete plugin metadata for ${repo.owner}/${repo.name}`);
    }
    // Keep the author's README during outages instead of reconstructing it from metadata.
    writeCache(repo, result);

    return result;
}

async function loadPlugin(repo, source, paths) {
    const info = await fetchPluginInfo(repo, { source }, paths);
    if (!info?.metadata) return null;

    const metadata = info.metadata;
    const id = metadata.id || source.split('/').filter(Boolean).at(-1) || repo.name;
    const name = metadata.name || titleize(id);

    const plugin = {
        repo: { owner: repo.owner, name: repo.name },
        id,
        name,
        source,
        readmePath: info.readmePath,
        side: sideFromEnvironment(metadata.environment)
            || (source.startsWith('avrix-both/') ? 'both' : 'other'),
        glyph: name.charAt(0).toUpperCase(),
        color: colorForKey(id),
        tagline: info.intro || '',
        description: info.intro || '',
        images: resolveImages(source, info.images, info.readmePath),
        videos: resolveVideos(source, info.videos, info.readmePath),
        categories: Array.isArray(info.categories) ? info.categories : [],
        metadata,
        info
    };

    if (info.icon) plugin.icon = info.icon;

    return plugin;
}

/**
 * Loads metadata at the selected release tag without borrowing HEAD requirements.
 *
 * Missing or mismatched tag metadata leaves compatibility explicitly unknown.
 * Discovery and the catalog identifier are not changed by this enrichment.
 *
 * @param {{owner: string, name: string}} repo repository that owns the release
 * @param {object} plugin discovered plugin entry
 * @param {object} release selected normalized release
 * @returns {Promise<object>} release-specific plugin entry
 */
export async function loadReleasedPlugin(repo, plugin, release) {
    const label = `${repo.owner}/${repo.name}:${release.tag} (${plugin.id})`;
    const options = { ref: release.tag };
    let info;
    try {
        info = await fetchPluginMetadata(repo, plugin, options);
        // A module may have moved since the release; probe only identity-matching metadata.
        if (!info?.metadata || norm(info.metadata.id) !== norm(plugin.id)) {
            info = await fetchPluginMetadata(repo, { id: plugin.id }, options);
        }
    } catch (error) {
        console.warn(`Could not parse release metadata for ${label}`, error);
    }

    if (!info?.metadata || norm(info.metadata.id) !== norm(plugin.id)) {
        console.warn(`Release metadata unavailable or has a different id for ${label}; compatibility is unknown (HEAD requirements ignored).`);
        return withoutReleaseMetadata(plugin);
    }

    const version = versionOf(release);
    // Release labels come from the tag; literal author metadata versions remain unchanged.
    if (/^(?:%VERSION%|\$\{version\})$/i.test(String(info.metadata.version || ''))) {
        if (version) info.metadata.version = version;
        else delete info.metadata.version;
    }

    const entry = {
        ...plugin,
        source: plugin.source ?? info.source,
        metadataRef: release.tag,
        requirements: null,
        info: plugin.info ? { ...plugin.info, metadata: info.metadata } : undefined
    };
    if (!entry.info) {
        const readme = await fetchPluginReadme(repo, {
            ...plugin, source: entry.source, metadata: info.metadata
        });
        entry.info = { ...readme, metadata: info.metadata };
        entry.readmePath = readme.readmePath;
        entry.images = resolveImages(entry.source, readme.images, readme.readmePath);
        entry.videos = resolveVideos(entry.source, readme.videos, readme.readmePath);
    }
    entry.tagline = entry.info.intro || '';
    entry.description = entry.info.intro || '';
    applyPluginInfo(entry, { metadata: info.metadata, source: entry.source });
    // A missing environment at the tag must not inherit a future HEAD environment.
    entry.side = sideFromEnvironment(info.metadata.environment) || 'other';
    return entry;
}
