import {
    compatibilityLabel, formatBytes, formatConstraint, repoLabel, sameRepo, satisfiesConstraint, versionOf,
    type CatalogItem
} from './catalog-shared';
import type { Lang } from './locales';

interface Dependency {
    id: string;
    constraint: string;
    item?: CatalogItem;
}

interface CatalogCache {
    byId: Map<string, CatalogItem[]>;
    resolved: WeakMap<CatalogItem, Dependency[]>;
}

const catalogCaches = new WeakMap<CatalogItem[], CatalogCache>();

function identity(item: CatalogItem): string {
    return item.plugin.metadata?.id || item.plugin.id || item.id;
}

function catalogCache(items: CatalogItem[]): CatalogCache {
    const cached = catalogCaches.get(items);
    if (cached) return cached;

    const byId = new Map<string, CatalogItem[]>();
    for (const item of items) {
        const id = identity(item);
        const candidates = byId.get(id) ?? [];
        candidates.push(item);
        byId.set(id, candidates);
    }
    const cache: CatalogCache = { byId, resolved: new WeakMap() };
    catalogCaches.set(items, cache);
    return cache;
}

/**
 * Indexes exact catalog names by declared plugin ID, omitting every ambiguous ID.
 *
 * @param items complete catalog to index once before rendering
 * @returns unambiguous dependency names without inferred labels
 */
export function dependencyNames(items: CatalogItem[]): ReadonlyMap<string, string> {
    const names = new Map<string, string>();
    const collisions = new Set<string>();
    for (const item of items) {
        const id = item.plugin.metadata?.id ?? item.plugin.id;
        if (!id || collisions.has(id)) continue;
        if (names.has(id)) {
            names.delete(id);
            collisions.add(id);
        } else {
            names.set(id, item.plugin.name);
        }
    }
    return names;
}

/**
 * Resolves required plugin JARs in installation order, retaining unresolved requirements by ID.
 * The catalog snapshot and returned cached results must be treated as immutable.
 *
 * @param item plugin whose exact metadata determines its requirements
 * @param items immutable catalog array used to resolve those requirements
 * @returns required plugins cached by catalog array and plugin object
 */
export function pluginDependencies(item: CatalogItem, items: CatalogItem[]): Dependency[] {
    const cache = catalogCache(items);
    const cached = cache.resolved.get(item);
    if (cached) return cached;
    const requirements = new Map<string, Set<string>>();
    const selections = new Map<string, CatalogItem | undefined>();
    const visited = new Set<CatalogItem>([item]);
    const order: string[] = [];

    function resolve(id: string, parent: CatalogItem): CatalogItem | undefined {
        const candidates = cache.byId.get(id) ?? [];
        const local = candidates.filter((candidate) => sameRepo(candidate.plugin.repo, parent.plugin.repo));
        const matches = local.length ? local : candidates;
        return matches.length === 1 ? matches[0] : undefined;
    }

    function visit(parent: CatalogItem) {
        for (const [id, value] of Object.entries(parent.plugin.metadata?.dependencies ?? {})) {
            if (id === identity(item) || id === item.id || id === 'avrix-loader'
                || id === 'project-zomboid' || id === 'java') continue;
            const child = resolve(id, parent);
            const constraints = requirements.get(id);
            if (constraints) {
                constraints.add(value.trim());
                if (selections.get(id) !== child) selections.set(id, undefined);
            } else {
                requirements.set(id, new Set([value.trim()]));
                selections.set(id, child);
            }
            if (child && !visited.has(child)) {
                visited.add(child);
                visit(child);
            }
            if (!constraints) order.push(id);
        }
    }

    visit(item);
    const result = order.map((id) => {
        const candidate = selections.get(id);
        const constraints = [...requirements.get(id)!];
        const compatible = candidate?.jar && candidate.latest
            && constraints.every((value) => satisfiesConstraint(versionOf(candidate.latest), value));
        return { id, constraint: constraints.join(', '), item: compatible ? candidate : undefined };
    });
    cache.resolved.set(item, result);
    return result;
}

/**
 * Projects download options only for selected plugins, resolving dependencies from the full catalog.
 *
 * @param items immutable complete catalog snapshot
 * @param lang locale used to format file sizes for this call
 * @param anyVersion localized label for explicitly unrestricted compatibility
 * @param selected plugins to project in their requested order, defaulting to the entire catalog
 * @returns localized download options without caching locale-dependent strings
 */
export function downloadOptions(
    items: CatalogItem[],
    lang: Lang,
    anyVersion: string,
    selected: CatalogItem[] = items
) {
    const constraint = (value?: string) => formatConstraint(value, anyVersion);
    return selected.flatMap((item) => {
        if (!item.jar || !item.latest) return [];
        return [{
            id: item.id,
            title: `${item.plugin.name}${versionOf(item.latest) ? ` v${versionOf(item.latest)}` : ''}`,
            file: `${item.jar.name} · ${formatBytes(item.jar.size, lang)}`,
            url: item.jar.url,
            source: repoLabel(item.plugin.repo),
            game: compatibilityLabel(item, 'project-zomboid', anyVersion),
            loader: compatibilityLabel(item, 'avrix-loader', anyVersion),
            libraries: pluginDependencies(item, items).map(({ id, constraint: value, item: library }) => ({
                name: `${library?.plugin.name ?? id}${library ? ` v${versionOf(library.latest)}` : ''} · ${value.split(', ').map(constraint).join(', ')}`,
                file: library?.jar && `${library.jar.name} · ${formatBytes(library.jar.size, lang)}`,
                url: library?.jar?.url,
                source: library && repoLabel(library.plugin.repo)
            }))
        }];
    });
}
