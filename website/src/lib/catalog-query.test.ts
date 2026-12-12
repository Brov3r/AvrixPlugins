import { describe, expect, it } from 'vitest';

import {
    DEFAULT_FILTERS,
    SORT_OPTIONS,
    compareVersions,
    isDefaultFilters,
    matchesFilters,
    paginationState,
    parseFilters,
    parsePage,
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

    it('does not include shared client/server plugins in Other', () => {
        expect(matchesFilters(card({ side: 'both' }), filters({ side: 'other' }))).toBe(false);
        expect(matchesFilters(card({ side: 'other' }), filters({ side: 'other' }))).toBe(true);
        expect(matchesFilters(card({ side: 'other' }), filters({ side: 'client' }))).toBe(false);
        expect(matchesFilters(card({ side: 'other' }), filters({ side: 'server' }))).toBe(false);
        expect(matchesFilters(card({ side: 'other' }), filters({ side: 'both' }))).toBe(false);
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

describe('dependency constraints', () => {
    it.each([
        { constraint: '=42.22', version: '42.21', compatible: false },
        { constraint: '=42.22', version: '42.22', compatible: true },
        { constraint: '=42.22', version: '42.23', compatible: false },
        { constraint: '<=42.22', version: '42.21', compatible: true },
        { constraint: '<=42.22', version: '42.22', compatible: true },
        { constraint: '<=42.22', version: '42.23', compatible: false },
        { constraint: '<42.22', version: '42.21', compatible: true },
        { constraint: '<42.22', version: '42.22', compatible: false },
        { constraint: '>=42.22', version: '42.21', compatible: false },
        { constraint: '>=42.22', version: '42.22', compatible: true },
        { constraint: '>=42.22', version: '42.23', compatible: true },
        { constraint: '>42.22', version: '42.22', compatible: false },
        { constraint: '>42.22', version: '42.23', compatible: true }
    ])('matches game $version against the raw constraint $constraint', ({ constraint, version, compatible }) => {
        expect(matchesFilters(card({ gameConstraint: constraint }), filters({ game: version }))).toBe(compatible);
    });

    it('uses the raw loader condition instead of interpreting its upper bound as a minimum', () => {
        const plugin = card({ loaderConstraint: '<=2.6.0' });
        expect(matchesFilters(plugin, filters({ loader: '2.5.9' }))).toBe(true);
        expect(matchesFilters(plugin, filters({ loader: '2.6.0' }))).toBe(true);
        expect(matchesFilters(plugin, filters({ loader: '2.6.1' }))).toBe(false);
    });

    it('allows any selected version only when an explicit wildcard declares it', () => {
        const plugin = card({
            gameMin: '99.0',
            loaderMin: '99.0',
            gameConstraint: '*',
            loaderConstraint: '*'
        });
        expect(matchesFilters(plugin, filters({ game: '42.0', loader: '2.0.0' }))).toBe(true);
    });

    it.each([null, '', '   '])(
        'does not treat unknown or empty constraint %s as confirmed compatibility',
        (constraint) => {
            const plugin = card({ gameConstraint: constraint, loaderConstraint: constraint });
            expect(matchesFilters(plugin, filters({ game: '42.22' }))).toBe(false);
            expect(matchesFilters(plugin, filters({ loader: '2.6.0' }))).toBe(false);
            expect(matchesFilters(plugin, DEFAULT_FILTERS)).toBe(true);
        }
    );

    it('keeps the legacy fallback independent for an omitted field without overriding explicit unknown data', () => {
        const plugin = card({ gameMin: '', loaderConstraint: null });
        expect(matchesFilters(plugin, filters({ game: '42.0' }))).toBe(true);
        expect(matchesFilters(plugin, filters({ loader: '2.6.0' }))).toBe(false);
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
    it.each([null, '', '0', '-1', '1.5', 'Infinity', 'NaN', '1e2', '2junk', '9007199254740992'])(
        'falls back to page one for invalid page %s',
        (value) => {
            expect(parsePage(value)).toBe(1);
        }
    );

    it('accepts positive integer page numbers without discarding deep links', () => {
        expect(parsePage('3')).toBe(3);
        expect(parsePage('003')).toBe(3);
        expect(parsePage('9007199254740991')).toBe(Number.MAX_SAFE_INTEGER);
    });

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

describe('paginationState', () => {
    it('clamps a deep link to the last available page before slicing results', () => {
        expect(paginationState(20, 9, parsePage('999'))).toEqual({
            page: 3, pages: 3, start: 18, end: 20, visible: true, controls: true
        });
    });

    it('hides pagination for a small catalog and handles empty results', () => {
        expect(paginationState(9, 9, 1).visible).toBe(false);
        expect(paginationState(0, 9, 4)).toEqual({
            page: 1, pages: 1, start: 0, end: 0, visible: false, controls: false
        });
    });

    it('keeps the size selector but hides page navigation when a larger size fits all results', () => {
        expect(paginationState(15, 18, 2)).toEqual({
            page: 1, pages: 1, start: 0, end: 15, visible: true, controls: false
        });
        expect(paginationState(15, 9, 1).controls).toBe(true);
    });

    it('does not create an extra page for exact page-size multiples', () => {
        expect(paginationState(18, 9, 3)).toEqual({
            page: 2, pages: 2, start: 9, end: 18, visible: true, controls: true
        });
    });
});

describe('compareVersions', () => {
    it('compares dotted versions numerically', () => {
        expect(compareVersions('42.22', '42.9')).toBeGreaterThan(0);
        expect(compareVersions('2.6.0', '2.6')).toBe(0);
        expect(compareVersions('1.9.9', '2.0.0')).toBeLessThan(0);
    });
});

describe('cached-sort filtering contracts', () => {
    it.each(SORT_OPTIONS)('preserves filtered membership and order when %s sorting precedes filtering', (sort) => {
        const cards = [
            card({
                name: 'alpha', search: 'ALPHA CHAT original', authors: ['Author'], order: 4,
                updated: '2026-01-03T00:00:00Z', gameConstraint: '>=42.22', loaderConstraint: '*'
            }),
            card({
                name: 'ALPHA', search: 'alpha chat original', authors: ['AUTHOR'], side: 'both', order: 1,
                updated: '2026-01-03T00:00:00Z', gameConstraint: '<42.22', loaderConstraint: '*'
            }),
            card({
                name: 'Beta', search: 'BETA TOOLS', authors: ['Other'], categories: ['security'],
                side: 'server', released: false, updated: '', downloads: 20, releases: 3, order: 2,
                gameConstraint: null, loaderConstraint: null
            }),
            card({
                name: 'Echo', search: 'eCHO CHAT original', authors: ['author'], side: 'both',
                updated: '', order: 3, gameConstraint: '=42.22', loaderConstraint: '*'
            }),
            card({
                name: 'éCHO', search: 'écho tools', authors: ['Other'], categories: [], side: 'server',
                updated: '2026-01-01T00:00:00Z', downloads: 20, releases: 3, order: 0,
                gameConstraint: '*', loaderConstraint: '<2.6.0'
            }),
            card({
                name: 'Zulu', search: 'zulu', authors: [], categories: [], side: 'other', released: false,
                updated: '', downloads: 0, releases: 0, order: 5, gameConstraint: null, loaderConstraint: null
            })
        ];
        const original = structuredClone(cards);
        for (const item of cards) {
            Object.freeze(item.authors);
            Object.freeze(item.categories);
            Object.freeze(item);
        }
        Object.freeze(cards);
        const cases = [
            { active: filters(), expected: cards },
            { active: filters({ query: '  ChAt original  ' }), expected: [cards[0], cards[1], cards[3]] },
            { active: filters({ author: 'aUtHoR', side: 'client' }), expected: [cards[0], cards[1], cards[3]] },
            { active: filters({ game: '42.22', loader: '2.6.0' }), expected: [cards[0], cards[3]] },
            { active: filters({ release: 'unreleased' }), expected: [cards[2], cards[5]] },
            { active: filters({ category: 'security' }), expected: [cards[2]] },
            { active: filters({ query: 'does not exist' }), expected: [] }
        ];
        const sorted = sortCards(cards, sort);
        const sortedBeforeFiltering = [...sorted];
        for (const { active, expected } of cases) {
            Object.freeze(active);
            const filterThenSort = sortCards(cards.filter((item) => matchesFilters(item, active)), sort);
            const sortThenFilter = sorted.filter((item) => matchesFilters(item, active));

            expect(new Set(sortThenFilter)).toEqual(new Set(expected));
            expect(sortThenFilter).toEqual(filterThenSort);
            expect(sorted).toEqual(sortedBeforeFiltering);
        }
        expect(cards).toEqual(original);
        expect(sorted).not.toBe(cards);
        expect(sorted.every((item) => cards.includes(item))).toBe(true);
    });

    it('keeps name sorting case-insensitive and stable instead of adding a different order tie-break', () => {
        const first = card({ name: 'alpha', order: 9 });
        const second = card({ name: 'ALPHA', order: 1 });
        const third = card({ name: 'Alpha', order: 0 });
        const last = card({ name: 'Zeta', order: -1 });

        expect(sortCards([last, first, second, third], 'name')).toEqual([first, second, third, last]);
    });

    it('uses order to break equal category/name ties and remains stable when order also ties', () => {
        const last = card({ name: 'alpha', order: 9 });
        const first = card({ name: 'ALPHA', order: 1 });
        const second = card({ name: 'Alpha', order: 1 });

        expect(sortCards([last, first, second], 'category')).toEqual([first, second, last]);
    });

    it('sorts ISO dates descending, places missing dates last, and uses order for both kinds of ties', () => {
        const tiedLater = card({ name: 'Tied later', updated: '2026-12-01T00:00:00Z', order: 3 });
        const tiedFirst = card({ name: 'Tied first', updated: '2026-12-01T00:00:00Z', order: 1 });
        const tiedSecond = card({ name: 'Tied second', updated: '2026-12-01T00:00:00Z', order: 1 });
        const older = card({ name: 'Older', updated: '2026-01-01T00:00:00Z', order: 0 });
        const missingLater = card({ name: 'Missing later', updated: '', order: 9 });
        const missingFirst = card({ name: 'Missing first', updated: '', order: -1 });

        expect(sortCards([missingLater, tiedLater, older, tiedFirst, missingFirst, tiedSecond], 'newest'))
            .toEqual([tiedFirst, tiedSecond, tiedLater, older, missingFirst, missingLater]);
    });

    it.each(SORT_OPTIONS)('keeps identical sort keys stable and returns the original card references in %s mode', (sort) => {
        const first = card({ name: 'same', updated: '', order: 0 });
        const second = card({ name: 'SAME', updated: '', order: 0 });
        const third = card({ name: 'Same', updated: '', order: 0 });
        const cards = [first, second, third];
        const sorted = sortCards(cards, sort);

        expect(sorted).not.toBe(cards);
        expect(sorted[0]).toBe(first);
        expect(sorted[1]).toBe(second);
        expect(sorted[2]).toBe(third);
    });
});
