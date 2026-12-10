/**
 * Builds the static catalog snapshot used by the Astro site.
 *
 * The script reads data/sources.json, optionally discovers repositories tagged
 * with the configured topic, downloads JARs to compute SHA-256 checksums, and
 * writes data/catalog.json. Astro reads the snapshot at build time, so visitors
 * never need to call the GitHub API directly.
 */

import { createHash } from 'node:crypto';
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { CATALOG_CACHE_DIR, installFetchCache, mapLimit } from './lib/cache.js';
import { loadSourceModel, mergeModels } from './lib/catalog-model.js';
import { AVRIX_REPO } from './lib/config.js';
import { fetchReleases, latestReleaseWithJar, versionOf } from './lib/github.js';
import { repoFromSlug } from './lib/sources.js';

const scriptDir = dirname(fileURLToPath(import.meta.url));
const websiteDir = resolve(scriptDir, '..');
const dataDir = join(websiteDir, 'data');
const sourcesPath = join(dataDir, 'sources.json');

// Read categories.txt from the checked-out plugin modules instead of GitHub
// when the catalog includes the current repository. External repositories are
// still fetched over HTTP.
process.env.AVRIX_LOCAL_REPO_ROOT = resolve(websiteDir, '..');
process.env.AVRIX_CURRENT_REPO = process.env.GITHUB_REPOSITORY || 'Brov3r/AvrixPlugins';

const token = process.env.GITHUB_TOKEN;
if (token) {
    const baseFetch = globalThis.fetch;
    globalThis.fetch = (input, init = {}) => {
        const url = typeof input === 'string' ? input : input.url;
        if (url.startsWith('https://api.github.com/')) {
            init = {
                ...init,
                headers: {
                    ...(init.headers || {}),
                    Authorization: `Bearer ${token}`
                }
            };
        }
        return baseFetch(input, init);
    };
}

installFetchCache(globalThis.fetch);

const registry = JSON.parse(await readFile(sourcesPath, 'utf8'));
const repositorySlugs = [...(registry.sources || [])];
const topic = registry.discoverTopic;
const DISCOVER_PAGE_SIZE = 100;
const DISCOVER_MAX_PAGES = 10;

async function discoverTopicRepositories(name) {
    if (!name) return [];

    const known = new Set((registry.sources || []).map((slug) => String(slug).toLowerCase()));
    const allowlist = Array.isArray(registry.discoverAllowlist)
        ? new Set(registry.discoverAllowlist.map((slug) => String(slug).toLowerCase()))
        : null;
    const discovered = [];

    try {
        for (let page = 1; page <= DISCOVER_MAX_PAGES; page += 1) {
            const response = await fetch(
                `https://api.github.com/search/repositories?q=topic:${encodeURIComponent(name)}&per_page=${DISCOVER_PAGE_SIZE}&page=${page}`,
                {
                    headers: {
                        Accept: 'application/vnd.github+json',
                        'X-GitHub-Api-Version': '2022-11-28'
                    }
                }
            );
            if (!response.ok) {
                console.warn(`Topic discovery failed with ${response.status}`);
                break;
            }

            const data = await response.json();
            const items = Array.isArray(data.items) ? data.items : [];

            for (const repo of items) {
                if (repo.archived || repo.disabled || repo.fork) continue;

                const fullName = String(repo.full_name ?? '');
                if (allowlist && !allowlist.has(fullName.toLowerCase())) continue;

                if (!known.has(fullName.toLowerCase())) {
                    console.log(`Discovered via topic "${name}" (review before relying on it): ${fullName}`);
                }

                discovered.push(fullName);
            }

            if (items.length < DISCOVER_PAGE_SIZE) break;
        }
    } catch (error) {
        console.warn('Topic discovery failed', error);
    }

    return discovered;
}

repositorySlugs.push(...await discoverTopicRepositories(topic));

const sources = [];
const seen = new Set();
for (const slug of repositorySlugs) {
    const repo = repoFromSlug(slug);
    if (!repo) continue;

    const key = `${repo.owner}/${repo.name}`.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    sources.push(repo);
}

if (!sources.length) {
    throw new Error('No catalog sources configured');
}

console.log(`Catalog sources: ${sources.map((repo) => `${repo.owner}/${repo.name}`).join(', ')}`);

const results = await Promise.allSettled(
    sources.map((repo) => loadSourceModel(repo, { force: true }))
);

const models = [];
results.forEach((result, index) => {
    if (result.status === 'fulfilled') {
        models.push(result.value);
        console.log(`  ${sources[index].owner}/${sources[index].name}: ${result.value.items.length} plugins`);
    } else {
        console.warn(`  ${sources[index].owner}/${sources[index].name} failed`, result.reason);
    }
});

if (!models.length) {
    throw new Error('All catalog sources failed to load');
}

const catalog = mergeModels(models);

const shaCachePath = join(CATALOG_CACHE_DIR, 'sha256.json');
const MAX_ASSET_BYTES = 50 * 1024 * 1024;
const SHA256_PATTERN = /^[0-9a-f]{64}$/i;
let shaCache = {};

try {
    shaCache = JSON.parse(await readFile(shaCachePath, 'utf8'));
} catch (error) {
    shaCache = {};
}

function shaKey(jar) {
    return `${jar.url}|${jar.size}`;
}

async function checksumFor(item) {
    const jar = item.jar;
    const digest = String(jar.digest ?? '').replace(/^sha256:/i, '');

    if (SHA256_PATTERN.test(digest)) return digest.toLowerCase();

    const cached = shaCache[shaKey(jar)];
    if (SHA256_PATTERN.test(cached ?? '')) return cached.toLowerCase();

    if (jar.size > MAX_ASSET_BYTES) {
        console.warn(`Skipping SHA-256 for ${jar.name}: asset is larger than ${MAX_ASSET_BYTES} bytes`);
        return null;
    }

    const sumsAsset = item.latest.assets.find((asset) => asset.name.toLowerCase() === 'sha256sums.txt');

    if (sumsAsset) {
        try {
            const response = await fetch(sumsAsset.url);
            if (response.ok) {
                const text = await response.text();
                const line = text
                    .split(/\r?\n/)
                    .map((entry) => entry.trim())
                    .find((entry) => entry.endsWith(jar.name));
                const hash = line ? line.split(/\s+/)[0] : '';

                if (/^[0-9a-f]{64}$/i.test(hash)) return hash.toLowerCase();
            }
        } catch (error) {
            console.warn(`Could not read SHA256SUMS for ${jar.name}`, error);
        }
    }

    const response = await fetch(jar.url);
    if (!response.ok) {
        throw new Error(`JAR download failed with ${response.status}`);
    }

    const buffer = Buffer.from(await response.arrayBuffer());
    return createHash('sha256').update(buffer).digest('hex');
}

await mapLimit(catalog.items.filter((item) => item.latest && item.jar), 4, async (item) => {
    try {
        const sha256 = await checksumFor(item);

        if (sha256) {
            item.jar.sha256 = sha256;
            shaCache[shaKey(item.jar)] = sha256;
        }
    } catch (error) {
        console.warn(`Could not compute SHA-256 for ${item.jar.name}`, error);
    }
});

try {
    await mkdir(CATALOG_CACHE_DIR, { recursive: true });
    await writeFile(shaCachePath, `${JSON.stringify(shaCache, null, 2)}\n`, 'utf8');
} catch (error) {
    console.warn('Could not write the SHA-256 cache', error);
}

const externalRelease = async (repo) => {
    try {
        const list = await fetchReleases(repo, { force: true });
        const latest = latestReleaseWithJar(list);
        return latest ? { version: versionOf(latest.release), url: latest.jar.url } : null;
    } catch (error) {
        console.warn(`Could not resolve the latest release for ${repo.owner}/${repo.name}`, error);
        return null;
    }
};

const loader = await externalRelease(AVRIX_REPO);

const deployRepo = repoFromSlug(process.env.GITHUB_REPOSITORY || '') || sources[0];
const isJarAsset = (asset) => /\.jar$/i.test(asset.name) && !/-(sources|javadoc)\.jar$/i.test(asset.name);

const snapshotItems = catalog.items.map((item) => {
    const plugin = item.plugin || {};

    // Keep only safe absolute icon URLs in the published snapshot.
    if (plugin.icon && !/^https?:\/\//i.test(plugin.icon)) {
        delete plugin.icon;
    }

    if (plugin.info) {
        plugin.info = {
            intro: plugin.info.intro || '',
            sections: Array.isArray(plugin.info.sections) ? plugin.info.sections : []
        };
    }

    item.releases = (item.releases || []).map((release) => {
        const isLatest = release.tag === item.latest?.tag;

        return {
            tag: release.tag,
            name: release.name,
            body: isLatest ? release.body : '',
            publishedAt: release.publishedAt,
            prerelease: release.prerelease,
            htmlUrl: release.htmlUrl,
            assets: (release.assets || []).filter(isJarAsset)
        };
    });

    return item;
});

const indexItems = snapshotItems.map((item) => ({
    id: item.id,
    plugin: {
        id: item.plugin.id,
        name: item.plugin.name,
        side: item.plugin.side,
        glyph: item.plugin.glyph,
        color: item.plugin.color,
        tagline: item.plugin.tagline,
        description: item.plugin.description,
        categories: item.plugin.categories,
        icon: item.plugin.icon,
        repo: item.plugin.repo,
        metadata: {
            authors: item.plugin.metadata?.authors,
            license: item.plugin.metadata?.license,
            dependencies: item.plugin.metadata?.dependencies,
            environment: item.plugin.metadata?.environment
        }
    },
    releases: item.releases.map((release) => ({
        tag: release.tag,
        name: release.name,
        body: '',
        publishedAt: release.publishedAt,
        prerelease: release.prerelease,
        htmlUrl: release.htmlUrl,
        assets: []
    })),
    latest: item.latest
        ? {
            ...item.latest,
            body: '',
            assets: item.latest.assets.filter(isJarAsset)
        }
        : null,
    jar: item.jar,
    downloads: item.downloads,
    totalDownloads: item.totalDownloads
}));

const index = {
    generatedAt: new Date().toISOString(),
    repo: deployRepo,
    sources: sources.map((repo) => `${repo.owner}/${repo.name}`),
    items: indexItems,
    stats: catalog.stats,
    externals: { loader }
};

const pluginsDir = join(dataDir, 'plugins');
const publicDataDir = join(websiteDir, 'public', 'data');

await mkdir(dataDir, { recursive: true });
await rm(pluginsDir, { recursive: true, force: true });
await mkdir(pluginsDir, { recursive: true });

for (const item of snapshotItems) {
    await writeFile(
        join(pluginsDir, `${encodeURIComponent(item.id)}.json`),
        `${JSON.stringify(item, null, 2)}\n`,
        'utf8'
    );
}

await writeFile(join(dataDir, 'catalog-index.json'), `${JSON.stringify(index, null, 2)}\n`, 'utf8');
await rm(join(dataDir, 'catalog.json'), { force: true });

await mkdir(publicDataDir, { recursive: true });
await writeFile(join(publicDataDir, 'catalog-index.json'), `${JSON.stringify(index)}\n`, 'utf8');

console.log(`Index written: ${catalog.items.length} plugins, ${catalog.stats.releases} releases`);
console.log(`Detail files: ${join(dataDir, 'plugins')}`);
console.log(`Loader: ${loader?.version ?? 'unavailable'}`);
