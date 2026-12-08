/**
 * Loads plugin metadata and README documentation.
 *
 * The site has no build step, so descriptions and dependency constraints are
 * read from the repository at runtime. README parsing lives in readme.js.
 */

import { rawUrl } from './config.js';
import { parseReadme } from './readme.js';
import { colorForKey } from './util.js';

function unquote(value) {
    const text = String(value ?? '').trim();
    const quoted = /^(['"])([\s\S]*)\1$/.exec(text);
    return quoted ? quoted[2] : text;
}

/**
 * Parses the top-level fields and dependencies of an Avrix metadata.yml.
 *
 * Only the small schema-2 subset needed by the site is supported; lists such
 * as mixins and entrypoints are intentionally ignored.
 *
 * @param {string} text raw metadata.yml contents
 * @returns {{[key: string]: unknown, dependencies: {[key: string]: string}}} parsed metadata
 */
export function parseMetadata(text) {
    const metadata = { dependencies: {} };
    let section = '';

    for (const rawLine of String(text ?? '').replace(/^\uFEFF/, '').split(/\r?\n/)) {
        const line = rawLine.replace(/\t/g, '    ');
        const trimmed = line.trim();
        if (!trimmed || trimmed.startsWith('#')) continue;

        const topLevel = /^([A-Za-z0-9_-]+):\s*(.*)$/.exec(line);
        if (topLevel) {
            section = topLevel[1];
            const value = unquote(topLevel[2]);

            if (value) {
                if (section === 'authors' && value.startsWith('[')) {
                    metadata.authors = value
                        .replace(/^\[|\]$/g, '')
                        .split(',')
                        .map(unquote)
                        .filter(Boolean);
                } else {
                    metadata[section] = value;
                }
            } else if (section === 'authors') {
                metadata.authors = [];
            }
            continue;
        }

        const listItem = /^\s*-\s+(.*)$/.exec(line);
        if (listItem) {
            const value = unquote(listItem[1]);
            if (value && section) {
                if (!Array.isArray(metadata[section])) metadata[section] = [];
                metadata[section].push(value);
            }
            continue;
        }

        const nested = /^\s+([A-Za-z0-9_-]+):\s*(.*)$/.exec(line);
        if (nested && section === 'dependencies') {
            const value = unquote(nested[2]);
            if (value) metadata.dependencies[nested[1]] = value;
        }
    }

    return metadata;
}

async function fetchText(url) {
    try {
        const response = await fetch(url, { cache: 'default' });
        if (!response.ok) return '';
        return await response.text();
    } catch (error) {
        return '';
    }
}

function metadataPathFor(plugin) {
    const base = plugin.source ? `${plugin.source}/` : '';
    return plugin.metadataPath || `${base}src/main/resources/metadata.yml`;
}

function readmePathFor(plugin) {
    const base = plugin.source ? `${plugin.source}/` : '';
    return plugin.readmePath || `${base}README.md`;
}

/**
 * Maps the metadata environment field to a catalog side.
 *
 * @param {string} value metadata environment value
 * @returns {string} client, server, both or an empty string
 */
export function sideFromEnvironment(value) {
    const environment = String(value ?? '').toLowerCase();
    if (environment === '*' || environment === 'both') return 'both';
    return environment === 'client' || environment === 'server' ? environment : '';
}

/**
 * Converts README image paths to repository-relative paths.
 *
 * @param {string} source plugin module path
 * @param {Array<string>} images image paths from the README
 * @returns {Array<string>} repository-relative image paths
 */
export function resolveImages(source, images) {
    const base = source ? `${source}/` : '';

    return (Array.isArray(images) ? images : [])
        .map((image) => String(image ?? '').trim().replace(/^\.\//, ''))
        .filter((image) => image && !image.startsWith('..') && !/^[a-z]+:/i.test(image))
        .map((image) => (image.startsWith('/') ? image.slice(1) : `${base}${image}`));
}

/**
 * Applies metadata and README data to a catalog plugin object.
 *
 * @param {object} plugin plugin object to update
 * @param {object|null} info result of fetchPluginInfo
 */
export function applyPluginInfo(plugin, info) {
    if (!plugin || !info) return;

    const metadata = info.metadata || {};
    if (metadata.name) plugin.name = metadata.name;

    plugin.side = sideFromEnvironment(metadata.environment) || plugin.side || 'other';
    plugin.glyph = String(plugin.name || '?').charAt(0).toUpperCase();
    plugin.color = colorForKey(plugin.id);

    if (info.images?.length) {
        plugin.images = resolveImages(info.source || plugin.source, info.images);
    }
}

/**
 * Finds the module path for a plugin identifier using the repository
 * conventions (client, server or root module).
 *
 * @param {{owner: string, name: string}} repo repository to inspect
 * @param {string} id plugin identifier
 * @returns {Promise<string|null>} module path or null
 */
export async function findPluginSource(repo, id) {
    const key = String(id ?? '').trim();
    if (!key) return null;

    const candidates = ['', `avrix-client/${key}`, `avrix-server/${key}`, key];
    for (const source of candidates) {
        const text = await fetchText(rawUrl(repo, metadataPathFor({ source })));
        if (text) return source;
    }

    return null;
}

/**
 * Fetches metadata and parsed README sections for a plugin module.
 *
 * @param {{owner: string, name: string}} repo repository that hosts the plugin
 * @param {object} plugin plugin entry; the source path is resolved when absent
 * @returns {Promise<{source: string, metadata: object|null, intro: string, sections: Array<object>, images: Array<string>}|null>}
 *     parsed documentation or null for plugins without a source
 */
export async function fetchPluginInfo(repo, plugin) {
    if (!plugin) return null;

    if (plugin.source == null) {
        plugin.source = await findPluginSource(repo, plugin.id || plugin.name);
    }
    if (plugin.source == null) return null;

    const [metadataText, readmeText] = await Promise.all([
        fetchText(rawUrl(repo, metadataPathFor(plugin))),
        fetchText(rawUrl(repo, readmePathFor(plugin)))
    ]);

    return {
        source: plugin.source,
        metadata: metadataText ? parseMetadata(metadataText) : null,
        ...parseReadme(readmeText)
    };
}
