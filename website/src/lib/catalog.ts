import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';
import { isCatalogPlugin } from './plugin-text';

import {
    DEFAULT_REPO,
    type CatalogItem,
    type Plugin,
    type Snapshot
} from './catalog-shared';

export * from './catalog-shared';

function websiteRoot(): string {
    const cwd = process.cwd();
    if (existsSync(join(cwd, 'data', 'catalog-index.json'))) return cwd;

    return fileURLToPath(new URL('../../', import.meta.url));
}

function emptySnapshot(): Snapshot {
    return {
        repo: DEFAULT_REPO,
        sources: [],
        items: [],
        stats: { plugins: 0, releases: 0, downloads: 0 },
        externals: { loader: null }
    };
}

let cachedSnapshot: Snapshot | undefined;
let catalogSnapshot: Snapshot | undefined;
const pluginCache = new Map<string, CatalogItem | undefined>();

function normalizeItem(item: CatalogItem): CatalogItem {
    const plugin: Plugin = item.plugin ?? { id: item.id, name: item.id };

    return {
        ...item,
        plugin: {
            ...plugin,
            id: plugin.id || item.id,
            images: Array.isArray(plugin.images) ? plugin.images : [],
            videos: Array.isArray(plugin.videos) ? plugin.videos : [],
            categories: Array.isArray(plugin.categories) ? plugin.categories : [],
            metadata: plugin.metadata ?? {}
        },
        releases: Array.isArray(item.releases) ? item.releases : [],
        latest: item.latest ?? null,
        jar: item.jar ?? null,
        downloads: item.downloads ?? 0,
        totalDownloads: item.totalDownloads ?? 0
    };
}

/**
 * Loads the compact catalog index used by the home page, sitemap and
 * aggregate counters.
 *
 * @returns validated catalog index
 */
export function getAllProjects(): Snapshot {
    if (cachedSnapshot) return cachedSnapshot;

    const path = join(websiteRoot(), 'data', 'catalog-index.json');

    if (!existsSync(path)) {
        console.warn('Catalog index not found. Run "npm run catalog" before building.');
        cachedSnapshot = emptySnapshot();
        return cachedSnapshot;
    }

    try {
        const parsed = JSON.parse(readFileSync(path, 'utf8')) as Partial<Snapshot>;
        const items = Array.isArray(parsed.items) ? parsed.items.map((entry) => {
            const item = normalizeItem(entry);
            // Older indexes omit README text; recover only the author's introduction from the detail file.
            if (item.plugin.readmeIntro === undefined && item.plugin.info?.intro === undefined) {
                item.plugin.readmeIntro = getPluginItem(item.id)?.plugin.info?.intro;
            }
            return item;
        }) : [];

        cachedSnapshot = {
            generatedAt: parsed.generatedAt,
            stale: parsed.stale,
            repo: parsed.repo ?? DEFAULT_REPO,
            sources: Array.isArray(parsed.sources) ? parsed.sources : [],
            items,
            stats: parsed.stats ?? {
                plugins: items.length,
                releases: items.reduce((total, item) => total + item.releases.length, 0),
                downloads: items.reduce((total, item) => total + item.totalDownloads, 0)
            },
            externals: parsed.externals ?? { loader: null }
        };
    } catch (error) {
        console.error('Could not read the catalog index', error);
        cachedSnapshot = emptySnapshot();
    }

    return cachedSnapshot;
}

/** Return the public catalog without development-only templates. */
export function getSnapshot(): Snapshot {
    if (catalogSnapshot) return catalogSnapshot;
    const snapshot = getAllProjects();
    const items = snapshot.items.filter(isCatalogPlugin);
    catalogSnapshot = {
        ...snapshot,
        items,
        stats: {
            plugins: items.length,
            releases: items.reduce((total, item) => total + item.releases.length, 0),
            downloads: items.reduce((total, item) => total + item.totalDownloads, 0)
        }
    };
    return catalogSnapshot;
}

/**
 * Loads the full detail file for one plugin.
 *
 * @param id plugin identifier
 * @returns full catalog item or undefined
 */
export function getPluginItem(id: string): CatalogItem | undefined {
    if (pluginCache.has(id)) return pluginCache.get(id);

    const path = join(websiteRoot(), 'data', 'plugins', `${encodeURIComponent(id)}.json`);
    let item: CatalogItem | undefined;

    if (existsSync(path)) {
        try {
            item = normalizeItem(JSON.parse(readFileSync(path, 'utf8')) as CatalogItem);
        } catch (error) {
            console.error(`Could not read the plugin file for ${id}`, error);
            item = undefined;
        }
    }

    pluginCache.set(id, item);
    return item;
}

/**
 * Returns a catalog item by identifier or plugin name from the index.
 *
 * @param id identifier from the URL
 * @returns catalog item or undefined
 */
export function getItem(id: string): CatalogItem | undefined {
    const wanted = normalizeKey(id);
    const items = getSnapshot().items;

    return items.find((item) => normalizeKey(item.id) === wanted)
        ?? items.find((item) => normalizeKey(item.plugin.name) === wanted);
}

function normalizeKey(value: string): string {
    return String(value ?? '').toLowerCase().replace(/[^a-z0-9]/g, '');
}
