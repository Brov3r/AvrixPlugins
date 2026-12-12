import { afterEach, expect, test, vi } from 'vitest';

import { licenseUrl, rawUrl, sourceUrl } from './config.js';
import { fetchReleases, versionOf } from './github.js';
import {
    applyPluginInfo, fetchPluginInfo, fetchPluginReadme, resolveImages, resolveVideos
} from './plugin-info.js';
import { loadPlugins, loadReleasedPlugin } from './plugins.js';

const repo = { owner: 'Community', name: 'Plugins' };
const metadataPath = 'sample/src/main/resources/metadata.yml';

afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
});

function serve(files) {
    const fetchMock = vi.fn(async (url) => new Response(files.get(url) ?? '', {
        status: files.has(url) ? 200 : 404
    }));
    vi.stubGlobal('fetch', fetchMock);
    return fetchMock;
}

test('links source and license files through the default branch without assuming main', () => {
    expect(sourceUrl(repo, 'sample')).toBe('https://github.com/Community/Plugins/tree/HEAD/sample');
    expect(licenseUrl(repo)).toBe('https://github.com/Community/Plugins/blob/HEAD/LICENSE');
});

test('ignores legacy release caches that may contain a truncated release list', async () => {
    const legacy = JSON.stringify({ at: Date.now(), releases: [{ tag: 'legacy-only' }] });
    const storage = {
        getItem: vi.fn((key) => key === 'avrix-plugins:releases:v1:community/plugins' ? legacy : null),
        setItem: vi.fn()
    };
    vi.stubGlobal('localStorage', storage);
    const url = `https://api.github.com/repos/${repo.owner}/${repo.name}/releases?per_page=100`;
    const fetchMock = serve(new Map([[url, JSON.stringify([{ tag_name: 'sample/v1.2.3', assets: [] }])]]));

    const releases = await fetchReleases(repo);

    expect(releases.map((release) => release.tag)).toEqual(['sample/v1.2.3']);
    expect(fetchMock).toHaveBeenCalledOnce();
    expect(storage.getItem).toHaveBeenCalledExactlyOnceWith('avrix-plugins:releases:v2:community/plugins');
    expect(storage.setItem).toHaveBeenCalledWith(
        'avrix-plugins:releases:v2:community/plugins', expect.any(String)
    );
});

test('discovers the metadata README path and resolves media from its directory without rewriting author text', async () => {
    const readmePath = 'sample/docs/Original.md';
    const markdown = [
        '# Original title', '', 'Original author introduction.', '',
        '## Usage', '', '[Guide](./Guide.md) and [Shared](../Shared.md).', '',
        '![Preview](../assets/preview.png)', '', '[Video](./demo.webm)'
    ].join('\n');
    const files = new Map([
        [rawUrl(repo, metadataPath), 'id: sample\nreadmePath: docs/Original.md\n'],
        [rawUrl(repo, readmePath), markdown],
        [`https://api.github.com/repos/${repo.owner}/${repo.name}/git/trees/HEAD?recursive=1`,
            JSON.stringify({ tree: [{ type: 'blob', path: metadataPath }] })]
    ]);
    const fetchMock = serve(files);
    vi.stubGlobal('localStorage', { getItem: () => null, setItem: vi.fn() });

    const [plugin] = await loadPlugins(repo, { force: true });

    expect(plugin.readmePath).toBe(readmePath);
    expect(plugin.info.readmePath).toBe(readmePath);
    expect(plugin.info.intro).toBe('Original author introduction.');
    expect(plugin.info.sections.find((section) => section.title === 'Usage').markdown)
        .toBe('[Guide](./Guide.md) and [Shared](../Shared.md).\n\n![Preview](../assets/preview.png)\n\n[Video](./demo.webm)');
    expect(plugin.images).toEqual(['sample/assets/preview.png']);
    expect(plugin.videos).toEqual(['sample/docs/demo.webm']);
    expect(fetchMock.mock.calls.map(([url]) => url)).not.toContain(rawUrl(repo, 'sample/README.md'));
});

test('gives explicit repository-relative configuration priority over the module-relative metadata path', async () => {
    const configuredPath = 'shared/Configured.md';
    const fetchMock = serve(new Map([
        [rawUrl(repo, metadataPath), 'id: sample\nreadmePath: docs/Metadata.md\n'],
        [rawUrl(repo, configuredPath), 'Configured author introduction.']
    ]));

    const info = await fetchPluginInfo(repo, { source: 'sample', readmePath: configuredPath });

    expect(info.readmePath).toBe(configuredPath);
    expect(info.intro).toBe('Configured author introduction.');
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
        rawUrl(repo, metadataPath), rawUrl(repo, configuredPath), rawUrl(repo, 'sample/categories.txt')
    ]);
});

test.each([
    ['', 'README.md'],
    ['sample', 'sample/README.md']
])('uses the conventional README for source "%s" only when no path is specified', async (source, path) => {
    const fetchMock = serve(new Map([[rawUrl(repo, path), 'Default author introduction.']]));

    const readme = await fetchPluginReadme(repo, { source });

    expect(readme.readmePath).toBe(path);
    expect(readme.intro).toBe('Default author introduction.');
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith(rawUrl(repo, path), { cache: 'default' });
});

test('normalizes module-relative parent segments while staying inside the repository', async () => {
    const fetchMock = serve(new Map([[rawUrl(repo, 'guides/Author.md'), 'Shared author introduction.']]));

    const readme = await fetchPluginReadme(repo, {
        source: 'sample', metadata: { readmePath: '../docs/../guides/Author.md' }
    });

    expect(readme.readmePath).toBe('guides/Author.md');
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith(rawUrl(repo, 'guides/Author.md'), { cache: 'default' });
});

test.each([
    '../../outside.md',
    '/absolute/README.md',
    '//evil.example/README.md',
    'https://evil.example/README.md',
    'file:///README.md',
    'C:\\private\\README.md',
    '..\\README.md',
    'docs/\u0000README.md',
    '',
    null,
    ['README.md']
].map((readmePath) => ({ readmePath })))(
    'rejects unsafe or invalid metadata README paths without any request: $readmePath',
    async ({ readmePath }) => {
        const fetchMock = serve(new Map());

        const readme = await fetchPluginReadme(repo, { source: 'sample', metadata: { readmePath } });

        expect(readme).toMatchObject({ readmePath: null, intro: '', sections: [], images: [], videos: [] });
        expect(fetchMock).not.toHaveBeenCalled();
    }
);

test('does not fall back to metadata or the default for an invalid explicit repository-relative path', async () => {
    const fetchMock = serve(new Map());

    const readme = await fetchPluginReadme(repo, {
        source: 'sample', readmePath: '../outside.md', metadata: { readmePath: 'docs/Valid.md' }
    });

    expect(readme.readmePath).toBeNull();
    expect(fetchMock).not.toHaveBeenCalled();
});

test('keeps an explicitly empty metadata path invalid during automatic metadata parsing', async () => {
    const fetchMock = serve(new Map([
        [rawUrl(repo, metadataPath), 'id: sample\nreadmePath:\n']
    ]));

    const info = await fetchPluginInfo(repo, { source: 'sample' });

    expect(info.readmePath).toBeNull();
    expect(info.sections).toEqual([]);
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
        rawUrl(repo, metadataPath), rawUrl(repo, 'sample/categories.txt')
    ]);
});

test.each(['missing', 'network error'])('does not replace a configured README after a %s', async (failure) => {
    const fetchMock = vi.fn(async () => {
        if (failure === 'network error') throw new Error('Unavailable');
        return new Response('', { status: 404 });
    });
    vi.stubGlobal('fetch', fetchMock);

    const readme = await fetchPluginReadme(repo, {
        source: 'sample', metadata: { readmePath: 'docs/Original.md' }
    });

    expect(readme).toMatchObject({
        readmePath: 'sample/docs/Original.md', intro: '', sections: [], images: [], videos: []
    });
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith(rawUrl(repo, 'sample/docs/Original.md'), { cache: 'default' });
});

test('resolves README media within the repository and rejects traversal and URL impersonation', () => {
    const readmePath = 'sample/docs/Original.md';
    expect(resolveImages('sample', [
        './preview.png', '../assets/preview.png', '../../shared.png', '/root.png',
        '../../../outside.png', '//evil.example/preview.png', '\\\\evil.example\\preview.png',
        'https://evil.example/preview.png', 'javascript:preview.png'
    ], readmePath)).toEqual([
        'sample/docs/preview.png', 'sample/assets/preview.png', 'shared.png', 'root.png'
    ]);
    expect(resolveVideos('sample', [
        './demo.webm', '../media/demo.mp4', '../../shared.mov', '/root.ogg',
        '../../../outside.mp4', '//evil.example/demo.mp4', 'javascript:demo.mp4',
        'https://media.example/demo.mp4'
    ], readmePath)).toEqual([
        'sample/docs/demo.webm', 'sample/media/demo.mp4', 'shared.mov', 'root.ogg',
        'https://media.example/demo.mp4'
    ]);
});

test('propagates the resolved README path when applying plugin information', () => {
    const plugin = { id: 'sample', source: 'sample' };

    applyPluginInfo(plugin, {
        source: 'sample', readmePath: 'shared/docs/Original.md',
        images: ['../preview.png'], videos: ['./demo.webm']
    });

    expect(plugin.readmePath).toBe('shared/docs/Original.md');
    expect(plugin.images).toEqual(['shared/preview.png']);
    expect(plugin.videos).toEqual(['shared/docs/demo.webm']);
});

test.each([
    ['0.9.0', '0.9.0'],
    ['%VERSION%', '1.2.3'],
    ['${customVersion}', '${customVersion}']
])('preserves author metadata versions or resolves only known placeholders: %s', async (authoredVersion, expectedVersion) => {
    const release = { tag: 'sample/v1.2.3', assets: [] };
    const metadataUrl = rawUrl(repo, metadataPath, release.tag);
    const fetchMock = serve(new Map([[metadataUrl, [
        'id: sample', `version: "${authoredVersion}"`, 'dependencies:', '    avrix: ">=2.0.0"'
    ].join('\n')]]));
    const plugin = {
        id: 'sample', name: 'Sample', source: 'sample',
        readmePath: 'sample/docs/Current.md',
        metadata: { version: '9.0.0', dependencies: { avrix: '>=9.0.0' } },
        info: { intro: 'Current author documentation.', readmePath: 'sample/docs/Current.md' }
    };

    const entry = await loadReleasedPlugin(repo, plugin, release);

    expect(entry.metadata.version).toBe(expectedVersion);
    expect(versionOf(release)).toBe('1.2.3');
    expect(entry.metadata.dependencies).toEqual({ avrix: '>=2.0.0' });
    expect(entry.info.metadata).toBe(entry.metadata);
    expect(entry.metadataRef).toBe(release.tag);
    expect(entry.readmePath).toBe(plugin.readmePath);
    expect(entry.info.intro).toBe(plugin.info.intro);
    expect(plugin.metadata.version).toBe('9.0.0');
    expect(plugin.metadata.dependencies).toEqual({ avrix: '>=9.0.0' });
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith(metadataUrl, { cache: 'default' });
});

test('uses the author metadata README path when a release-discovered plugin has no documentation yet', async () => {
    const release = { tag: 'sample/v1.2.3', assets: [] };
    const metadataUrl = rawUrl(repo, metadataPath, release.tag);
    const readmePath = 'sample/docs/Original.md';
    const fetchMock = serve(new Map([
        [metadataUrl, 'id: sample\nreadmePath: docs/Original.md\ndependencies:\n    avrix: ">=2.0.0"'],
        [rawUrl(repo, readmePath), 'Original author introduction.\n\n![Preview](../preview.png)']
    ]));

    const entry = await loadReleasedPlugin(repo, { id: 'sample', name: 'Sample', source: 'sample' }, release);

    expect(entry.readmePath).toBe(readmePath);
    expect(entry.info.readmePath).toBe(readmePath);
    expect(entry.info.intro).toBe('Original author introduction.');
    expect(entry.images).toEqual(['sample/preview.png']);
    expect(entry.metadata.dependencies).toEqual({ avrix: '>=2.0.0' });
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([metadataUrl, rawUrl(repo, readmePath)]);
});
