/**
 * Loads plugin metadata and README documentation.
 *
 * The site has no build step, so descriptions and dependency constraints are
 * read from the repository at runtime. README parsing lives in readme.js.
 */

import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

import { rawUrl } from './config.js';
import { parseReadme } from './readme.js';
import { colorForKey } from './util.js';

const ICON_CANDIDATES = [
    'src/main/resources/icon.png',
    'src/main/resources/icon.svg',
    'src/main/resources/icon.jpg',
    'src/main/resources/icon.jpeg',
    'src/main/resources/icon.webp',
    'assets/icon.png',
    'assets/icon.svg',
    'assets/icon.jpg',
    'assets/icon.jpeg',
    'assets/icon.webp',
    'icon.png',
    'icon.svg',
    'icon.jpg',
    'icon.jpeg',
    'icon.webp'
];

const IMAGE_FILE = /\.(?:png|jpe?g|webp|svg)$/i;

/**
 * Resolves a plugin icon path from an already fetched repository tree.
 *
 * Looks inside the module directory only and returns a raw GitHub URL for the
 * first conventional image. No network request is made.
 *
 * @param {{owner: string, name: string}} repo repository that hosts the plugin
 * @param {string} source plugin module path, empty for the repository root
 * @param {Array<string>} paths repository blob paths
 * @returns {string} raw icon URL or an empty string
 */
export function resolveIcon(repo, source, paths = []) {
    const base = source ? `${source}/` : '';
    const files = new Map();

    for (const path of paths) {
        if (!IMAGE_FILE.test(path)) continue;
        const key = path.toLowerCase();
        if (!files.has(key)) files.set(key, path);
    }

    for (const name of ICON_CANDIDATES) {
        const match = files.get(`${base}${name}`.toLowerCase());
        if (match) return rawUrl(repo, match);
    }

    return '';
}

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

function categoriesPathFor(plugin) {
    const base = plugin.source ? `${plugin.source}/` : '';
    return plugin.categoriesPath || `${base}categories.txt`;
}

/**
 * Parses a categories.txt file.
 *
 * Categories can be separated by new lines or commas. Empty lines and lines
 * starting with # are ignored.
 *
 * @param {string} text raw file contents
 * @returns {Array<string>} normalized category keys
 */
export function parseCategories(text) {
    return [...new Set(
        String(text ?? '')
            .split(/[\r\n,]+/)
            .map((line) => line.trim().toLowerCase())
            .filter((line) => line && !line.startsWith('#'))
    )];
}

function repositoryKey(repo) {
    return `${repo.owner}/${repo.name}`.toLowerCase();
}

async function fetchCategories(repo, plugin) {
    const localRoot = process.env.AVRIX_LOCAL_REPO_ROOT;
    const currentRepo = process.env.AVRIX_CURRENT_REPO;

    if (localRoot && currentRepo && repositoryKey(repo) === currentRepo.toLowerCase()) {
        const path = join(localRoot, plugin.source || '', 'categories.txt');
        if (existsSync(path)) return readFileSync(path, 'utf8');
    }

    return fetchText(rawUrl(repo, categoriesPathFor(plugin)));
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
 * Converts README and metadata video paths to repository-relative paths or
 * keeps absolute HTTP(S) URLs.
 *
 * @param {string} source plugin module path
 * @param {Array<string>} videos video paths from the README
 * @returns {Array<string>} repository-relative paths and absolute URLs
 */
export function resolveVideos(source, videos) {
    const base = source ? `${source}/` : '';

    return (Array.isArray(videos) ? videos : [])
        .map((video) => String(video ?? '').trim().replace(/^\.\//, ''))
        .filter((video) => video && !video.startsWith('..'))
        .filter((video) => /\.(mp4|webm|ogg|mov|m4v)(\?.*)?$/i.test(video))
        .filter((video) => !/^[a-z][a-z0-9+.-]*:/i.test(video) || /^https?:\/\//i.test(video))
        .map((video) => {
            if (/^https?:\/\//i.test(video)) return video;
            return video.startsWith('/') ? video.slice(1) : `${base}${video}`;
        });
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
    if (Object.keys(metadata).length) plugin.metadata = metadata;
    if (metadata.name) plugin.name = metadata.name;
    if (info.icon) plugin.icon = info.icon;

    plugin.side = sideFromEnvironment(metadata.environment)
        || (/^avrix-both\//.test(String(info.source || plugin.source || '')) ? 'both' : '')
        || plugin.side
        || 'other';
    plugin.glyph = String(plugin.name || '?').charAt(0).toUpperCase();
    plugin.color = colorForKey(plugin.id);

    if (info.images?.length) {
        plugin.images = resolveImages(info.source || plugin.source, info.images);
    }
    if (info.videos?.length) {
        plugin.videos = resolveVideos(info.source || plugin.source, info.videos);
    }
    if (info.categories?.length) {
        plugin.categories = info.categories;
    }
}

/**
 * Finds the module path for a plugin identifier using the repository
 * conventions (client, server, both or root module).
 *
 * @param {{owner: string, name: string}} repo repository to inspect
 * @param {string} id plugin identifier
 * @returns {Promise<string|null>} module path or null
 */
export async function findPluginSource(repo, id) {
    const key = String(id ?? '').trim();
    if (!key) return null;

    const candidates = ['', `avrix-client/${key}`, `avrix-server/${key}`, `avrix-both/${key}`, key];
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
 * @param {Array<string>} paths repository blob paths used for icon detection
 * @returns {Promise<{source: string, metadata: object|null, icon: string, intro: string, sections: Array<object>, images: Array<string>, videos: Array<string>, categories: Array<string>}|null>}
 *     parsed documentation or null for plugins without a source
 */
export async function fetchPluginInfo(repo, plugin, paths = []) {
    if (!plugin) return null;

    if (plugin.source == null) {
        plugin.source = await findPluginSource(repo, plugin.id || plugin.name);
    }
    if (plugin.source == null) return null;

    const [metadataText, readmeText, categoriesText] = await Promise.all([
        fetchText(rawUrl(repo, metadataPathFor(plugin))),
        fetchText(rawUrl(repo, readmePathFor(plugin))),
        fetchCategories(repo, plugin)
    ]);

    const metadata = metadataText ? parseMetadata(metadataText) : null;

    return {
        source: plugin.source,
        metadata,
        icon: resolveIcon(repo, plugin.source, paths),
        ...parseReadme(readmeText),
        categories: parseCategories(categoriesText)
    };
}
