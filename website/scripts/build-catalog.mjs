/**
 * Builds the static catalog snapshot used by the Astro site.
 *
 * The script reads data/sources.json, optionally discovers repositories tagged
 * with the configured topic, downloads JARs to compute SHA-256 checksums, and
 * writes catalog indexes and per-plugin detail files. Astro reads them at build time, so visitors
 * never need to call the GitHub API directly.
 */

import { createHash } from 'node:crypto';
import { mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import {
    CATALOG_CACHE_DIR, CATALOG_SOURCE_CONCURRENCY, hasStaleCatalogData, installFetchCache,
    isStaleResponse, mapLimit, mapSettledLimit, markCatalogStale
} from './lib/cache.js';
import { loadSourceModel, mergeModels } from './lib/catalog-model.js';
import { AVRIX_REPO } from './lib/config.js';
import {
    fetchReleases, isJarAsset, isReleaseAsset, latestReleaseWithJar, topicDiscoveryIncomplete, versionOf
} from './lib/github.js';
import { readPreviousSnapshot, recoverSourceModels, verifyCatalogFiles } from './lib/snapshot.js';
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
        const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
        if (url.startsWith('https://api.github.com/')) {
            const headers = new Headers(init.headers || input?.headers);
            headers.set('Authorization', `Bearer ${token}`);
            init = {
                ...init,
                headers
            };
        }
        return baseFetch(input, init);
    };
}

installFetchCache(globalThis.fetch);

const previous = await readPreviousSnapshot(dataDir);
const registry = JSON.parse(await readFile(sourcesPath, 'utf8'));
const repositorySlugs = [...(registry.sources || [])];
const topic = registry.discoverTopic;
const DISCOVER_PAGE_SIZE = 100;
const DISCOVER_MAX_PAGES = 10;
let discoveryIncomplete = false;
const excludedDiscoveries = new Set();

async function discoverTopicRepositories(name) {
    if (!name) return [];

    const known = new Set((registry.sources || []).map((slug) => String(slug).toLowerCase()));
    const allowlist = Array.isArray(registry.discoverAllowlist)
        ? new Set(registry.discoverAllowlist.map((slug) => String(slug).toLowerCase()))
        : null;
    const discovered = [];
    const observed = new Set();
    let expectedTotal = null;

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
                discoveryIncomplete = true;
                break;
            }

            const data = await response.json();
            if (!Array.isArray(data.items)) throw new Error('Unexpected topic discovery payload');
            const items = data.items;
            if (Number.isSafeInteger(data.total_count) && data.total_count >= 0) {
                if (expectedTotal !== null && expectedTotal !== data.total_count) discoveryIncomplete = true;
                expectedTotal = data.total_count;
            }
            if (isStaleResponse(response) || topicDiscoveryIncomplete(data, {
                page, pageSize: DISCOVER_PAGE_SIZE, maxPages: DISCOVER_MAX_PAGES
            })) discoveryIncomplete = true;

            for (const repo of items) {
                const fullName = String(repo.full_name ?? '');
                if (!repoFromSlug(fullName)) throw new Error('Topic discovery returned an invalid repository name');
                const key = fullName.toLowerCase();
                if (observed.has(key)) discoveryIncomplete = true;
                observed.add(key);
                if (repo.archived || repo.disabled || repo.fork) {
                    if (!isStaleResponse(response)) excludedDiscoveries.add(fullName.toLowerCase());
                    continue;
                }
                if (allowlist && !allowlist.has(fullName.toLowerCase())) continue;

                if (!known.has(fullName.toLowerCase())) {
                    console.log(`Discovered via topic "${name}" (review before relying on it): ${fullName}`);
                }

                discovered.push(fullName);
            }

            if (items.length < DISCOVER_PAGE_SIZE) break;
        }
    } catch (error) {
        discoveryIncomplete = true;
        console.warn('Topic discovery failed', error);
    }

    if (expectedTotal !== null && observed.size < expectedTotal) discoveryIncomplete = true;
    return discovered;
}

repositorySlugs.push(...await discoverTopicRepositories(topic));
if (topic && discoveryIncomplete) {
    markCatalogStale();
    const allowlist = Array.isArray(registry.discoverAllowlist)
        ? new Set(registry.discoverAllowlist.map((slug) => String(slug).toLowerCase()))
        : null;
    const retained = (previous?.sources || []).filter((slug) => (
        (!allowlist || allowlist.has(String(slug).toLowerCase()))
        && !excludedDiscoveries.has(String(slug).toLowerCase())
    ));
    repositorySlugs.push(...retained);
    console.warn(`Topic discovery is incomplete; retaining ${retained.length} previously indexed sources permitted by the current allowlist.`);
}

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

const results = await mapSettledLimit(
    sources, CATALOG_SOURCE_CONCURRENCY, (repo) => loadSourceModel(repo, { force: true })
);

const models = recoverSourceModels(sources, results, previous);

if (!models.length) {
    throw new Error('All catalog sources failed to load');
}

const catalog = mergeModels(models);
if (!catalog.items.length) {
    throw new Error('Refusing to publish an empty catalog; the previous snapshot has not been changed');
}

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
    return `${jar.url}|${jar.size}|${jar.updatedAt || ''}`;
}

async function readLimitedBody(response, limit) {
    const declared = Number(response.headers.get('content-length') || 0);
    if (declared > limit) {
        await response.body?.cancel();
        throw new Error(`Asset exceeds the ${limit}-byte download limit`);
    }
    const chunks = [];
    let size = 0;
    for await (const chunk of response.body) {
        size += chunk.length;
        if (size > limit) throw new Error(`Asset exceeds the ${limit}-byte download limit`);
        chunks.push(chunk);
    }
    return Buffer.concat(chunks);
}

async function checksumFor(item) {
    const jar = item.jar;
    const release = { ...item.latest, repo: item.plugin.repo };
    if (!isJarAsset(jar) || !isReleaseAsset(release, jar)
        || !(release.assets || []).some((asset) => asset.name === jar.name && asset.url === jar.url)) {
        throw new Error('JAR URL does not match its catalog source, release tag and filename');
    }
    const digest = String(jar.digest ?? '').replace(/^sha256:/i, '');

    if (SHA256_PATTERN.test(digest)) return digest.toLowerCase();

    const cached = shaCache[shaKey(jar)];
    if (SHA256_PATTERN.test(cached ?? '')) return cached.toLowerCase();

    if (jar.size > MAX_ASSET_BYTES) {
        console.warn(`Skipping SHA-256 for ${jar.name}: asset is larger than ${MAX_ASSET_BYTES} bytes`);
        return null;
    }

    const sumsAsset = item.latest.assets.find((asset) => (
        asset.name.toLowerCase() === 'sha256sums.txt' && isReleaseAsset(release, asset)
    ));

    if (sumsAsset) {
        try {
            const response = await fetch(sumsAsset.url);
            if (response.ok) {
                const text = (await readLimitedBody(response, 1024 * 1024)).toString('utf8');
                const matches = text.split(/\r?\n/)
                    .map((line) => /^([0-9a-f]{64})[ \t]+\*?(.+)$/i.exec(line.trim()))
                    .filter((match) => match?.[2] === jar.name);
                if (matches.length === 1) return matches[0][1].toLowerCase();
            }
        } catch (error) {
            console.warn(`Could not read SHA256SUMS for ${jar.name}`, error);
        }
    }

    const response = await fetch(jar.url);
    if (!response.ok) {
        throw new Error(`JAR download failed with ${response.status}`);
    }

    const buffer = await readLimitedBody(response, MAX_ASSET_BYTES);
    if (jar.size > 0 && buffer.length !== jar.size) {
        throw new Error(`JAR size mismatch: expected ${jar.size}, received ${buffer.length}`);
    }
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
        markCatalogStale();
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
        // The loader repository can also contain other JARs; never infer its filename.
        const loaderReleases = list.map((release) => ({
            ...release,
            assets: release.assets.filter((asset) => (
                asset.name === `Avrix-Loader-${versionOf(release)}.jar`
                && isReleaseAsset(release, asset)
            ))
        }));
        const latest = latestReleaseWithJar(loaderReleases);
        if (!latest) throw new Error('No release with a verified Avrix-Loader JAR');
        return {
            version: versionOf(latest.release),
            name: latest.jar.name,
            url: latest.jar.url,
            publishedAt: latest.release.publishedAt
        };
    } catch (error) {
        markCatalogStale();
        console.warn(`Could not resolve the latest release for ${repo.owner}/${repo.name}`, error);
        const cached = previous?.externals?.loader;
        if (cached?.version && cached.url) {
            const name = `Avrix-Loader-${cached.version}.jar`;
            try {
                const path = decodeURIComponent(new URL(cached.url).pathname);
                const prefix = `/${repo.owner}/${repo.name}/releases/download/`;
                const tag = path.slice(prefix.length, -(name.length + 1));
                const release = { repo, tag };
                if (versionOf(release) === cached.version && isReleaseAsset(release, { name, url: cached.url })) {
                    console.warn('Keeping the previously verified loader download.');
                    return { ...cached, name };
                }
            } catch (urlError) {
                console.warn('Previous loader URL is invalid; ignoring it', urlError.message);
            }
        }
        return null;
    }
};

const loader = await externalRelease(AVRIX_REPO);

const deployRepo = repoFromSlug(process.env.GITHUB_REPOSITORY || '') || sources[0];

const snapshotItems = catalog.items.map((item) => {
    const plugin = item.plugin || {};
    plugin.tagline = plugin.info?.intro || '';
    plugin.description = plugin.info?.intro || '';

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
        return {
            tag: release.tag,
            name: release.name,
            body: release.body || '',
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
        readmeIntro: item.plugin.info?.intro || '',
        categories: item.plugin.categories,
        icon: item.plugin.icon,
        repo: item.plugin.repo,
        metadataRef: item.plugin.metadataRef,
        metadata: {
            id: item.plugin.metadata?.id,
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
    ...(catalog.stale || discoveryIncomplete || hasStaleCatalogData() ? { stale: true } : {}),
    repo: deployRepo,
    sources: sources.map((repo) => `${repo.owner}/${repo.name}`),
    items: indexItems,
    stats: catalog.stats,
    externals: { loader }
};

const pluginsDir = join(dataDir, 'plugins');
const publicDataDir = join(websiteDir, 'public', 'data');

const indexPath = join(dataDir, 'catalog-index.json');
const publicIndexPath = join(publicDataDir, 'catalog-index.json');
const stageSuffix = `.${process.pid}.tmp`;
const stagedFiles = [];
async function stageFile(path, contents) {
    const staged = `${path}${stageSuffix}`;
    stagedFiles.push(staged);
    await writeFile(staged, contents, 'utf8');
}

await mkdir(dataDir, { recursive: true });
await mkdir(pluginsDir, { recursive: true });
await mkdir(publicDataDir, { recursive: true });

try {
    for (const item of snapshotItems) {
        const path = join(pluginsDir, `${encodeURIComponent(item.id)}.json`);
        await stageFile(path, `${JSON.stringify(item, null, 2)}\n`);
    }
    await stageFile(indexPath, `${JSON.stringify(index, null, 2)}\n`);
    await stageFile(publicIndexPath, `${JSON.stringify(index)}\n`);
    await verifyCatalogFiles({
        indexPath: `${indexPath}${stageSuffix}`,
        publicIndexPath: `${publicIndexPath}${stageSuffix}`,
        pluginsDir,
        detailSuffix: stageSuffix
    });
    for (const item of snapshotItems) {
        const path = join(pluginsDir, `${encodeURIComponent(item.id)}.json`);
        await rename(`${path}${stageSuffix}`, path);
    }
    await rename(`${publicIndexPath}${stageSuffix}`, publicIndexPath);
    await rename(`${indexPath}${stageSuffix}`, indexPath);
    await rm(join(dataDir, 'catalog.json'), { force: true });
} finally {
    await Promise.all(stagedFiles.map(async (path) => {
        try {
            await rm(path, { force: true });
        } catch (error) {
            console.warn(`Could not remove staged catalog file ${path}`, error);
        }
    }));
}

console.log(`Index written: ${catalog.items.length} plugins, ${catalog.stats.releases} releases`);
console.log(`Detail files: ${join(dataDir, 'plugins')}`);
console.log(`Loader: ${loader?.version ?? 'unavailable'}`);
