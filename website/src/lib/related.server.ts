import { isRepository, type CatalogItem } from './catalog-shared';
import { categoriesOf } from './categories';

interface Candidate {
    item: CatalogItem;
    order: number;
    publishedAt: string;
    overlap: number;
}

interface CategoryGroup {
    categories: string[];
    candidates: Candidate[];
}

interface RelatedIndex {
    groups: CategoryGroup[];
    recommendations: Map<string, CatalogItem[]>;
    limit: number;
}

const relatedCache = new WeakMap<CatalogItem[], RelatedIndex>();
const trustedCache = new WeakMap<CatalogItem[], CatalogItem[]>();

function compare(left: Candidate, right: Candidate): number {
    return right.overlap - left.overlap
        || right.publishedAt.localeCompare(left.publishedAt)
        || left.order - right.order;
}

function retainBest(best: Candidate[], candidate: Candidate, limit: number): void {
    const position = best.findIndex((entry) => compare(candidate, entry) < 0);
    if (position < 0) {
        if (best.length < limit) best.push(candidate);
        return;
    }

    best.splice(position, 0, candidate);
    if (best.length > limit) best.pop();
}

function recommendationsFor(categories: string[], index: RelatedIndex): CatalogItem[] {
    const ownCategories = new Set(categories);
    const best: Candidate[] = [];

    for (const group of index.groups) {
        const overlap = group.categories.filter((category) => ownCategories.has(category)).length;
        if (overlap === 0) continue;

        for (const candidate of group.candidates) {
            retainBest(best, { ...candidate, overlap }, index.limit);
        }
    }

    return best.map((candidate) => candidate.item);
}

function createIndex(items: CatalogItem[]): RelatedIndex {
    const copiesById = new Map<string, number>();
    let maxCopies = 1;
    for (const item of items) {
        const copies = (copiesById.get(item.id) ?? 0) + 1;
        copiesById.set(item.id, copies);
        maxCopies = Math.max(maxCopies, copies);
    }

    // Four candidates suffice for unique IDs; retain extra room if an ID occurs more than once.
    const limit = 3 + maxCopies;
    const groups = new Map<string, CategoryGroup>();
    items.forEach((item, order) => {
        const categories = categoriesOf(item.plugin).sort();
        const key = categories.join(',');
        let group = groups.get(key);
        if (!group) {
            group = { categories, candidates: [] };
            groups.set(key, group);
        }
        retainBest(group.candidates, {
            item,
            order,
            publishedAt: String(item.latest?.publishedAt ?? ''),
            overlap: 0
        }, limit);
    });

    const index: RelatedIndex = {
        groups: [...groups.values()],
        recommendations: new Map(),
        limit
    };
    for (const [key, group] of groups) {
        index.recommendations.set(key, recommendationsFor(group.categories, index));
    }
    return index;
}

/**
 * Returns up to three plugins ranked by category overlap, release date and catalog order.
 * The supplied catalog and its entries must remain unchanged while cached.
 *
 * @param item plugin to find recommendations for, excluded by catalog ID
 * @param items immutable catalog snapshot
 * @returns matching catalog entries in recommendation order
 */
export function relatedPlugins(item: CatalogItem, items: CatalogItem[]): CatalogItem[] {
    let index = relatedCache.get(items);
    if (!index) {
        index = createIndex(items);
        relatedCache.set(items, index);
    }

    const categories = categoriesOf(item.plugin).sort();
    const key = categories.join(',');
    let recommendations = index.recommendations.get(key);
    if (!recommendations) {
        recommendations = recommendationsFor(categories, index);
        index.recommendations.set(key, recommendations);
    }
    return recommendations.filter((other) => other.id !== item.id).slice(0, 3);
}

/**
 * Returns entries with valid explicit repositories in their original catalog order.
 * The supplied catalog and entries must remain unchanged; callers must not mutate the shared result.
 *
 * @param items immutable catalog snapshot
 * @returns filtered array shared by calls with the same catalog array
 */
export function trustedCatalogItems(items: CatalogItem[]): CatalogItem[] {
    let trusted = trustedCache.get(items);
    if (!trusted) {
        trusted = items.filter((entry) => isRepository(entry.plugin.repo));
        trustedCache.set(items, trusted);
    }
    return trusted;
}
