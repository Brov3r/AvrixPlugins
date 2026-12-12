import { describe, expect, it } from 'vitest';

import type { CatalogItem, Repository } from './catalog-shared';
import { relatedPlugins, trustedCatalogItems } from './related.server';

function project(id: string, categories: string[], publishedAt?: string): CatalogItem {
    const latest = publishedAt === undefined ? null : {
        tag: `${id}/v1.0.0`,
        name: id,
        body: '',
        publishedAt,
        prerelease: false,
        htmlUrl: `https://example.com/${id}/release`,
        assets: []
    };
    return {
        id,
        plugin: { id, name: id, categories },
        latest,
        releases: latest ? [latest] : [],
        jar: null,
        downloads: 0,
        totalDownloads: 0
    };
}

describe('relatedPlugins', () => {
    it('ranks normalized category overlap before release dates across different category sets', () => {
        const root = project('root', [' UI ', 'chat', 'ui']);
        const ui = project('ui', ['ui'], '2026-12-01T00:00:00Z');
        const chat = project('chat', ['chat', 'world'], '2026-11-01T00:00:00Z');
        const bothOlder = project('both-older', ['chat', 'ui', 'ui', 'unknown'], '2026-01-01T00:00:00Z');
        const bothNewer = project('both-newer', ['ui', 'chat', 'admin'], '2026-02-01T00:00:00Z');
        const unrelated = project('unrelated', ['security'], '2026-12-12T00:00:00Z');
        const items = [root, ui, chat, bothOlder, unrelated, bothNewer];
        Object.freeze(items);

        expect(relatedPlugins(root, items)).toEqual([bothNewer, bothOlder, ui]);
        expect(items).toEqual([root, ui, chat, bothOlder, unrelated, bothNewer]);
        expect(root.plugin.categories).toEqual([' UI ', 'chat', 'ui']);
    });

    it('excludes the same ID and fills three slots for different queries sharing a category set', () => {
        const root = project('root', ['ui', 'chat'], '2026-12-04T00:00:00Z');
        const first = project('first', ['chat', 'ui'], '2026-12-03T00:00:00Z');
        const second = project('second', ['ui', 'chat'], '2026-12-02T00:00:00Z');
        const third = project('third', ['chat', 'ui'], '2026-12-01T00:00:00Z');
        const fourth = project('fourth', ['ui', 'chat'], '2026-11-01T00:00:00Z');
        const items = [root, first, second, third, fourth];

        expect(relatedPlugins({ ...root }, items)).toEqual([first, second, third]);
        expect(relatedPlugins(first, items)).toEqual([root, second, third]);
        expect(relatedPlugins(fourth, items)).toEqual([root, first, second]);
    });

    it('excludes every occurrence of the queried ID without losing other matches', () => {
        const root = project('root', ['ui'], '2026-12-05T00:00:00Z');
        const duplicate = project('root', ['ui', 'world'], '2026-12-04T00:00:00Z');
        const first = project('first', ['ui'], '2026-12-03T00:00:00Z');
        const second = project('second', ['ui'], '2026-12-02T00:00:00Z');
        const third = project('third', ['ui'], '2026-12-01T00:00:00Z');

        expect(relatedPlugins(root, [root, duplicate, first, second, third])).toEqual([first, second, third]);
    });

    it('preserves original catalog order for equal dates across and within category groups', () => {
        const date = '2026-12-01T00:00:00Z';
        const root = project('root', ['ui']);
        const zeta = project('zeta', ['ui'], date);
        const alpha = project('alpha', ['ui', 'world'], date);
        const beta = project('beta', ['ui'], date);
        const delta = project('delta', ['world', 'ui'], date);
        const items = [root, zeta, alpha, beta, delta];

        expect(relatedPlugins(root, items)).toEqual([zeta, alpha, beta]);
    });

    it('orders missing release dates after dated matches and keeps their original order', () => {
        const root = project('root', ['ui']);
        const missing = project('missing', ['ui', 'chat']);
        const dated = project('dated', ['ui'], '2026-12-01T00:00:00Z');
        const emptyDate = project('empty-date', ['ui'], '');

        expect(relatedPlugins(root, [root, missing, dated, emptyDate])).toEqual([dated, missing, emptyDate]);
    });

    it.each([
        { categories: [] },
        { categories: ['unknown'] },
        { categories: ['performance'] }
    ])('returns no matches for categories $categories', ({ categories }) => {
        const root = project('root', categories);
        const other = project('other', ['ui']);

        expect(relatedPlugins(root, [other])).toEqual([]);
        expect(relatedPlugins(root, [])).toEqual([]);
    });

    it('supports a query category set absent from the catalog', () => {
        const root = project('root', ['ui', 'chat']);
        const both = project('both', ['ui', 'chat', 'world']);
        const chat = project('chat', ['chat']);
        const unrelated = project('unrelated', ['security']);

        expect(relatedPlugins(root, [chat, unrelated, both])).toEqual([both, chat]);
    });

    it('isolates cached category rankings between snapshots with the same IDs', () => {
        const root = project('root', ['ui']);
        const firstMatch = project('first', ['ui']);
        const secondMatch = project('second', ['ui']);
        const first = [root, firstMatch, project('second', ['chat'])];
        const second = [root, project('first', ['chat']), secondMatch];

        expect(relatedPlugins(root, first)).toEqual([firstMatch]);
        expect(relatedPlugins(root, second)).toEqual([secondMatch]);
        expect(relatedPlugins(root, first)).toEqual([firstMatch]);
    });

    it('reuses candidate rankings without rereading the catalog for repeated page queries', () => {
        const root = project('root', ['ui']);
        const other = project('other', ['ui']);
        let reads = 0;
        Object.defineProperty(other.plugin, 'categories', {
            get: () => {
                reads++;
                return ['ui'];
            }
        });
        const items = [root, other];

        expect(relatedPlugins(root, items)).toEqual([other]);
        const initialReads = reads;
        for (let locale = 0; locale < 10; locale++) {
            expect(relatedPlugins({ ...root }, items)).toEqual([other]);
        }
        expect(initialReads).toBeGreaterThan(0);
        expect(reads).toBe(initialReads);
    });
});

describe('trustedCatalogItems', () => {
    it('filters invalid explicit repositories without inferring a publisher or changing order', () => {
        const first = project('first', []);
        first.plugin.repo = { owner: 'Community', name: 'Plugins' };
        const unknown = project('unknown', []);
        const invalid = project('invalid', []);
        invalid.plugin.repo = { owner: 'bad/owner', name: 'Plugins' };
        const nullRepository = project('null', []);
        nullRepository.plugin.repo = null;
        const second = project('second', []);
        second.plugin.repo = { owner: 'Brov3r', name: 'AvrixPlugins' };
        const invalidName = project('invalid-name', []);
        invalidName.plugin.repo = { owner: 'Community', name: '..' };
        const items = [first, unknown, invalid, nullRepository, second, invalidName];
        Object.freeze(items);

        const trusted = trustedCatalogItems(items);
        expect(trusted).toEqual([first, second]);
        expect(trusted[0]).toBe(first);
        expect(trusted[1]).toBe(second);
        expect(trustedCatalogItems(items)).toBe(trusted);
    });

    it('isolates shared filtered arrays by snapshot identity, including empty results', () => {
        const valid: Repository = { owner: 'Community', name: 'Plugins' };
        const unknown = project('same-id', []);
        const declared = project('same-id', []);
        declared.plugin.repo = valid;
        const first = [unknown];
        const second = [declared];
        const firstResult = trustedCatalogItems(first);
        const secondResult = trustedCatalogItems(second);

        expect(firstResult).toEqual([]);
        expect(secondResult).toEqual([declared]);
        expect(firstResult).not.toBe(secondResult);
        expect(trustedCatalogItems(first)).toBe(firstResult);
        expect(trustedCatalogItems(second)).toBe(secondResult);
        expect(trustedCatalogItems([...second])).not.toBe(secondResult);
    });
});
