import { categoryRank } from './categories';
import { freshnessFrom, satisfiesConstraint } from './catalog-shared';

export const SIDE_FILTERS = ['all', 'client', 'server', 'both', 'other'] as const;
export const SORT_OPTIONS = ['newest', 'name', 'category', 'downloads', 'releases'] as const;
export const RELEASE_FILTERS = ['all', 'released', 'unreleased'] as const;
export const FRESH_FILTERS = ['all', 'new', 'updated'] as const;
export const DEFAULT_PAGE_SIZE = 9;
export const PAGE_SIZES = [9, 18, 36, 72];

const NAME_COLLATOR = new Intl.Collator(undefined, { sensitivity: 'base' });

export type SideFilter = (typeof SIDE_FILTERS)[number];
export type SortOption = (typeof SORT_OPTIONS)[number];
export type ReleaseFilter = (typeof RELEASE_FILTERS)[number];
export type FreshFilter = (typeof FRESH_FILTERS)[number];

export interface CatalogFilters {
    query: string;
    side: SideFilter;
    sort: SortOption;
    author: string;
    category: string;
    release: ReleaseFilter;
    fresh: FreshFilter;
    game: string;
    loader: string;
}

export interface CatalogCardData {
    name: string;
    search: string;
    side: string;
    released: boolean;
    authors: string[];
    categories: string[];
    gameMin: string;
    loaderMin: string;
    /** Raw dependency constraint; null is unknown, omission preserves the legacy minimum behavior. */
    gameConstraint?: string | null;
    /** Raw dependency constraint; null is unknown, omission preserves the legacy minimum behavior. */
    loaderConstraint?: string | null;
    updated: string;
    downloads: number;
    releases: number;
    order: number;
}

export const DEFAULT_FILTERS: CatalogFilters = {
    query: '',
    side: 'all',
    sort: 'newest',
    author: 'all',
    category: 'all',
    release: 'all',
    fresh: 'all',
    game: 'all',
    loader: 'all'
};

/**
 * Extracts the first numeric version from a dependency constraint.
 *
 * @param value constraint such as >=42.22
 * @returns version string or an empty string
 */
export function extractVersion(value: unknown): string {
    const match = /(\d+(?:\.\d+)*)/.exec(String(value ?? ''));
    return match ? match[1] : '';
}

/**
 * Compares two versions segment by segment.
 *
 * @param left first version
 * @param right second version
 * @returns negative, zero or positive comparison result
 */
export function compareVersions(left: string, right: string): number {
    const a = extractVersion(left).split('.').map((part) => Number.parseInt(part, 10) || 0);
    const b = extractVersion(right).split('.').map((part) => Number.parseInt(part, 10) || 0);
    const length = Math.max(a.length, b.length);

    for (let index = 0; index < length; index += 1) {
        const difference = (a[index] || 0) - (b[index] || 0);
        if (difference !== 0) return difference;
    }

    return 0;
}

function matchesVersion(minimum: string, selected: string, constraint?: string | null): boolean {
    if (selected === 'all') return true;
    if (constraint !== undefined) {
        return constraint !== null && constraint.trim() !== '' && satisfiesConstraint(selected, constraint);
    }
    if (!minimum) return true;

    return compareVersions(selected, minimum) >= 0;
}

/**
 * Checks whether a card matches the active filters.
 *
 * @param card card data extracted from the DOM
 * @param filters active filters
 * @returns true when the card should be visible
 */
export function matchesFilters(card: CatalogCardData, filters: CatalogFilters): boolean {
    const sharedSide = card.side === 'both' && (filters.side === 'client' || filters.side === 'server');
    if (filters.side !== 'all' && card.side !== filters.side && !sharedSide) return false;
    if (filters.release === 'released' && !card.released) return false;
    if (filters.release === 'unreleased' && card.released) return false;
    if (filters.fresh !== 'all' && freshnessFrom(card.updated, card.releases) !== filters.fresh) return false;
    if (!matchesVersion(card.gameMin, filters.game, card.gameConstraint)) return false;
    if (!matchesVersion(card.loaderMin, filters.loader, card.loaderConstraint)) return false;

    if (filters.author !== 'all') {
        const wanted = filters.author.toLowerCase();
        if (!card.authors.some((author) => author.toLowerCase() === wanted)) return false;
    }

    if (filters.category !== 'all' && !card.categories.includes(filters.category)) return false;

    const query = filters.query.trim().toLowerCase();
    if (query && !card.search.toLowerCase().includes(query)) return false;

    return true;
}

/**
 * Returns a sorted copy of the cards.
 *
 * @param cards cards to sort
 * @param sort sort option
 * @returns sorted cards
 */
export function sortCards(cards: CatalogCardData[], sort: SortOption): CatalogCardData[] {
    const sorted = [...cards];

    switch (sort) {
        case 'name':
            sorted.sort((left, right) => NAME_COLLATOR.compare(left.name, right.name));
            break;
        case 'category':
            sorted.sort((left, right) => {
                const rank = categoryRank(left.categories[0] ?? '') - categoryRank(right.categories[0] ?? '');
                if (rank !== 0) return rank;
                return NAME_COLLATOR.compare(left.name, right.name)
                    || left.order - right.order;
            });
            break;
        case 'downloads':
            sorted.sort((left, right) => (right.downloads - left.downloads) || (left.order - right.order));
            break;
        case 'releases':
            sorted.sort((left, right) => (right.releases - left.releases) || (left.order - right.order));
            break;
        default:
            sorted.sort((left, right) => {
                if (left.updated && right.updated) {
                    if (left.updated !== right.updated) return left.updated > right.updated ? -1 : 1;
                    return left.order - right.order;
                }
                if (left.updated) return -1;
                if (right.updated) return 1;
                return left.order - right.order;
            });
    }

    return sorted;
}

function pick<T extends string>(value: string | null, allowed: readonly T[], fallback: T): T {
    return value && (allowed as readonly string[]).includes(value) ? value as T : fallback;
}

/**
 * Reads a positive, safe integer page number from a URL value.
 *
 * @param value raw page parameter
 * @returns requested page or the first page for invalid values
 */
export function parsePage(value: string | null): number {
    if (!value || !/^\d+$/.test(value)) return 1;
    const page = Number(value);
    return Number.isSafeInteger(page) && page > 0 ? page : 1;
}

/**
 * Clamps a page to the result count and describes its slice and controls.
 *
 * @param total number of matching results
 * @param pageSize selected number of results per page
 * @param requestedPage requested positive page number
 * @returns normalized pagination state with an exclusive slice end
 */
export function paginationState(total: number, pageSize: number, requestedPage: number) {
    const pages = Math.max(1, Math.ceil(total / pageSize));
    const page = Math.min(Math.max(1, requestedPage), pages);
    const start = (page - 1) * pageSize;
    return {
        page,
        pages,
        start,
        end: Math.min(start + pageSize, total),
        visible: total > DEFAULT_PAGE_SIZE,
        controls: pages > 1
    };
}

/**
 * Reads filters from URL search parameters, ignoring unknown values.
 *
 * @param params URL search parameters
 * @returns normalized filters
 */
export function parseFilters(params: URLSearchParams): CatalogFilters {
    return {
        query: params.get('q') ?? DEFAULT_FILTERS.query,
        side: pick(params.get('side'), SIDE_FILTERS, DEFAULT_FILTERS.side),
        sort: pick(params.get('sort'), SORT_OPTIONS, DEFAULT_FILTERS.sort),
        author: params.get('author') ?? DEFAULT_FILTERS.author,
        category: params.get('category') ?? DEFAULT_FILTERS.category,
        release: pick(params.get('release'), RELEASE_FILTERS, DEFAULT_FILTERS.release),
        fresh: pick(params.get('fresh'), FRESH_FILTERS, DEFAULT_FILTERS.fresh),
        game: params.get('game') ?? DEFAULT_FILTERS.game,
        loader: params.get('loader') ?? DEFAULT_FILTERS.loader
    };
}

/**
 * Serializes non-default filters into URL search parameters.
 *
 * @param filters active filters
 * @returns search parameters
 */
export function toSearchParams(filters: CatalogFilters): URLSearchParams {
    const params = new URLSearchParams();

    if (filters.query.trim()) params.set('q', filters.query.trim());
    if (filters.side !== DEFAULT_FILTERS.side) params.set('side', filters.side);
    if (filters.sort !== DEFAULT_FILTERS.sort) params.set('sort', filters.sort);
    if (filters.author !== DEFAULT_FILTERS.author) params.set('author', filters.author);
    if (filters.category !== DEFAULT_FILTERS.category) params.set('category', filters.category);
    if (filters.release !== DEFAULT_FILTERS.release) params.set('release', filters.release);
    if (filters.fresh !== DEFAULT_FILTERS.fresh) params.set('fresh', filters.fresh);
    if (filters.game !== DEFAULT_FILTERS.game) params.set('game', filters.game);
    if (filters.loader !== DEFAULT_FILTERS.loader) params.set('loader', filters.loader);

    return params;
}

/**
 * Checks whether no filters are active.
 *
 * @param filters active filters
 * @returns true when the catalog is in its default state
 */
export function isDefaultFilters(filters: CatalogFilters): boolean {
    return toSearchParams(filters).size === 0;
}
