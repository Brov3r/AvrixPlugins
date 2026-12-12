/**
 * Loads plugin metadata and README documentation.
 *
 * Release metadata is read at its tag, while unreleased modules use HEAD.
 * README parsing lives in readme.js.
 */

import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

import { rawUrl } from './config.js';
import { parseReadme } from './readme.js';
import { colorForKey, norm } from './util.js';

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
 * @param {string} ref repository revision
 * @returns {string} raw icon URL or an empty string
 */
export function resolveIcon(repo, source, paths = [], ref = 'HEAD') {
    const base = source ? `${source}/` : '';
    const files = new Map();

    for (const path of paths) {
        if (!IMAGE_FILE.test(path)) continue;
        const key = path.toLowerCase();
        if (!files.has(key)) files.set(key, path);
    }

    for (const name of ICON_CANDIDATES) {
        const match = files.get(`${base}${name}`.toLowerCase());
        if (match) return rawUrl(repo, match, ref);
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
            } else if (section === 'readmePath') {
                metadata.readmePath = '';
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

function repositoryPath(path, base = '') {
    if (typeof path !== 'string' || typeof base !== 'string') return null;
    const value = path.trim();
    if (!value || /[\\:\u0000-\u001f\u007f]/.test(value) || value.startsWith('/')) return null;
    if (/[\\:\u0000-\u001f\u007f]/.test(base) || base.startsWith('/')) return null;

    const parts = [];
    for (const part of `${base ? `${base}/` : ''}${value}`.split('/')) {
        if (!part || part === '.') continue;
        if (part === '..') {
            if (!parts.length) return null;
            parts.pop();
        } else {
            parts.push(part);
        }
    }
    return parts.length ? parts.join('/') : null;
}

function readmePathFor(plugin) {
    // Explicit catalog paths have always been relative to the repository root.
    if (plugin.readmePath !== undefined) return repositoryPath(plugin.readmePath);
    const source = plugin.source ?? '';
    if (plugin.metadata?.readmePath !== undefined) {
        return repositoryPath(plugin.metadata.readmePath, source);
    }
    return repositoryPath('README.md', source);
}

function mediaPath(source, value, readmePath) {
    const path = String(value ?? '').trim();
    if (!path || path.startsWith('//')) return null;
    const base = typeof readmePath === 'string'
        ? readmePath.split('/').slice(0, -1).join('/')
        : source || '';
    return path.startsWith('/')
        ? repositoryPath(path.slice(1))
        : repositoryPath(path, base);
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

async function fetchCategories(repo, plugin, ref) {
    const localRoot = process.env.AVRIX_LOCAL_REPO_ROOT;
    const currentRepo = process.env.AVRIX_CURRENT_REPO;

    if (ref === 'HEAD' && localRoot && currentRepo && repositoryKey(repo) === currentRepo.toLowerCase()) {
        const path = join(localRoot, plugin.source || '', 'categories.txt');
        if (existsSync(path)) return readFileSync(path, 'utf8');
    }

    return fetchText(rawUrl(repo, categoriesPathFor(plugin), ref));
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
 * @param {string|null} [readmePath] resolved README path, relative to the repository root
 * @returns {Array<string>} repository-relative image paths
 */
export function resolveImages(source, images, readmePath) {
    return (Array.isArray(images) ? images : [])
        .map((image) => mediaPath(source, image, readmePath))
        .filter(Boolean);
}

/**
 * Converts README and metadata video paths to repository-relative paths or
 * keeps absolute HTTP(S) URLs.
 *
 * @param {string} source plugin module path
 * @param {Array<string>} videos video paths from the README
 * @param {string|null} [readmePath] resolved README path, relative to the repository root
 * @returns {Array<string>} repository-relative paths and absolute URLs
 */
export function resolveVideos(source, videos, readmePath) {
    return (Array.isArray(videos) ? videos : [])
        .map((video) => String(video ?? '').trim())
        .filter((video) => /\.(mp4|webm|ogg|mov|m4v)(\?.*)?$/i.test(video))
        .map((video) => {
            if (/^https?:\/\//i.test(video)) return video;
            return mediaPath(source, video, readmePath);
        })
        .filter(Boolean);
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
    if (info.readmePath !== undefined) plugin.readmePath = info.readmePath;

    plugin.side = sideFromEnvironment(metadata.environment)
        || (/^avrix-both\//.test(String(info.source || plugin.source || '')) ? 'both' : '')
        || plugin.side
        || 'other';
    plugin.glyph = String(plugin.name || '?').charAt(0).toUpperCase();
    plugin.color = colorForKey(plugin.id);

    if (info.images?.length) {
        plugin.images = resolveImages(info.source ?? plugin.source, info.images, info.readmePath);
    }
    if (info.videos?.length) {
        plugin.videos = resolveVideos(info.source ?? plugin.source, info.videos, info.readmePath);
    }
    if (info.categories?.length) {
        plugin.categories = info.categories;
    }
}

/**
 * Removes unverified compatibility without discarding descriptive catalog data.
 *
 * @param {object} plugin plugin whose release metadata could not be verified
 * @returns {object} copy with explicitly unknown release compatibility
 */
export function withoutReleaseMetadata(plugin) {
    return {
        ...plugin,
        side: 'other',
        metadata: null,
        metadataRef: null,
        requirements: null,
        info: plugin.info ? { ...plugin.info, metadata: null } : undefined
    };
}

/**
 * Finds the module path for a plugin identifier using the repository
 * conventions (client, server, both or root module).
 *
 * @param {{owner: string, name: string}} repo repository to inspect
 * @param {string} id plugin identifier
 * @param {{ref?: string}} options repository revision
 * @returns {Promise<string|null>} module path or null
 */
export async function findPluginSource(repo, id, { ref = 'HEAD' } = {}) {
    const key = String(id ?? '').trim();
    if (!key) return null;

    const candidates = ['', `avrix-client/${key}`, `avrix-server/${key}`, `avrix-both/${key}`, key];
    for (const source of candidates) {
        const text = await fetchText(rawUrl(repo, metadataPathFor({ source }), ref));
        if (text && norm(parseMetadata(text).id) === norm(key)) return source;
    }

    return null;
}

/**
 * Fetches a module's metadata at a specific revision without loading its README.
 *
 * @param {{owner: string, name: string}} repo repository that hosts the plugin
 * @param {object} plugin plugin identity and optional source path
 * @param {{ref?: string}} options repository revision
 * @returns {Promise<{source: string, metadata: object|null}|null>} metadata and resolved module path
 */
export async function fetchPluginMetadata(repo, plugin, { ref = 'HEAD' } = {}) {
    const source = plugin.source ?? await findPluginSource(repo, plugin.id || plugin.name, { ref });
    if (source == null) return null;
    const text = await fetchText(rawUrl(repo, metadataPathFor({ ...plugin, source }), ref));
    return { source, metadata: text ? parseMetadata(text) : null };
}

/**
 * Reads only the author's configured README, without locale-specific fallbacks.
 * Explicit plugin paths are repository-relative; metadata paths are module-relative.
 * Invalid paths produce empty documentation without requesting another file.
 *
 * @param {{owner: string, name: string}} repo repository that hosts the README
 * @param {object} plugin plugin source, optional repository-relative readmePath and metadata
 * @param {{ref?: string}} options repository revision
 * @returns {Promise<object>} original README introduction, sections, media and resolved readmePath
 */
export async function fetchPluginReadme(repo, plugin, { ref = 'HEAD' } = {}) {
    const readmePath = readmePathFor(plugin);
    const markdown = readmePath ? await fetchText(rawUrl(repo, readmePath, ref)) : '';
    return { ...parseReadme(markdown), readmePath };
}

/**
 * Fetches metadata and parsed README sections for a plugin module.
 *
 * @param {{owner: string, name: string}} repo repository that hosts the plugin
 * @param {object} plugin plugin entry; the source path is resolved when absent
 * @param {Array<string>} paths repository blob paths used for icon detection
 * @param {{ref?: string}} options repository revision
 * @returns {Promise<{source: string, metadata: object|null, icon: string, readmePath: string|null, intro: string, sections: Array<object>, images: Array<string>, videos: Array<string>, categories: Array<string>}|null>}
 *     parsed documentation or null for plugins without a source
 */
export async function fetchPluginInfo(repo, plugin, paths = [], { ref = 'HEAD' } = {}) {
    if (!plugin) return null;

    if (plugin.source == null) {
        plugin.source = await findPluginSource(repo, plugin.id || plugin.name, { ref });
    }
    if (plugin.source == null) return null;

    const metadataText = await fetchText(rawUrl(repo, metadataPathFor(plugin), ref));
    const metadata = metadataText ? parseMetadata(metadataText) : null;
    const [readme, categoriesText] = await Promise.all([
        fetchPluginReadme(repo, { ...plugin, metadata }, { ref }),
        fetchCategories(repo, plugin, ref)
    ]);

    return {
        source: plugin.source,
        metadata,
        icon: resolveIcon(repo, plugin.source, paths, ref),
        ...readme,
        categories: parseCategories(categoriesText)
    };
}
