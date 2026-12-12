import { describe, expect, it } from 'vitest';

import type { CatalogItem, Repository } from './catalog-shared';
import { dependencyNames, downloadOptions, pluginDependencies } from './dependencies';

const official: Repository = { owner: 'Brov3r', name: 'AvrixPlugins' };
const community: Repository = { owner: 'Community', name: 'Plugins' };

function project(
    id: string,
    version = '1.0.0',
    dependencies: Record<string, string> = {},
    repo = official
): CatalogItem {
    const jar = {
        name: `${id}.jar`,
        size: 2048,
        downloads: 0,
        url: `https://example.com/${repo.owner}/${id}.jar`
    };
    const latest = {
        tag: version ? `${id}/v${version}` : 'release',
        name: id,
        body: '',
        publishedAt: '2026-12-01T00:00:00Z',
        prerelease: false,
        htmlUrl: `https://example.com/${repo.owner}/${id}/release`,
        assets: [jar]
    };
    return {
        id,
        plugin: { id, name: id, repo, metadata: { id, dependencies } },
        latest,
        releases: [latest],
        jar,
        downloads: 0,
        totalDownloads: 0
    };
}

describe('pluginDependencies', () => {
    it.each([
        ['>=1.2', '1.2.0', true],
        ['>=1.2', '1.1.9', false],
        ['>1.2', '1.2.0', false],
        ['>1.2', '1.2.1', true],
        ['<=1.2', '1.2.0', true],
        ['<=1.2', '1.3.0', false],
        ['<1.2', '1.1.9', true],
        ['<1.2', '1.2.0', false],
        ['=1.2', '1.2.0', true],
        ['1.2', '1.2.1', false],
        ['*', '1.2.0', true],
        ['', '1.2.0', true],
        ['>=1.2', '1.2.0-beta.1', false],
        ['unsupported', '1.2.0', false]
    ])('resolves %s against %s only when compatible (%s)', (constraint, version, compatible) => {
        const root = project('root', '1.0.0', { library: constraint });
        const library = project('library', version);
        const result = pluginDependencies(root, [root, library]);

        expect(result).toHaveLength(1);
        expect(result[0].item).toBe(compatible ? library : undefined);
        expect(result[0].constraint).toBe(constraint);
    });

    it('orders transitive JARs before their consumers and deduplicates shared requirements', () => {
        const root = project('root', '1.0.0', {
            feature: '*', common: '>=1', 'avrix-loader': '>=2.6', 'project-zomboid': '>=42'
        });
        const feature = project('feature', '1.0.0', { common: '<2' });
        const common = project('common', '1.5.0');
        const result = pluginDependencies(root, [root, feature, common]);

        expect(result.map(({ id }) => id)).toEqual(['common', 'feature']);
        expect(result[0]).toEqual({ id: 'common', constraint: '<2, >=1', item: common });
        expect(result[1].item).toBe(feature);
    });

    it('retains the combined constraints without offering a conflicting JAR', () => {
        const root = project('root', '1.0.0', { feature: '*', common: '>=2' });
        const feature = project('feature', '1.0.0', { common: '<2' });
        const common = project('common', '2.0.0');

        expect(pluginDependencies(root, [root, feature, common])[0]).toEqual({
            id: 'common', constraint: '<2, >=2', item: undefined
        });
    });

    it.each(['missing-project', 'missing-release', 'missing-jar', 'unknown-version'])(
        'retains an unresolved requirement for %s',
        (missing) => {
            const root = project('root', '1.0.0', { library: '*' });
            const library = project('library', missing === 'unknown-version' ? '' : '1.0.0');
            if (missing === 'missing-release') library.latest = null;
            if (missing === 'missing-jar') library.jar = null;
            const items = missing === 'missing-project' ? [root] : [root, library];

            expect(pluginDependencies(root, items)).toEqual([
                { id: 'library', constraint: '*', item: undefined }
            ]);
        }
    );

    it('matches metadata IDs after catalog collision suffixes and prefers the parent repository', () => {
        const root = project('root', '1.0.0', { library: '*' }, community);
        const original = project('library');
        const local = project('library', '2.0.0', {}, community);
        local.id = 'library-community-plugins';
        local.plugin.id = local.id;

        for (const items of [[root, original, local], [local, original, root]]) {
            expect(pluginDependencies(root, items)[0].item).toBe(local);
        }
    });

    it('resolves a unique dependency from another repository', () => {
        const root = project('root', '1.0.0', { library: '*' }, community);
        const library = project('library');

        expect(pluginDependencies(root, [root, library])[0].item).toBe(library);
    });

    it('does not choose an arbitrary publisher when no local dependency exists', () => {
        const root = project('root', '1.0.0', { library: '*' }, { owner: 'Third', name: 'Plugins' });
        const first = project('library');
        const second = project('library', '1.0.0', {}, community);
        second.id = 'library-community-plugins';

        expect(pluginDependencies(root, [root, first, second])[0].item).toBeUndefined();
        expect(pluginDependencies(root, [root, second, first])[0].item).toBeUndefined();
    });

    it('marks a dependency unresolved when two branches select different publishers', () => {
        const root = project('root', '1.0.0', { local: '*', remote: '*' });
        const local = project('local', '1.0.0', { library: '*' });
        const remote = project('remote', '1.0.0', { library: '*' }, community);
        const first = project('library');
        const second = project('library', '1.0.0', {}, community);
        second.id = 'library-community-plugins';

        const result = pluginDependencies(root, [root, local, remote, first, second]);
        expect(result.filter(({ id }) => id === 'library')).toEqual([
            { id: 'library', constraint: '*', item: undefined }
        ]);
    });

    it('terminates cyclic graphs without offering the root as its own dependency', () => {
        const root = project('root', '1.0.0', { first: '*' });
        const first = project('first', '1.0.0', { second: '*' });
        const second = project('second', '1.0.0', { first: '*', root: '*' });

        expect(pluginDependencies(root, [root, first, second]).map(({ id }) => id)).toEqual(['second', 'first']);
    });

    it('does not infer same-repository priority when the parent publisher is unknown', () => {
        const root = project('root', '1.0.0', { library: '*' });
        root.plugin.repo = undefined;
        const first = project('library');
        const second = project('library', '1.0.0', {}, community);
        second.id = 'library-community-plugins';

        expect(pluginDependencies(root, [root, first, second])[0].item).toBeUndefined();
    });

    it('does not offer Java as a downloadable plugin or visit its dependencies', () => {
        const root = project('root', '1.0.0', { java: '>=25', library: '*' });
        const java = project('java', '25', { unrelated: '*' });
        const library = project('library');

        expect(pluginDependencies(root, [root, java, library])).toEqual([
            { id: 'library', constraint: '*', item: library }
        ]);
    });
});

describe('dependencyNames', () => {
    it('uses exact authored names and metadata IDs instead of catalog collision suffixes', () => {
        const library = project('library-catalog-suffix');
        library.plugin.metadata!.id = 'library';
        library.plugin.name = '  Author’s Library 名称  ';
        const legacy = project('legacy');
        delete legacy.plugin.metadata!.id;

        const names: ReadonlyMap<string, string> = dependencyNames([library, legacy]);
        expect([...names]).toEqual([
            ['library', '  Author’s Library 名称  '],
            ['legacy', 'legacy']
        ]);
        expect(names.has(library.id)).toBe(false);
    });

    it('omits all colliding IDs even when names agree and a third candidate appears', () => {
        const first = project('library');
        const second = project('library', '1.0.0', {}, community);
        const third = project('library', '1.0.0', {}, { owner: 'Third', name: 'Plugins' });
        const unique = project('unique');

        expect([...dependencyNames([first, second, third, unique])]).toEqual([['unique', 'unique']]);
        expect([...dependencyNames([third, second, first, unique])]).toEqual([['unique', 'unique']]);
    });
});

describe('dependency snapshot caches', () => {
    it('reuses dependency results, including empty results, for the same plugin object and catalog', () => {
        const root = project('root', '1.0.0', { library: '*' });
        const library = project('library');
        const items = [root, library];
        Object.freeze(items);
        const required = pluginDependencies(root, items);
        const empty = pluginDependencies(library, items);

        expect(required[0].item).toBe(library);
        expect(pluginDependencies(root, items)).toBe(required);
        expect(empty).toEqual([]);
        expect(pluginDependencies(library, items)).toBe(empty);
    });

    it('keys requirements by plugin object rather than conflating compact and full objects with the same ID', () => {
        const compact = project('root', '1.0.0', { library: '<2' });
        const full = project('root', '1.0.0', { library: '>=2' });
        const library = project('library', '2.0.0');
        const items = [compact, library];
        const compactResult = pluginDependencies(compact, items);
        const fullResult = pluginDependencies(full, items);

        expect(compactResult).toEqual([{ id: 'library', constraint: '<2', item: undefined }]);
        expect(fullResult).toEqual([{ id: 'library', constraint: '>=2', item: library }]);
        expect(pluginDependencies(compact, items)).toBe(compactResult);
        expect(pluginDependencies(full, items)).toBe(fullResult);
    });

    it('isolates resolution for the same root object across different catalog snapshots', () => {
        const root = project('root', '1.0.0', { library: '>=2', missing: '*' });
        const older = project('library', '1.0.0');
        const newer = project('library', '2.0.0');
        const firstSnapshot = [root, older];
        const secondSnapshot = [root, newer];
        const first = pluginDependencies(root, firstSnapshot);
        const second = pluginDependencies(root, secondSnapshot);

        expect(first).toEqual([
            { id: 'library', constraint: '>=2', item: undefined },
            { id: 'missing', constraint: '*', item: undefined }
        ]);
        expect(second).toEqual([
            { id: 'library', constraint: '>=2', item: newer },
            { id: 'missing', constraint: '*', item: undefined }
        ]);
        expect(pluginDependencies(root, firstSnapshot)).toBe(first);
        expect(pluginDependencies(root, secondSnapshot)).toBe(second);
    });

    it('does not carry ambiguous selections from a previous snapshot into a cyclic graph', () => {
        const root = project('root', '1.0.0', { library: '*' }, { owner: 'Third', name: 'Plugins' });
        const library = project('library', '1.0.0', { feature: '*' });
        const feature = project('feature', '1.0.0', { library: '*', root: '*' });
        const collision = project('library', '1.0.0', {}, community);
        collision.id = 'library-community-plugins';
        const ambiguousSnapshot = [root, library, feature, collision];
        const cyclicSnapshot = [root, library, feature];
        const ambiguous = pluginDependencies(root, ambiguousSnapshot);
        const cyclic = pluginDependencies(root, cyclicSnapshot);

        expect(ambiguous).toEqual([{ id: 'library', constraint: '*', item: undefined }]);
        expect(cyclic).toEqual([
            { id: 'feature', constraint: '*', item: feature },
            { id: 'library', constraint: '*', item: library }
        ]);
        expect(pluginDependencies(root, ambiguousSnapshot)).toBe(ambiguous);
        expect(pluginDependencies(root, cyclicSnapshot)).toBe(cyclic);
    });

    it('indexes the unchanged catalog only once across individual download-option requests', () => {
        const first = project('first', '1.0.0', { library: '*' });
        const second = project('second', '1.0.0', { library: '*' });
        const library = project('library');
        const unrelated = project('unrelated');
        const items = [first, second, library, unrelated];
        let unrelatedReads = 0;
        Object.defineProperty(items, 3, {
            get() {
                unrelatedReads += 1;
                return unrelated;
            }
        });
        Object.freeze(items);

        for (const item of [first, second, first, library]) {
            expect(downloadOptions(items, 'en', 'Any version', [item])[0].id).toBe(item.id);
        }
        expect(unrelatedReads).toBe(1);
    });
});

describe('downloadOptions', () => {
    it('uses direct JAR URLs, release versions, localized requirements and dependency file details', () => {
        const root = project('root', '2.0.0', {
            library: '>=1', missing: '*', 'avrix-loader': '>=2.6.0', 'project-zomboid': '>=42.22'
        });
        const library = project('library', '1.5.0');
        const [option] = downloadOptions([root, library], 'en', 'Any version');

        expect(option).toMatchObject({
            id: 'root',
            title: 'root v2.0.0',
            file: 'root.jar · 2 KB',
            url: root.jar!.url,
            source: 'Brov3r/AvrixPlugins',
            game: '42.22+',
            loader: '2.6.0+'
        });
        expect(option.libraries).toEqual([
            {
                name: 'library v1.5.0 · 1+',
                file: 'library.jar · 2 KB',
                url: library.jar!.url,
                source: 'Brov3r/AvrixPlugins'
            },
            { name: 'missing · Any version', file: undefined, url: undefined, source: undefined }
        ]);
    });

    it('omits unreleased projects and avoids inventing a version for an unversioned release', () => {
        const noRelease = project('unreleased');
        noRelease.latest = null;
        const noJar = project('no-jar');
        noJar.jar = null;
        const unversioned = project('unversioned', '');

        expect(downloadOptions([noRelease, noJar, unversioned], 'en', 'Any version')).toMatchObject([
            { id: 'unversioned', title: 'unversioned', game: '—', loader: '—' }
        ]);
    });

    it.each([undefined, null, { owner: 'Brov3r' }, { owner: '', name: '' }])(
        'keeps actual JAR URLs without inventing publisher labels for repo %j',
        (repo) => {
            const root = project('root', '1.0.0', { library: '*' });
            const library = project('library');
            root.plugin.repo = repo as Repository | null | undefined;
            library.plugin.repo = repo as Repository | null | undefined;

            const [option] = downloadOptions([root, library], 'en', 'Any version');
            expect(option.source).toBe('');
            expect(option.url).toBe(root.jar!.url);
            expect(option.libraries[0].source).toBe('');
            expect(option.libraries[0].url).toBe(library.jar!.url);
        }
    );

    it.each([undefined, null, 'release-tag'])(
        'shows unknown compatibility as an em dash without requirements for metadataRef=%s',
        (metadataRef) => {
            const item = project('root');
            item.plugin.metadataRef = metadataRef;
            const [option] = downloadOptions([item], 'en', 'Any version');

            expect(option.game).toBe('—');
            expect(option.loader).toBe('—');
            expect(item.plugin.metadata!.dependencies).toEqual({});
        }
    );

    it('labels explicitly declared wildcards as unrestricted without inferring other metadata', () => {
        const item = project('root', '1.0.0', { 'project-zomboid': '*', 'avrix-loader': '*' });
        item.plugin.metadataRef = null;
        const [option] = downloadOptions([item], 'en', 'Any version');

        expect(option.game).toBe('Any version');
        expect(option.loader).toBe('Any version');
        expect(item.plugin.metadata!.dependencies).toEqual({ 'project-zomboid': '*', 'avrix-loader': '*' });
    });

    it('projects only selected plugins in requested order while resolving omitted transitive dependencies', () => {
        const first = project('first', '1.0.0', { feature: '*' });
        const second = project('second', '1.0.0', { library: '*' });
        const feature = project('feature', '1.0.0', { library: '*' });
        const library = project('library');
        const items = [first, feature, library, second];
        const options = downloadOptions(items, 'en', 'Any version', [second, first]);

        expect(options.map(({ id }) => id)).toEqual(['second', 'first']);
        expect(options[0].libraries.map(({ url }) => url)).toEqual([library.jar!.url]);
        expect(options[1].libraries.map(({ url }) => url)).toEqual([library.jar!.url, feature.jar!.url]);
    });

    it('uses the exact selected full object even when the index contains a compact object with the same ID', () => {
        const compact = project('root');
        const full = project('root', '1.0.0', { library: '*' });
        full.plugin.name = 'Full detail name';
        const library = project('library');
        const items = [compact, library];
        pluginDependencies(compact, items);

        const [option] = downloadOptions(items, 'en', 'Any version', [full]);
        expect(option.title).toBe('Full detail name v1.0.0');
        expect(option.libraries.map(({ url }) => url)).toEqual([library.jar!.url]);
    });

    it('returns no options for an empty selection rather than falling back to the full catalog', () => {
        expect(downloadOptions([project('root')], 'en', 'Any version', [])).toEqual([]);
    });

    it('formats each locale and wildcard label independently while reusing dependency resolution', () => {
        const root = project('root', '1.0.0', { library: '*', 'project-zomboid': '*', 'avrix-loader': '*' });
        const library = project('library');
        root.jar!.size = 1536;
        library.jar!.size = 1536;
        const items = [root, library];

        const [english] = downloadOptions(items, 'en', 'Any version', [root]);
        const [german] = downloadOptions(items, 'de', 'Alle Versionen', [root]);
        const [englishAgain] = downloadOptions(items, 'en', 'Any version', [root]);

        expect(english.file).toBe('root.jar · 1.5 KB');
        expect(english.game).toBe('Any version');
        expect(english.loader).toBe('Any version');
        expect(english.libraries[0].name).toBe('library v1.0.0 · Any version');
        expect(german.file).toBe('root.jar · 1,5 KB');
        expect(german.game).toBe('Alle Versionen');
        expect(german.loader).toBe('Alle Versionen');
        expect(german.libraries[0].name).toBe('library v1.0.0 · Alle Versionen');
        expect(german.libraries[0].file).toBe('library.jar · 1,5 KB');
        expect(englishAgain).toEqual(english);
    });
});
