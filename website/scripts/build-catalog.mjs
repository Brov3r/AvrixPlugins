/**
 * Builds the static catalog snapshot for GitHub Pages.
 *
 * Runs in GitHub Actions before deployment. Reads data/sources.json, optionally
 * discovers repositories tagged with the configured topic, downloads JARs to
 * compute SHA-256 checksums, and writes data/catalog.json, sitemap.xml and
 * robots.txt.
 */

import { createHash } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { loadSourceModel, mergeModels } from '../assets/js/catalog-model.js';
import { AVRIX_API_REPO, AVRIX_REPO } from '../assets/js/config.js';
import { fetchReleases, latestReleaseWithJar, versionOf } from '../assets/js/github.js';
import { repoFromSlug } from '../assets/js/sources.js';

const scriptDir = dirname(fileURLToPath(import.meta.url));
const websiteDir = resolve(scriptDir, '..');
const dataDir = join(websiteDir, 'data');
const sourcesPath = join(dataDir, 'sources.json');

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

const registry = JSON.parse(await readFile(sourcesPath, 'utf8'));
const repositorySlugs = [...(registry.sources || [])];
const topic = registry.discoverTopic;

async function discoverTopicRepositories(name) {
    if (!name) return [];

    try {
        const response = await fetch(
            `https://api.github.com/search/repositories?q=topic:${encodeURIComponent(name)}&per_page=100`,
            {
                headers: {
                    Accept: 'application/vnd.github+json',
                    'X-GitHub-Api-Version': '2022-11-28'
                }
            }
        );
        if (!response.ok) {
            console.warn(`Topic discovery failed with ${response.status}`);
            return [];
        }

        const data = await response.json();
        return (data.items || [])
            .filter((repo) => !repo.archived && !repo.disabled)
            .map((repo) => repo.full_name);
    } catch (error) {
        console.warn('Topic discovery failed', error);
        return [];
    }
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

async function checksumFor(item) {
    const jar = item.jar;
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

for (const item of catalog.items) {
    if (!item.latest || !item.jar) continue;

    try {
        item.jar.sha256 = await checksumFor(item);
    } catch (error) {
        console.warn(`Could not compute SHA-256 for ${item.jar.name}`, error);
    }
}

const externalRelease = async (repo) => {
    const list = await fetchReleases(repo, { force: true });
    const latest = latestReleaseWithJar(list);
    return latest ? { version: versionOf(latest.release), url: latest.jar.url } : null;
};

const [loader, api] = await Promise.all([
    externalRelease(AVRIX_REPO),
    externalRelease(AVRIX_API_REPO)
]);

const repositoryRoot = resolve(websiteDir, '..');
const feedbackTemplates = {};
const templateFiles = {
    bug: '.github/ISSUE_TEMPLATE/bug_report.md',
    feature: '.github/ISSUE_TEMPLATE/feature_request.md'
};

for (const [kind, path] of Object.entries(templateFiles)) {
    try {
        feedbackTemplates[kind] = await readFile(join(repositoryRoot, path), 'utf8');
    } catch (error) {
        console.warn(`Could not read issue template ${path}`, error);
    }
}

const snapshot = {
    generatedAt: new Date().toISOString(),
    repo: sources[0],
    sources: sources.map((repo) => `${repo.owner}/${repo.name}`),
    items: catalog.items,
    stats: catalog.stats,
    externals: { loader, api },
    feedbackTemplates
};

await mkdir(dataDir, { recursive: true });
await writeFile(join(dataDir, 'catalog.json'), `${JSON.stringify(snapshot, null, 2)}\n`, 'utf8');

const baseUrl = (() => {
    if (process.env.SITE_URL) return process.env.SITE_URL.replace(/\/+$/, '') + '/';
    const { owner, name } = sources[0];
    if (name.toLowerCase() === `${owner.toLowerCase()}.github.io`) {
        return `https://${name.toLowerCase()}/`;
    }
    return `https://${owner.toLowerCase()}.github.io/${name}/`;
})();

const escapeXml = (value) => String(value).replace(/[<>&'"]/g, (char) => ({
    '<': '&lt;',
    '>': '&gt;',
    '&': '&amp;',
    '\'': '&apos;',
    '"': '&quot;'
}[char]));

const uniqueItems = [...new Map(catalog.items.map((item) => [item.id, item])).values()];
const today = new Date().toISOString().slice(0, 10);
const urls = [
    { path: '', date: today },
    { path: 'install.html', date: today },
    ...uniqueItems.map((item) => ({
        path: `plugin.html?id=${encodeURIComponent(item.id)}`,
        date: item.latest?.publishedAt ? item.latest.publishedAt.slice(0, 10) : today
    }))
];

const sitemap = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">',
    ...urls.map((entry) => `  <url><loc>${escapeXml(baseUrl + entry.path)}</loc><lastmod>${entry.date}</lastmod></url>`),
    '</urlset>',
    ''
].join('\n');

await writeFile(join(websiteDir, 'sitemap.xml'), sitemap, 'utf8');
await writeFile(join(websiteDir, 'robots.txt'), [
    'User-agent: *',
    'Allow: /',
    '',
    `Sitemap: ${baseUrl}sitemap.xml`,
    ''
].join('\n'), 'utf8');

console.log(`Snapshot written: ${catalog.items.length} plugins, ${catalog.stats.releases} releases`);
console.log(`Sitemap: ${baseUrl}sitemap.xml`);
