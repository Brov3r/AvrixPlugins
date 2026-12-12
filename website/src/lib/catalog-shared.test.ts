import { describe, expect, it } from 'vitest';

import {
    compatibilityLabel,
    formatConstraint,
    isRepository,
    licenseUrl,
    rawUrl,
    releasesUrlFor,
    repoLabel,
    repoUrl,
    sameRepo,
    satisfiesConstraint,
    sourceUrl,
    versionOf,
    type CatalogItem,
    type Release,
    type Repository
} from './catalog-shared';

const repo: Repository = { owner: 'Author', name: 'Plugins' };

function project(dependencies?: Record<string, string>): CatalogItem {
    return {
        id: 'plugin',
        plugin: { id: 'plugin', name: 'Plugin', metadata: { dependencies } },
        latest: null,
        releases: [],
        jar: null,
        downloads: 0,
        totalDownloads: 0
    };
}

function release(tag: string, files: string[] = []): Release {
    return {
        tag,
        name: tag,
        body: '',
        publishedAt: '2026-12-01T00:00:00Z',
        prerelease: false,
        htmlUrl: 'https://example.com/release',
        assets: files.map((name) => ({
            name, size: 0, downloads: 0, url: `https://example.com/${encodeURIComponent(name)}`
        }))
    };
}

describe('versionOf', () => {
    it.each([
        ['plugin42-v1.2.3', '1.2.3'],
        ['plugin42-1.2.3', '1.2.3'],
        ['plugin42_v1.2.3', '1.2.3'],
        ['plugin42/v1.2.3', '1.2.3'],
        ['v1.2.3-beta.1+build.7', '1.2.3-beta.1+build.7'],
        ['1.2', '1.2'],
        ['25', '25']
    ])('extracts the trailing version from tag %s without using digits in the plugin ID', (tag, expected) => {
        expect(versionOf(release(tag))).toBe(expected);
    });

    it.each([
        ['plugin42-1.2.3.jar', '1.2.3'],
        ['plugin42-v1.2.3.JAR', '1.2.3'],
        ['plugin42-1.2.3-beta.1.jar', '1.2.3-beta.1'],
        ['plugin42-1.2.3+build.7.jar', '1.2.3+build.7'],
        ['plugin42.jar', '']
    ])('strips the JAR extension before parsing the only primary asset %s', (name, expected) => {
        expect(versionOf(release('release', [name]))).toBe(expected);
    });

    it('ignores sources and Javadoc when deciding whether a primary JAR is unambiguous', () => {
        expect(versionOf(release('release', [
            'plugin42-1.2.3-sources.jar', 'plugin42-1.2.3.jar', 'plugin42-1.2.3-javadoc.jar'
        ]))).toBe('1.2.3');
        expect(versionOf(release('release', ['plugin42-1.2.3-sources.jar']))).toBe('');
    });

    it('does not infer a version from an arbitrary primary JAR in a multi-artifact release', () => {
        const files = ['plugin42-1.2.3.jar', 'other-4.5.6.jar'];

        expect(versionOf(release('release', files))).toBe('');
        expect(versionOf(release('release', [...files].reverse()))).toBe('');
        expect(versionOf(release('plugin42-v2.0.0', files))).toBe('2.0.0');
    });

    it('does not infer a version when the release or its version evidence is absent', () => {
        expect(versionOf(null)).toBe('');
        expect(versionOf(undefined)).toBe('');
        expect(versionOf(release('plugin42'))).toBe('');
    });
});

describe('compatibilityLabel', () => {
    it.each([
        ['*', 'Any version'],
        [' >=2.6.0 ', '2.6.0+'],
        ['<=2.6.0', '<=2.6.0'],
        ['>2.6.0', '>2.6.0'],
        ['<2.6.0', '<2.6.0'],
        ['=2.6.0', '=2.6.0'],
        ['2.6.0', '2.6.0'],
        ['>=2.6.0 <3.0.0', '>=2.6.0 <3.0.0'],
        ['>=2.6.0, <3.0.0', '>=2.6.0, <3.0.0'],
        ['^2.6.0', '^2.6.0'],
        ['', '—'],
        ['   ', '—']
    ])('displays %j as %j without changing the original dependency', (constraint, expected) => {
        const item = project({ 'avrix-loader': constraint });

        expect(compatibilityLabel(item, 'avrix-loader', 'Any version')).toBe(expected);
        expect(item.plugin.metadata!.dependencies!['avrix-loader']).toBe(constraint);
    });

    it.each([undefined, null, 'release-tag'])('does not infer compatibility from metadataRef=%s', (metadataRef) => {
        const item = project();
        item.plugin.metadataRef = metadataRef;

        expect(compatibilityLabel(item, 'project-zomboid', 'Any version')).toBe('—');
        item.plugin.metadata = undefined;
        expect(compatibilityLabel(item, 'avrix-loader', 'Any version')).toBe('—');
    });

    it('does not discard operators or change compound ranges when formatting directly', () => {
        expect(formatConstraint('>=1.0.0 <2.0.0', 'Any version')).toBe('>=1.0.0 <2.0.0');
        expect(formatConstraint('>=1.0.0 || =0.9.0', 'Any version')).toBe('>=1.0.0 || =0.9.0');
        expect(formatConstraint('>=1.0.0-beta.1', 'Any version')).toBe('>=1.0.0-beta.1');
    });
});

describe('satisfiesConstraint', () => {
    it.each([
        ['>=1.0.0 <2.0.0'],
        ['>=1.0.0, <2.0.0'],
        ['>=1.0.0 || =0.9.0'],
        ['^1.0.0'],
        ['~1.0.0'],
        ['1.x'],
        ['1.0.0 - 2.0.0'],
        ['>=1.0.0-beta.1']
    ])('does not interpret unsupported range %s as a minimum', (constraint) => {
        expect(satisfiesConstraint('1.5.0', constraint)).toBe(false);
    });

    it('trims surrounding constraint whitespace without mutating its meaning', () => {
        expect(satisfiesConstraint('1.5.0', '  <= 1.5.0  ')).toBe(true);
        expect(satisfiesConstraint('1.5.1', '  <= 1.5.0  ')).toBe(false);
        expect(satisfiesConstraint('1.5.0', ' * ')).toBe(true);
    });

    it('requires a known version even for wildcard or legacy empty constraints', () => {
        expect(satisfiesConstraint('', '*')).toBe(false);
        expect(satisfiesConstraint('', '')).toBe(false);
    });
});

describe('repository links', () => {
    it('uses HEAD without assuming the author names the default branch main', () => {
        expect(isRepository(repo)).toBe(true);
        expect(sourceUrl(repo, 'plugin')).toBe('https://github.com/Author/Plugins/tree/HEAD/plugin');
        expect(licenseUrl(repo)).toBe('https://github.com/Author/Plugins/blob/HEAD/LICENSE');
    });

    it.each([
        undefined,
        null,
        {},
        { owner: 'Author' },
        { owner: null, name: 'Plugins' },
        { owner: 1, name: 'Plugins' },
        { owner: 'Author', name: '' },
        { owner: 'Author', name: '..' },
        { owner: 'Author/name', name: 'Plugins' }
    ])('does not build publisher labels or links from invalid repository %j', (value) => {
        const invalid = value as Repository;

        expect(isRepository(invalid)).toBe(false);
        expect(repoLabel(invalid)).toBe('');
        expect(repoUrl(invalid)).toBe('');
        expect(licenseUrl(invalid)).toBe('');
        expect(sourceUrl(invalid, 'plugin')).toBe('');
        expect(rawUrl(invalid, 'README.md')).toBe('');
        expect(sameRepo(invalid, invalid)).toBe(false);
    });

    it('requires a real declared repository before producing release links', () => {
        const item = project();

        expect(releasesUrlFor(item)).toBe('');
        item.plugin.repo = repo;
        expect(releasesUrlFor(item)).toBe('https://github.com/Author/Plugins/releases');
    });
});
