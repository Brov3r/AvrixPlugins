import type { APIContext } from 'astro';
import { describe, expect, it, vi } from 'vitest';

import { GET as getPlugin, getStaticPaths, prerender as detailPrerender } from '../pages/api/v1/plugins/[id].json';
import { GET as getPlugins, prerender as listPrerender } from '../pages/api/v1/plugins.json';
import { getSnapshot } from './catalog';
import type { CatalogItem, Release, ReleaseAsset, Snapshot } from './catalog-shared';

vi.mock('./catalog', () => ({ getSnapshot: vi.fn() }));

function snapshotOf(items: CatalogItem[]): Snapshot {
    return {
        repo: { owner: 'Brov3r', name: 'AvrixPlugins' },
        sources: ['SECRET_SOURCE'],
        stats: { plugins: items.length, releases: 0, downloads: 0 },
        generatedAt: '2026-12-10T12:00:00Z',
        stale: true,
        items
    };
}

const sha = 'a'.repeat(64);

const releasedJar: ReleaseAsset = {
    name: 'feature-pack-2.4.0.jar',
    size: 2048,
    downloads: 12,
    url: 'https://example.com/downloads/feature-pack-2.4.0.jar',
    sha256: sha,
    digest: `sha256:${sha}`
};
const latestRelease: Release = {
    tag: 'feature/latest',
    name: 'SECRET_RELEASE_NAME',
    body: 'SECRET_RELEASE_BODY',
    publishedAt: '2026-12-09T12:00:00Z',
    prerelease: true,
    htmlUrl: 'https://example.com/releases/feature/latest',
    assets: [
        releasedJar,
        {
            name: 'other-plugin-9.0.0.jar',
            size: 4096,
            downloads: 0,
            url: 'https://example.com/downloads/other-plugin-9.0.0.jar',
            sha256: 'b'.repeat(64)
        }
    ]
};
const releasedItem: CatalogItem = {
    id: 'feature.pack',
    plugin: {
        id: 'feature-pack',
        name: 'Feature Pack',
        side: 'server',
        icon: 'https://example.com/icon.png',
        categories: ['chat', 'ui'],
        repo: { owner: 'Brov3r', name: 'AvrixPlugins' },
        metadataRef: 'feature/latest',
        readmeIntro: 'SECRET_STALE_INTRO',
        info: {
            intro: 'Author README introduction.',
            sections: [{ title: 'Private', markdown: 'SECRET_SECTION' }]
        },
        metadata: {
            id: 'declared-feature',
            name: 'SECRET_METADATA_NAME',
            description: 'SECRET_METADATA_DESCRIPTION',
            authors: ['Primary author', 'Second author'],
            license: 'MIT',
            dependencies: {
                'project-zomboid': '>=42.22',
                'avrix-loader': '*',
                java: '>=25',
                'runtime-library': '>=2.0'
            },
            entrypoints: ['SECRET_ENTRYPOINT']
        }
    },
    releases: [latestRelease, { ...latestRelease, tag: 'feature/v2.3.0' }],
    latest: latestRelease,
    jar: releasedJar,
    downloads: 12,
    totalDownloads: 50
};
const unreleasedItem: CatalogItem = {
    id: 'unreleased.plugin',
    plugin: { id: 'unreleased-plugin', name: 'Unreleased Plugin', side: 'client' },
    releases: [],
    latest: null,
    jar: null,
    downloads: 0,
    totalDownloads: 0
};
const dependencyMetadataCases: Array<[string, Record<string, string> | null]> = [
    ['{}', {}],
    ['unsupported', null]
];

describe('plugin API v1 endpoints', () => {
    it('lists the public snapshot and serves matching static plugin details', async () => {
        vi.mocked(getSnapshot).mockReturnValue(snapshotOf([releasedItem, unreleasedItem]));

        const listResponse = await getPlugins({} as APIContext);
        const listBody = await listResponse.json();

        expect(listPrerender).toBe(true);
        expect(detailPrerender).toBe(true);
        expect(listResponse.status).toBe(200);
        expect(listResponse.headers.get('Content-Type')).toBe('application/json; charset=utf-8');
        expect(listBody).toEqual({
            generatedAt: '2026-12-10T12:00:00Z',
            stale: true,
            items: [
                {
                    id: 'feature.pack',
                    name: 'Feature Pack',
                    side: 'server',
                    version: '2.4.0',
                    prerelease: true,
                    jar: {
                        name: 'feature-pack-2.4.0.jar',
                        size: 2048,
                        url: 'https://example.com/downloads/feature-pack-2.4.0.jar',
                        sha256: sha
                    }
                },
                {
                    id: 'unreleased.plugin',
                    name: 'Unreleased Plugin',
                    side: 'client',
                    version: null,
                    prerelease: null,
                    jar: null
                }
            ]
        });
        expect(JSON.stringify(listBody)).not.toContain('SECRET_');

        const paths = getStaticPaths();
        expect(paths.map((path) => path.params.id)).toEqual(['feature.pack', 'unreleased.plugin']);
        expect(paths[0].props.item).toBe(releasedItem);
        expect(paths[1].props.item).toBe(unreleasedItem);

        const detailResponse = await getPlugin({ props: paths[0].props } as APIContext<{ item: CatalogItem }>);
        const detailBody = await detailResponse.json();

        expect(detailResponse.status).toBe(200);
        expect(detailResponse.headers.get('Content-Type')).toBe('application/json; charset=utf-8');
        expect(detailBody).toEqual({
            id: 'feature.pack',
            name: 'Feature Pack',
            side: 'server',
            version: '2.4.0',
            prerelease: true,
            jar: {
                name: 'feature-pack-2.4.0.jar',
                size: 2048,
                url: 'https://example.com/downloads/feature-pack-2.4.0.jar',
                sha256: sha
            },
            pluginId: 'declared-feature',
            description: 'Author README introduction.',
            authors: ['Primary author', 'Second author'],
            license: 'MIT',
            categories: ['chat', 'ui'],
            icon: 'https://example.com/icon.png',
            repository: 'https://github.com/Brov3r/AvrixPlugins',
            tag: 'feature/latest',
            publishedAt: '2026-12-09T12:00:00Z',
            releaseUrl: 'https://example.com/releases/feature/latest',
            dependencies: {
                'project-zomboid': '>=42.22',
                'avrix-loader': '*',
                java: '>=25',
                'runtime-library': '>=2.0'
            }
        });
        expect(JSON.stringify(detailBody)).not.toContain('SECRET_');

        const unreleasedResponse = await getPlugin({ props: paths[1].props } as APIContext<{ item: CatalogItem }>);

        expect(unreleasedResponse.status).toBe(200);
        expect(unreleasedResponse.headers.get('Content-Type')).toBe('application/json; charset=utf-8');
        expect(await unreleasedResponse.json()).toEqual({
            id: 'unreleased.plugin',
            name: 'Unreleased Plugin',
            side: 'client',
            version: null,
            prerelease: null,
            jar: null,
            pluginId: null,
            description: null,
            authors: [],
            license: null,
            categories: [],
            icon: null,
            repository: null,
            tag: null,
            publishedAt: null,
            releaseUrl: null,
            dependencies: null
        });
    });

    it('maps absent checksums to null and only exposes dependencies for metadata matching the latest tag', async () => {
        const headJar: ReleaseAsset = {
            name: 'head-only-1.2.0.jar',
            size: 512,
            downloads: 3,
            url: 'https://example.com/downloads/head-only-1.2.0.jar'
        };
        const headLatest: Release = {
            tag: 'head-only/v1.2.0',
            name: 'HEAD release',
            body: 'SECRET_HEAD_BODY',
            publishedAt: '2026-12-08T10:00:00Z',
            prerelease: false,
            htmlUrl: 'https://example.com/releases/head-only/v1.2.0',
            assets: [headJar]
        };
        const headOnly: CatalogItem = {
            id: 'head-only',
            plugin: {
                id: 'head-only',
                name: 'HEAD Only',
                side: 'both',
                metadataRef: null,
                metadata: { dependencies: { 'runtime-library': '>=2.0' } }
            },
            releases: [headLatest],
            latest: headLatest,
            jar: headJar,
            downloads: 3,
            totalDownloads: 3
        };
        const noDepsJar: ReleaseAsset = {
            name: 'no-deps-3.0.0.jar',
            size: 256,
            downloads: 1,
            url: 'https://example.com/downloads/no-deps-3.0.0.jar',
            sha256: 'c'.repeat(64)
        };
        const noDepsLatest: Release = {
            tag: 'no-deps/v3.0.0',
            name: 'No dependencies release',
            body: '',
            publishedAt: '2026-12-07T09:00:00Z',
            prerelease: false,
            htmlUrl: 'https://example.com/releases/no-deps/v3.0.0',
            assets: [noDepsJar]
        };
        const noDeps: CatalogItem = {
            id: 'no-deps',
            plugin: {
                id: 'no-deps',
                name: 'No Dependencies',
                side: 'server',
                metadataRef: 'no-deps/v3.0.0',
                metadata: { id: 'no-deps-declared' }
            },
            releases: [noDepsLatest],
            latest: noDepsLatest,
            jar: noDepsJar,
            downloads: 1,
            totalDownloads: 1
        };

        vi.mocked(getSnapshot).mockReturnValue(snapshotOf([headOnly, noDeps]));

        const listBody = await (await getPlugins({} as APIContext)).json();
        expect(listBody.items[0]).toEqual({
            id: 'head-only',
            name: 'HEAD Only',
            side: 'both',
            version: '1.2.0',
            prerelease: false,
            jar: {
                name: 'head-only-1.2.0.jar',
                size: 512,
                url: 'https://example.com/downloads/head-only-1.2.0.jar',
                sha256: null
            }
        });

        const paths = getStaticPaths();
        const headDetail = await (await getPlugin({ props: paths[0].props } as APIContext<{ item: CatalogItem }>)).json();
        expect(headDetail.dependencies).toBeNull();
        expect(headDetail.jar).toEqual({
            name: 'head-only-1.2.0.jar',
            size: 512,
            url: 'https://example.com/downloads/head-only-1.2.0.jar',
            sha256: null
        });

        const noDepsDetail = await (await getPlugin({ props: paths[1].props } as APIContext<{ item: CatalogItem }>)).json();
        expect(noDepsDetail.dependencies).toEqual({});
    });

    it.each(dependencyMetadataCases)(
        'normalizes raw metadata dependencies %j when metadata matches the latest tag',
        async (rawDependencies, expected) => {
            const latest: Release = {
                tag: 'raw-deps/v1.0.0',
                name: 'Raw dependencies release',
                body: '',
                publishedAt: '2026-12-06T08:00:00Z',
                prerelease: false,
                htmlUrl: 'https://example.com/releases/raw-deps/v1.0.0',
                assets: []
            };
            const rawDependencyItem: CatalogItem = {
                id: 'raw-deps',
                plugin: {
                    id: 'raw-deps',
                    name: 'Raw Dependencies',
                    metadataRef: latest.tag,
                    metadata: {
                        dependencies: rawDependencies as unknown as Record<string, string>
                    }
                },
                releases: [latest],
                latest,
                jar: null,
                downloads: 0,
                totalDownloads: 0
            };
            vi.mocked(getSnapshot).mockReturnValue(snapshotOf([rawDependencyItem]));

            const paths = getStaticPaths();
            const response = await getPlugin({ props: paths[0].props } as APIContext<{ item: CatalogItem }>);
            const body = await response.json();

            expect(body.dependencies).toEqual(expected);
        }
    );

    it('generates static paths for a valid Unicode plugin id', () => {
        const unicodeItem: CatalogItem = {
            id: 'мод-test',
            plugin: { id: 'мод-test', name: 'Unicode Plugin' },
            releases: [],
            latest: null,
            jar: null,
            downloads: 0,
            totalDownloads: 0
        };
        vi.mocked(getSnapshot).mockReturnValue(snapshotOf([unicodeItem]));

        const paths = getStaticPaths();

        expect(paths.map((path) => path.params.id)).toEqual(['мод-test']);
        expect(paths[0].props.item).toBe(unicodeItem);
    });

    it.each(['../outside', 'CON'])('rejects unsafe plugin id %s in static paths', (id) => {
        const unsafeItem: CatalogItem = {
            id,
            plugin: { id, name: 'Unsafe Plugin' },
            releases: [],
            latest: null,
            jar: null,
            downloads: 0,
            totalDownloads: 0
        };
        vi.mocked(getSnapshot).mockReturnValue(snapshotOf([unsafeItem]));

        let thrown: unknown;
        try {
            getStaticPaths();
        } catch (error) {
            thrown = error;
        }

        expect(thrown).toBeInstanceOf(Error);
        expect((thrown as Error).message).toContain(id);
    });
});
