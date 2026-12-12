import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { compactCard } from './catalog-cards';
import { pluginSearchText, renderPluginCard } from './card-render';
import {
    freshnessOf, releaseCount, versionOf, type CatalogItem, type Release, type ReleaseAsset
} from './catalog-shared';
import { dependencyNames, downloadOptions } from './dependencies';
import { createTranslator } from './i18n';
import { LOCALES } from './locales';
import { readmeIntro } from './plugin-text';

const authorIntro = 'Author README: <examples> stay unchanged.\nSecond paragraph, in the original language.';
const sha = 'a'.repeat(64);

function createItem(): CatalogItem {
    const jar: ReleaseAsset = Object.assign({
        name: 'feature-2.3.0-beta.1+build.9.jar',
        size: 8192,
        downloads: 17,
        url: 'https://example.com/feature.jar',
        sha256: sha,
        digest: `sha256:${sha}`
    }, { updatedAt: '2026-12-09T13:00:00Z' });
    const latest: Release = {
        tag: 'feature/v2.3.0-beta.1+build.9',
        name: 'Author release title',
        body: 'DISCARD_RELEASE_BODY'.repeat(100),
        publishedAt: '2026-12-09T12:00:00Z',
        prerelease: true,
        htmlUrl: 'https://example.com/releases/feature',
        assets: [
            jar,
            { ...jar, name: 'feature-2.3.0-sources.jar', url: 'https://example.com/sources.jar' }
        ]
    };

    return {
        id: 'feature',
        plugin: {
            id: 'feature',
            name: 'Feature <Rich>',
            side: 'server',
            glyph: 'F',
            color: '#ff5c4d',
            icon: 'https://example.com/icon.png',
            categories: ['chat', 'ui', 'admin'],
            repo: { owner: 'Brov3r', name: 'AvrixPlugins' },
            metadataRef: 'feature/metadata.yml',
            readmePath: 'feature/README.md',
            readmeIntro: 'DISCARD_STALE_INTRO',
            tagline: 'DISCARD_TAGLINE',
            description: 'DISCARD_DESCRIPTION',
            images: ['DISCARD_IMAGE.png'],
            videos: ['DISCARD_VIDEO.webm'],
            info: {
                intro: authorIntro,
                sections: [{ title: 'Release notes', markdown: 'DISCARD_SECTION'.repeat(100) }]
            },
            metadata: {
                id: 'declared-feature',
                name: 'DISCARD_DUPLICATE_NAME',
                description: 'DISCARD_METADATA_DESCRIPTION',
                authors: ['Primary author', 'Second author'],
                license: 'MIT',
                dependencies: {
                    'project-zomboid': '>=42.22',
                    'avrix-loader': '*',
                    java: '>=25',
                    'runtime-library': '>=2.0'
                },
                entrypoints: ['DISCARD_ENTRYPOINT']
            }
        },
        releases: [
            latest,
            { ...latest, tag: 'feature/v2.2.0' },
            { ...latest, tag: 'feature/v2.1.0' }
        ],
        latest,
        jar,
        downloads: 17,
        totalDownloads: 430
    };
}

function createCatalog(): CatalogItem[] {
    const feature = createItem();
    const library = createItem();
    library.id = 'library-repository-id';
    library.plugin.id = 'library-plugin-id';
    library.plugin.name = 'Runtime Library — exact name';
    library.plugin.metadata = {
        id: 'runtime-library',
        authors: ['Library author'],
        license: 'Apache-2.0',
        dependencies: { 'project-zomboid': '*', 'avrix-loader': '>=2.6.0', java: '>=25' }
    };
    library.latest = { ...library.latest!, tag: 'library/v2.6.1', prerelease: false };
    library.releases = [library.latest];
    library.jar = { ...library.jar!, name: 'library-2.6.1.jar', url: 'https://example.com/library.jar' };
    return [feature, library];
}

beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-10T12:00:00Z'));
});

afterEach(() => {
    vi.useRealTimers();
});

describe('compactCard', () => {
    it.each(LOCALES)('preserves card HTML, search and download options in %s', (lang) => {
        const full = createCatalog();
        const compact = full.map(compactCard);
        const t = createTranslator(lang);
        const fullNames = dependencyNames(full);
        const compactNames = dependencyNames(compact);

        expect([...compactNames]).toEqual([...fullNames]);
        for (const [index, item] of full.entries()) {
            const card = compact[index];
            expect(pluginSearchText(card, t)).toBe(pluginSearchText(item, t));
            for (const freshness of [true, false]) {
                expect(renderPluginCard(card, lang, index, t, { freshness, dependencyNames: compactNames }))
                    .toBe(renderPluginCard(item, lang, index, t, { freshness, dependencyNames: fullNames }));
            }
        }
        expect(downloadOptions(compact, lang, t('catalog.anyVersion')))
            .toEqual(downloadOptions(full, lang, t('catalog.anyVersion')));
        expect(downloadOptions(compact, lang, t('catalog.anyVersion'))[0].libraries[0])
            .toMatchObject({ name: 'Runtime Library — exact name v2.6.1 · 2.0+', url: 'https://example.com/library.jar' });
    });

    it('keeps real counts, dates and freshness without retaining release history', () => {
        const item = createItem();
        const card = compactCard(item);

        expect(card.releases).toEqual([]);
        expect(releaseCount(item)).toBe(3);
        expect(releaseCount(card)).toBe(3);
        expect(card.releaseCount).toBe(3);
        expect(card.downloads).toBe(17);
        expect(card.totalDownloads).toBe(430);
        expect(card.latest).toMatchObject({
            name: item.latest!.name,
            htmlUrl: item.latest!.htmlUrl,
            tag: item.latest!.tag,
            publishedAt: item.latest!.publishedAt,
            prerelease: true,
            body: ''
        });
        expect(freshnessOf(card)).toBe('updated');
        expect(freshnessOf(compactCard(createCatalog()[1]))).toBe('new');
        expect(compactCard(card)).toEqual(card);
    });

    it('honors an explicit count, including zero, rather than a partial history length', () => {
        const item = createItem();

        expect(releaseCount({ ...item, releaseCount: 0 })).toBe(0);
        expect(compactCard({ ...item, releaseCount: 12 }).releaseCount).toBe(12);
    });

    it('preserves only the author introduction and card metadata without mutating the source', () => {
        const item = createItem();
        const before = structuredClone(item);
        const card = compactCard(item);

        expect(readmeIntro(card)).toBe(authorIntro);
        expect(card.plugin.metadata?.id).toBe('declared-feature');
        expect(card.plugin.metadata?.dependencies).toEqual(item.plugin.metadata?.dependencies);
        expect(JSON.stringify(card)).not.toContain('DISCARD_');
        expect(card.plugin).not.toHaveProperty('info');
        expect(card.plugin).not.toHaveProperty('images');
        expect(card.plugin).not.toHaveProperty('videos');
        expect(card.plugin.metadata).not.toHaveProperty('description');
        expect(card.plugin.metadata).not.toHaveProperty('name');

        card.plugin.categories!.push('world');
        card.plugin.metadata!.authors!.push('Changed author');
        card.plugin.metadata!.dependencies!['runtime-library'] = '*';
        card.plugin.repo!.owner = 'ChangedOwner';
        card.latest!.name = 'Changed release title';
        card.jar!.url = 'https://example.com/changed.jar';
        expect(item).toEqual(before);
    });

    it('keeps payload size independent of history except for count digits', () => {
        const item = createItem();
        const single = compactCard({ ...item, releases: [item.latest!] });
        const many = compactCard({
            ...item,
            releases: Array.from({ length: 1000 }, (_, index) => ({
                ...item.latest!,
                tag: `feature/v0.${index}.0`,
                body: `DISCARD_HISTORY_${index}`.repeat(100)
            }))
        });

        expect({ ...many, releaseCount: single.releaseCount }).toEqual(single);
        expect(JSON.stringify(many).length - JSON.stringify(single).length).toBe(3);
        expect(many.releaseCount).toBe(1000);
    });

    it('uses the real tagged version without shipping redundant release assets or checksums', () => {
        const item = createItem();
        const card = compactCard(item);

        expect(versionOf(card.latest)).toBe('2.3.0-beta.1+build.9');
        expect(card.latest!.assets).toEqual([]);
        expect(card.jar).toEqual({
            name: item.jar!.name,
            size: item.jar!.size,
            downloads: item.jar!.downloads,
            url: item.jar!.url
        });
        expect(card.jar).not.toHaveProperty('sha256');
        expect(card.jar).not.toHaveProperty('digest');
        expect(card.jar).not.toHaveProperty('updatedAt');
        expect(item.jar!.sha256).toBe(sha);
        expect(item.jar!.digest).toBe(`sha256:${sha}`);
    });

    it('retains the single real primary JAR only when needed to infer an untagged version', () => {
        const item = createItem();
        item.latest = { ...item.latest!, tag: 'feature/latest' };
        const card = compactCard(item);

        expect(versionOf(item.latest)).toBe('2.3.0-beta.1+build.9');
        expect(versionOf(card.latest)).toBe(versionOf(item.latest));
        expect(card.latest!.assets).toHaveLength(1);
        expect(card.latest!.assets[0]).toEqual(card.jar);
        expect(card.latest!.assets[0]).not.toHaveProperty('sha256');
        expect(card.latest!.assets[0]).not.toHaveProperty('digest');
        expect(card.latest!.assets[0]).not.toHaveProperty('updatedAt');
        expect(item.latest.assets[0].sha256).toBe(sha);
    });

    it('does not infer a version from a selected JAR when the release assets are ambiguous', () => {
        const item = createItem();
        item.latest = {
            ...item.latest!,
            tag: 'feature/latest',
            assets: [item.jar!, { ...item.jar!, name: 'another-plugin-9.0.0.jar' }]
        };
        const card = compactCard(item);

        expect(versionOf(item.latest)).toBe('');
        expect(versionOf(card.latest)).toBe('');
        expect(card.latest!.assets).toEqual([]);
        expect(card.jar!.url).toBe(item.jar!.url);
    });

    it('preserves missing provenance and unreleased state instead of manufacturing defaults', () => {
        const item = createItem();
        item.plugin = { id: 'unknown', name: 'Unknown', readmePath: null };
        item.latest = null;
        item.jar = null;
        item.releases = [];
        const card = compactCard(item);

        expect(card.plugin.repo).toBeUndefined();
        expect(card.plugin.metadata).toBeUndefined();
        expect(card.plugin.readmePath).toBeNull();
        expect(readmeIntro(card)).toBe('');
        expect(card.latest).toBeNull();
        expect(card.jar).toBeNull();
        expect(releaseCount(card)).toBe(0);
        expect(renderPluginCard(card, 'en', 0, createTranslator('en')))
            .toBe(renderPluginCard(item, 'en', 0, createTranslator('en')));
    });
});
