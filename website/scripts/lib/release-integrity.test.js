import { readFile } from 'node:fs/promises';
import { join } from 'node:path';

import { afterEach, beforeEach, expect, test, vi } from 'vitest';

import { fetchReleases } from './github.js';
import { verifyCatalogFiles } from './snapshot.js';

vi.mock('node:fs/promises', () => ({ readFile: vi.fn() }));

const repo = { owner: 'Community', name: 'AssetIntegrity' };
const paths = {
    indexPath: 'catalog-index.json',
    publicIndexPath: 'public-catalog-index.json',
    pluginsDir: 'plugins'
};
const invalidNumbers = [undefined, null, '0', false, -1, 1.5, Number.MAX_SAFE_INTEGER + 1];

beforeEach(() => {
    vi.stubGlobal('localStorage', { getItem: vi.fn(() => null), setItem: vi.fn() });
});

afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.clearAllMocks();
});

function serveAsset(size) {
    const tag = 'sample/v1.0.0';
    const name = 'sample-1.0.0.jar';
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify([{
        tag_name: tag,
        assets: [{
            name,
            size,
            download_count: 0,
            browser_download_url: `https://github.com/${repo.owner}/${repo.name}/releases/download/${encodeURIComponent(tag)}/${name}`
        }]
    }]), { headers: { 'content-type': 'application/json' } })));
}

function selectedItem() {
    const release = { tag: 'sample/v1.0.0' };
    return {
        id: 'sample',
        plugin: { id: 'sample', repo },
        latest: release,
        releases: [release],
        jar: { name: 'sample-1.0.0.jar', size: 100, downloads: 3 },
        totalDownloads: 8
    };
}

function serveSnapshot(item, detail = structuredClone(item)) {
    const index = JSON.stringify({ items: [item] });
    const files = new Map([
        [paths.indexPath, index],
        [paths.publicIndexPath, index],
        [join(paths.pluginsDir, `${item.id}.json`), JSON.stringify(detail)]
    ]);
    vi.mocked(readFile).mockImplementation(async (path) => {
        if (!files.has(path)) throw new Error(`Unexpected snapshot read: ${path}`);
        return files.get(path);
    });
}

test.each(invalidNumbers)('rejects unknown or invalid API asset size %s instead of fabricating zero', async (size) => {
    serveAsset(size);

    await expect(fetchReleases(repo, { force: true })).rejects.toThrow(/asset\.size/);
    expect(localStorage.setItem).not.toHaveBeenCalled();
});

test.each([0, 123])('preserves the measured API asset size %s', async (size) => {
    serveAsset(size);

    const releases = await fetchReleases(repo, { force: true });

    expect(releases[0].assets[0].size).toBe(size);
    expect(localStorage.setItem).toHaveBeenCalledOnce();
});

test.each(['jar.size', 'jar.downloads', 'totalDownloads', 'detail.totalDownloads'].flatMap((field) => (
    invalidNumbers.map((value) => ({ field, value }))
)))('blocks publication for invalid $field = $value', async ({ field, value }) => {
    const item = selectedItem();
    let detail;
    if (field.startsWith('jar.')) {
        item.jar[field.slice(4)] = value;
        detail = structuredClone(item);
    } else if (field === 'totalDownloads') {
        item.totalDownloads = value;
        detail = structuredClone(item);
    } else {
        detail = structuredClone(item);
        detail.totalDownloads = value;
    }
    serveSnapshot(item, detail);

    await expect(verifyCatalogFiles(paths)).rejects.toThrow(/Unknown or invalid.*Run "npm run catalog"/);
});

test('blocks a total download count that differs between index and detail', async () => {
    const item = selectedItem();
    const detail = { ...structuredClone(item), totalDownloads: 9 };
    serveSnapshot(item, detail);

    await expect(verifyCatalogFiles(paths)).rejects.toThrow(/totalDownloads does not match the index/);
});

test('blocks a total download count smaller than the selected JAR count', async () => {
    const item = selectedItem();
    item.totalDownloads = item.jar.downloads - 1;
    serveSnapshot(item);

    await expect(verifyCatalogFiles(paths)).rejects.toThrow(/totalDownloads is less than selected JAR downloads/);
});

test.each([
    { size: 0, downloads: 0, totalDownloads: 0 },
    { size: 100, downloads: 3, totalDownloads: 3 },
    { size: 100, downloads: 3, totalDownloads: 8 }
])('accepts reliable JAR metrics including zero and historical totals: %j', async (metrics) => {
    const item = selectedItem();
    item.jar.size = metrics.size;
    item.jar.downloads = metrics.downloads;
    item.totalDownloads = metrics.totalDownloads;
    serveSnapshot(item);

    await expect(verifyCatalogFiles(paths)).resolves.toBeUndefined();
});

test.each(['unreleased', 'legacy release without a JAR'])('retains compatibility for %s without numeric fields', async (format) => {
    const item = selectedItem();
    delete item.jar;
    delete item.totalDownloads;
    if (format === 'unreleased') {
        delete item.latest;
        delete item.releases;
    }
    serveSnapshot(item);

    await expect(verifyCatalogFiles(paths)).resolves.toBeUndefined();
});
