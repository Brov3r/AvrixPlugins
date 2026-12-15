import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

import { afterEach, expect, test, vi } from 'vitest';

import { rawUrl } from './config.js';
import { buildCatalog, isReleaseAsset, latestReleaseWithJar, pickJar, versionOf } from './github.js';
import { fetchPluginReadme, findPluginSource } from './plugin-info.js';
import { loadReleasedPlugin } from './plugins.js';
import { parseReadme } from './readme.js';
import { recoverSourceModels, verifyCatalogFiles } from './snapshot.js';
import { repoFromSlug } from './sources.js';

const repo = { owner: 'Community', name: 'Plugins' };
const temporaryDirectories = [];

afterEach(async () => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    await Promise.all(temporaryDirectories.splice(0).map((path) => rm(path, { recursive: true, force: true })));
});

function release(tag, names = ['sample-1.0.0.jar']) {
    return {
        tag,
        repo,
        prerelease: false,
        publishedAt: '2026-01-01T00:00:00Z',
        assets: names.map((name) => ({
            name,
            url: `https://github.com/${repo.owner}/${repo.name}/releases/download/${encodeURIComponent(tag)}/${name}`,
            downloads: 5
        }))
    };
}

test('extracts the release version, not digits embedded in a plugin identifier', () => {
    expect(versionOf(release('plugin42-v1.2.3'))).toBe('1.2.3');
    expect(versionOf(release('release', ['plugin42-1.2.3.jar']))).toBe('1.2.3');
});

test('selects prerelease identifiers numerically and ignores build metadata for ordering', () => {
    const older = { ...release('sample/v1.0.0-rc.2+build.99'), prerelease: true };
    const newer = { ...release('sample/v1.0.0-rc.10+build.1'), prerelease: true };
    expect(latestReleaseWithJar([older, newer]).release.tag).toBe(newer.tag);
});

test('requires a release asset URL to match the repository, tag and exact filename', () => {
    const selected = release('sample/v1.0.0');
    const jar = selected.assets[0];
    expect(isReleaseAsset(selected, jar)).toBe(true);
    for (const url of [
        jar.url.replace('/Community/', '/Impostor/'),
        jar.url.replace('sample%2Fv1.0.0', 'sample%2Fv2.0.0'),
        jar.url.replace('/sample-1.0.0.jar', '/other-1.0.0.jar'),
        jar.url.replace('github.com/', 'github.com.evil.example/')
    ]) {
        expect(isReleaseAsset(selected, { ...jar, url })).toBe(false);
    }
});

test('rejects source slugs that can alter the GitHub request path or query', () => {
    expect(repoFromSlug('Community/Plugins')).toEqual(repo);
    for (const slug of ['Community/..', 'Community/Plugins?ref=evil', 'https://github.com/Community/Plugins']) {
        expect(repoFromSlug(slug)).toBeNull();
    }
});

test('selects an identity-matching binary from a multi-JAR release instead of its first asset', () => {
    const selected = release('v1.0.0', ['other-1.0.0.jar', 'sample-1.0.0-sources.jar', 'sample-1.0.0.jar']);
    expect(pickJar(selected, { id: 'sample' }).name).toBe('sample-1.0.0.jar');
    expect(pickJar(selected)).toBeNull();
    const catalog = buildCatalog({ plugins: [{ id: 'sample', name: 'Sample', repo }] }, [selected]);
    expect(catalog.items[0].jar.name).toBe('sample-1.0.0.jar');
});

test('reads released compatibility only at the selected tag and resolves template versions from that release', async () => {
    const selected = release('sample/v1.0.0');
    const metadataUrl = rawUrl(repo, 'sample/src/main/resources/metadata.yml', selected.tag);
    const requests = [];
    vi.stubGlobal('fetch', vi.fn(async (url) => {
        requests.push(url);
        return new Response(url === metadataUrl
            ? 'id: sample\nversion: ${version}\nenvironment: server\ndescription: Technical metadata description\ndependencies:\n    avrix: ">=2.0.0"\n'
            : '', { status: url === metadataUrl ? 200 : 404 });
    }));
    const plugin = {
        id: 'sample', name: 'Sample', source: 'sample', side: 'client',
        metadata: { version: '2.0.0', dependencies: { avrix: '>=3.0.0' } },
        info: { metadata: { version: '2.0.0' }, intro: 'Current documentation' }
    };
    const result = await loadReleasedPlugin(repo, plugin, selected);
    expect(result.metadata.version).toBe('1.0.0');
    expect(result.metadataRef).toBe(selected.tag);
    expect(result.metadata.dependencies.avrix).toBe('>=2.0.0');
    expect(result.info.metadata).toBe(result.metadata);
    expect(result.description).toBe('Current documentation');
    expect(result.metadata.description).toBe('Technical metadata description');
    expect(result.side).toBe('server');
    expect(plugin.metadata.version).toBe('2.0.0');
    expect(requests).toEqual([metadataUrl]);
});

test('keeps compatibility unknown, with an explicit warning, if tag metadata cannot be loaded', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 404 })));
    const warning = vi.spyOn(console, 'warn').mockImplementation(() => {});
    const result = await loadReleasedPlugin(repo, {
        id: 'sample', name: 'Sample', source: 'sample', side: 'server',
        requirements: { loader: '>=9.0.0' },
        metadata: { dependencies: { avrix: '>=9.0.0' } },
        info: { metadata: { dependencies: { avrix: '>=9.0.0' } } }
    }, release('sample/v1.0.0'));
    expect(result.metadata).toBeNull();
    expect(result.requirements).toBeNull();
    expect(result.info.metadata).toBeNull();
    expect(result.side).toBe('other');
    expect(warning).toHaveBeenCalledWith(expect.stringContaining('HEAD requirements ignored'));
    expect(fetch.mock.calls.every(([url]) => !url.includes('/HEAD/'))).toBe(true);
});

test('does not attach an unrelated root module when resolving a moved plugin source', async () => {
    vi.stubGlobal('fetch', vi.fn(async (url) => {
        if (url === rawUrl(repo, 'src/main/resources/metadata.yml', 'v1.0.0')) {
            return new Response('id: unrelated');
        }
        if (url === rawUrl(repo, 'avrix-both/sample/src/main/resources/metadata.yml', 'v1.0.0')) {
            return new Response('id: sample');
        }
        return new Response('', { status: 404 });
    }));
    expect(await findPluginSource(repo, 'sample', { ref: 'v1.0.0' })).toBe('avrix-both/sample');
});

test('keeps short original README introductions and all author sections', () => {
    const markdown = '# Author title\n\nUses `foo_bar` as-is.\n\nSecond authored paragraph.\n\n## Installation\n\nAuthor installation steps.\n\n## License\n\nAuthor license text.';
    const result = parseReadme(markdown);
    expect(result.intro).toBe('Uses `foo_bar` as-is.');
    expect(result.sections).toEqual([
        { title: '', markdown: '# Author title\n\n\nSecond authored paragraph.' },
        { title: 'Installation', markdown: 'Author installation steps.' },
        { title: 'License', markdown: 'Author license text.' }
    ]);
});

test('does not swallow a GitHub alert into the README introduction', () => {
    const result = parseReadme('First line\ncontinued.\n> [!TIP]\n> Keep this.\n\n## Usage\nSteps');
    expect(result.intro).toBe('First line\ncontinued.');
    expect(result.sections).toEqual([
        { title: '', markdown: '> [!TIP]\n> Keep this.' },
        { title: 'Usage', markdown: 'Steps' }
    ]);
});

test('reads only the author-configured README path without searching for translations', async () => {
    const fetchMock = vi.fn(async () => new Response('# Author title\n\nOriginal English wording.'));
    vi.stubGlobal('fetch', fetchMock);
    const result = await fetchPluginReadme(repo, { source: 'sample', readmePath: 'docs/Author.md' });
    expect(result.intro).toBe('Original English wording.');
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([rawUrl(repo, 'docs/Author.md')]);
});

test('does not split README headings inside longer backtick or tilde fences', () => {
    const result = parseReadme([
        '# Original title', '', 'A short intro.', '', '````markdown',
        '## Not a real heading', '```', 'Still inside the original fence.', '````', '',
        '## Usage', '', '~~~text', '## Also not a heading', '~~~', '', 'Author instructions.'
    ].join('\n'));
    expect(result.intro).toBe('A short intro.');
    expect(result.sections.map((section) => section.title)).toEqual(['', 'Usage']);
    expect(result.sections[0].markdown).toContain('## Not a real heading\n```\nStill inside the original fence.');
    expect(result.sections[1].markdown).toContain('~~~text\n## Also not a heading\n~~~');
});

test('does not invent a release-based description when no author README is available', () => {
    const selected = { ...release('sample/v1.0.0'), body: 'Release notes are not an author README.' };
    const catalog = buildCatalog({ plugins: [] }, [selected]);
    expect(catalog.items[0].plugin.description).toBe('');
    expect(catalog.items[0].latest.body).toBe(selected.body);
});

test('retains a failed primary source while accepting a refreshed community source', () => {
    vi.spyOn(console, 'log').mockImplementation(() => {});
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    const primary = { owner: 'Primary', name: 'Plugins' };
    const oldItem = { id: 'old', plugin: { repo: primary } };
    const freshItem = { id: 'new', plugin: { repo } };
    const models = recoverSourceModels([primary, repo], [
        { status: 'rejected', reason: new Error('Unavailable') },
        { status: 'fulfilled', value: { items: [freshItem] } }
    ], { items: [oldItem] });
    expect(models.flatMap((model) => model.items)).toEqual([oldItem, freshItem]);
});

test('uses the previous complete source model instead of a partial release-only discovery', () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    const oldItem = { id: 'old', plugin: { repo } };
    const models = recoverSourceModels([repo], [{
        status: 'fulfilled', value: { items: [{ id: 'partial' }], incomplete: true }
    }], { items: [oldItem] });
    expect(models[0].items).toEqual([oldItem]);
});

test('does not retain old HEAD compatibility when recovering a snapshot without tag provenance', () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    const previous = {
        id: 'sample',
        latest: { tag: 'sample/v1.0.0' },
        plugin: { id: 'sample', repo, metadata: { dependencies: { avrix: '>=9.0.0' } } }
    };
    const models = recoverSourceModels([repo], [
        { status: 'rejected', reason: new Error('Unavailable') }
    ], { items: [previous] });
    expect(models[0].items[0].latest.tag).toBe('sample/v1.0.0');
    expect(models[0].items[0].plugin.metadata).toBeNull();
});

async function snapshotFixture() {
    const base = join(tmpdir(), 'opencode');
    await mkdir(base, { recursive: true });
    const root = await mkdtemp(join(base, 'catalog-test-'));
    temporaryDirectories.push(root);
    const paths = {
        indexPath: join(root, 'catalog-index.json'),
        publicIndexPath: join(root, 'public-catalog-index.json'),
        pluginsDir: join(root, 'plugins')
    };
    await mkdir(paths.pluginsDir);
    const item = {
        id: 'sample', plugin: { id: 'sample', repo },
        latest: { tag: 'sample/v1.0.0' },
        releases: [{ tag: 'sample/v1.0.0' }], jar: null
    };
    const index = { generatedAt: '2026-01-01T00:00:00Z', items: [item] };
    const detailPath = join(paths.pluginsDir, 'sample.json');
    await writeFile(paths.indexPath, JSON.stringify(index, null, 2));
    await writeFile(paths.publicIndexPath, JSON.stringify(index));
    await writeFile(detailPath, JSON.stringify(item));
    return { paths, index, item, detailPath };
}

test('accepts equivalent indexes with different JSON formatting and matching details', async () => {
    const { paths } = await snapshotFixture();
    await expect(verifyCatalogFiles(paths)).resolves.toBeUndefined();
});

test.each(['indexes', 'missing detail', 'detail id', 'detail tag', 'empty snapshot'])(
    'blocks publication for %s and recommends catalog regeneration',
    async (problem) => {
        const { paths, index, item, detailPath } = await snapshotFixture();
        if (problem === 'indexes') {
            await writeFile(paths.publicIndexPath, JSON.stringify({ ...index, generatedAt: '2026-02-01' }));
        } else if (problem === 'missing detail') {
            await rm(detailPath);
        } else if (problem === 'detail id') {
            await writeFile(detailPath, JSON.stringify({ ...item, id: 'different' }));
        } else if (problem === 'detail tag') {
            await writeFile(detailPath, JSON.stringify({ ...item, latest: { tag: 'sample/v2.0.0' } }));
        } else {
            const empty = JSON.stringify({ ...index, items: [] });
            await writeFile(paths.indexPath, empty);
            await writeFile(paths.publicIndexPath, empty);
        }
        await expect(verifyCatalogFiles(paths)).rejects.toThrow(/Catalog snapshot is inconsistent:.*npm run catalog/);
    }
);

test('accepts the optional stale flag without changing the generation timestamp or old snapshot contract', async () => {
    const { paths, index } = await snapshotFixture();
    const generatedAt = index.generatedAt;
    const stale = JSON.stringify({ ...index, stale: true });
    await writeFile(paths.indexPath, stale);
    await writeFile(paths.publicIndexPath, stale);
    await expect(verifyCatalogFiles(paths)).resolves.toBeUndefined();
    expect(JSON.parse(stale).generatedAt).toBe(generatedAt);
});
