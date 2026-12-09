import type { CatalogItem } from './catalog-shared';

export interface CategoryOption {
    key: string;
    labelKey: string;
    icon: string;
    count: number;
}

const DEFINITIONS: Array<Omit<CategoryOption, 'count'>> = [
    { key: 'chat', labelKey: 'category.chat', icon: 'message-square' },
    { key: 'ui', labelKey: 'category.ui', icon: 'layout-grid' },
    { key: 'gameplay', labelKey: 'category.gameplay', icon: 'gamepad' },
    { key: 'admin', labelKey: 'category.admin', icon: 'wrench' },
    { key: 'security', labelKey: 'category.security', icon: 'shield-check' },
    { key: 'performance', labelKey: 'category.performance', icon: 'zap' },
    { key: 'world', labelKey: 'category.world', icon: 'globe' },
    { key: 'items', labelKey: 'category.items', icon: 'package' },
    { key: 'library', labelKey: 'category.library', icon: 'code' },
    { key: 'example', labelKey: 'category.example', icon: 'code' },
    { key: 'other', labelKey: 'category.other', icon: 'circle-help' }
];

const KNOWN = new Set(DEFINITIONS.map((definition) => definition.key));
const ORDER = new Map(DEFINITIONS.map((definition, index) => [definition.key, index]));

function normalize(values: string[] | undefined): string[] {
    if (!Array.isArray(values)) return [];

    return [...new Set(
        values
            .map((value) => String(value).trim().toLowerCase())
            .filter((value) => KNOWN.has(value))
    )];
}

/**
 * Returns the category keys declared by a plugin.
 *
 * Categories come from the plugin module's `categories.txt`. An empty list
 * means the plugin has no categories and should not show a category badge.
 *
 * @param plugin plugin manifest
 * @returns category keys
 */
export function categoriesOf(plugin: { categories?: string[] }): string[] {
    return normalize(plugin.categories);
}

/**
 * Returns the display definition of a category.
 *
 * @param key category key
 * @returns definition or undefined
 */
export function categoryDefinition(key: string) {
    return DEFINITIONS.find((definition) => definition.key === key);
}

/**
 * Returns the canonical sort position of a category key.
 *
 * Unknown or missing categories sort after all known categories.
 *
 * @param key category key
 * @returns zero-based rank
 */
export function categoryRank(key: string): number {
    return ORDER.get(key) ?? Number.MAX_SAFE_INTEGER;
}

/**
 * Returns categories that have at least one plugin, with counts.
 *
 * @param items catalog items
 * @returns available categories
 */
export function availableCategories(items: CatalogItem[]): CategoryOption[] {
    const counts = new Map<string, number>();

    for (const item of items) {
        for (const key of categoriesOf(item.plugin)) {
            counts.set(key, (counts.get(key) ?? 0) + 1);
        }
    }

    return DEFINITIONS
        .filter((definition) => (counts.get(definition.key) ?? 0) > 0)
        .map((definition) => ({ ...definition, count: counts.get(definition.key) ?? 0 }));
}
