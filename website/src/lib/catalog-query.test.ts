import { describe, expect, it } from 'vitest';

import {
    DEFAULT_FILTERS,
    compareVersions,
    isDefaultFilters,
    matchesFilters,
    parseFilters,
    sortCards,
    toSearchParams,
    type CatalogCardData,
    type CatalogFilters
} from './catalog-query';

function card(overrides: Partial<CatalogCardData> = {}): CatalogCardData {
    return {
        name: 'ChatX',
        search: 'chatx custom chat window brov3r',
        side: 'client',
        released: true,
        authors: ['Brov3r'],
        categories: ['chat'],
        gameMin: '42.22',
        loaderMin: '2.6.0',
        updated: '2026-12-08T00:00:00Z',
        downloads: 10,
        releases: 2,
        order: 0,
        ...overrides
    };
}

function filters(overrides: Partial<CatalogFilters> = {}): CatalogFilters {
    return { ...DEFAULT_FILTERS, ...overrides };
}

describe('matchesFilters', () => {
    it('matches everything by default', () => {
        expect(matchesFilters(card(), DEFAULT_FILTERS)).toBe(true);
    });

    it('matches a case-insensitive search query', () => {
        expect(matchesFilters(card(), filters({ query: 'CUSTOM chat' }))).toBe(true);
        expect(matchesFilters(card(), filters({ query: 'protegon' }))).toBe(false);
    });

    it('filters by side and author', () => {
        expect(matchesFilters(card(), filters({ side: 'client' }))).toBe(true);
        expect(matchesFilters(card(), filters({ side: 'server' }))).toBe(false);
        expect(matchesFilters(card({ side: 'both' }), filters({ side: 'client' }))).toBe(true);
        expect(matchesFilters(card({ side: 'both' }), filters({ side: 'server' }))).toBe(true);
        expect(matchesFilters(card({ side: 'both' }), filters({ side: 'both' }))).toBe(true);
        expect(matchesFilters(card({ side: 'client' }), filters({ side: 'both' }))).toBe(false);
        expect(matchesFilters(card(), filters({ author: 'brov3r' }))).toBe(true);
        expect(matchesFilters(card(), filters({ author: 'someone' }))).toBe(false);
    });

    it('filters by release status', () => {
        expect(matchesFilters(card(), filters({ release: 'released' }))).toBe(true);
        expect(matchesFilters(card(), filters({ release: 'unreleased' }))).toBe(false);
        expect(matchesFilters(card({ released: false }), filters({ release: 'unreleased' }))).toBe(true);
    });

    it('filters by freshness', () => {
        const recent = new Date(Date.now() - 2 * 24 * 60 * 60 * 1000).toISOString();
        const old = new Date(Date.now() - 10 * 24 * 60 * 60 * 1000).toISOString();

        expect(matchesFilters(card({ updated: recent, releases: 1 }), filters({ fresh: 'new' }))).toBe(true);
        expect(matchesFilters(card({ updated: recent, releases: 3 }), filters({ fresh: 'new' }))).toBe(false);
        expect(matchesFilters(card({ updated: recent, releases: 3 }), filters({ fresh: 'updated' }))).toBe(true);
        expect(matchesFilters(card({ updated: old, releases: 3 }), filters({ fresh: 'updated' }))).toBe(false);
    });

    it('filters by category', () => {
        expect(matchesFilters(card(), filters({ category: 'chat' }))).toBe(true);
        expect(matchesFilters(card(), filters({ category: 'security' }))).toBe(false);
    });

    it('only shows plugins compatible with the selected game and loader versions', () => {
        expect(matchesFilters(card(), filters({ game: '42.22' }))).toBe(true);
        expect(matchesFilters(card(), filters({ game: '42.20' }))).toBe(false);
        expect(matchesFilters(card(), filters({ loader: '2.6.0' }))).toBe(true);
        expect(matchesFilters(card(), filters({ loader: '2.5.9' }))).toBe(false);
    });

    it('treats plugins without a constraint as compatible', () => {
        expect(matchesFilters(card({ gameMin: '', loaderMin: '' }), filters({ game: '42.0', loader: '1.0' }))).toBe(true);
    });
});

describe('sortCards', () => {
    const older = card({ name: 'Alpha', updated: '2026-01-01T00:00:00Z', downloads: 5, releases: 1, order: 1 });
    const newer = card({ name: 'Zeta', updated: '2026-12-01T00:00:00Z', downloads: 99, releases: 3, order: 0 });

    it('sorts by newest update first', () => {
        expect(sortCards([older, newer], 'newest')[0].name).toBe('Zeta');
    });

    it('sorts by name, downloads and releases', () => {
        expect(sortCards([newer, older], 'name')[0].name).toBe('Alpha');
        expect(sortCards([older, newer], 'downloads')[0].name).toBe('Zeta');
        expect(sortCards([older, newer], 'releases')[0].name).toBe('Zeta');
    });

    it('sorts by the canonical category order', () => {
        const security = card({ name: 'Guard', categories: ['security'] });
        const chat = card({ name: 'Chat', categories: ['chat'] });
        const uncategorized = card({ name: 'Misc', categories: [] });

        expect(sortCards([security, uncategorized, chat], 'category').map((item) => item.name))
            .toEqual(['Chat', 'Guard', 'Misc']);
    });
});

describe('URL state', () => {
    it('parses known filters and ignores unknown values', () => {
        const parsed = parseFilters(new URLSearchParams('q=chat&side=server&sort=wrong&release=released&category=chat'));

        expect(parsed.query).toBe('chat');
        expect(parsed.side).toBe('server');
        expect(parsed.sort).toBe('newest');
        expect(parsed.release).toBe('released');
        expect(parsed.category).toBe('chat');
    });

    it('serializes only non-default filters', () => {
        const params = toSearchParams(filters({ query: ' chat ', side: 'client', sort: 'downloads', category: 'chat', fresh: 'new' }));

        expect(params.toString()).toBe('q=chat&side=client&sort=downloads&category=chat&fresh=new');
        expect(isDefaultFilters(DEFAULT_FILTERS)).toBe(true);
        expect(isDefaultFilters(filters({ side: 'client' }))).toBe(false);
    });
});

describe('compareVersions', () => {
    it('compares dotted versions numerically', () => {
        expect(compareVersions('42.22', '42.9')).toBeGreaterThan(0);
        expect(compareVersions('2.6.0', '2.6')).toBe(0);
        expect(compareVersions('1.9.9', '2.0.0')).toBeLessThan(0);
    });
});
