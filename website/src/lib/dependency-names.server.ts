import type { CatalogItem } from './catalog';
import { dependencyNames } from './dependencies';

const cache = new WeakMap<CatalogItem[], ReadonlyMap<string, string>>();

/**
 * Resolves dependency names once per catalog items array during the server build.
 *
 * @param items shared catalog snapshot items
 * @returns cached dependency display names
 */
export function cachedDependencyNames(items: CatalogItem[]): ReadonlyMap<string, string> {
    const cached = cache.get(items);
    if (cached) return cached;

    const names = dependencyNames(items);
    cache.set(items, names);
    return names;
}
