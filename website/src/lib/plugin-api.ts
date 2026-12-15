import {
    isRepository,
    repoUrl,
    sideOf,
    versionOf,
    type CatalogItem
} from './catalog-shared';
import { readmePreview } from './plugin-text';

/**
 * Projects a catalog item into the public summary used by the v1 plugins list.
 *
 * Only explicitly selected fields are exposed: plugin identity, side, latest version,
 * prerelease flag and the latest JAR download metadata.
 *
 * @param item catalog item from the public snapshot
 * @returns locale-independent plugin summary
 */
export function pluginSummary(item: CatalogItem) {
    const plugin = item.plugin;
    const latest = item.latest;
    const jar = item.jar;

    return {
        id: item.id,
        name: plugin.name,
        side: sideOf(plugin),
        version: versionOf(latest ? { ...latest, assets: jar ? [jar] : [] } : null) || null,
        prerelease: latest?.prerelease ?? null,
        jar: jar ? {
            name: jar.name,
            size: jar.size,
            url: jar.url,
            sha256: jar.sha256 ?? null
        } : null
    };
}

function projectDependencies(item: CatalogItem): Record<string, string> | null {
    const plugin = item.plugin;
    const latest = item.latest;

    if (!latest || plugin.metadataRef !== latest.tag) return null;

    const raw: unknown = plugin.metadata?.dependencies;
    if (raw === undefined) return {};
    if (typeof raw === 'string') return /^\{\s*\}$/.test(raw) ? {} : null;
    if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return null;

    const entries = Object.entries(raw);
    if (!entries.every(([, value]) => typeof value === 'string')) return null;

    return Object.fromEntries(entries) as Record<string, string>;
}

/**
 * Projects a catalog item into the public detail used by the v1 plugin endpoint.
 *
 * Only explicitly selected fields are exposed. `dependencies` is null when there is no
 * latest release, when the plugin metadata does not correspond to the latest release
 * (`metadataRef` does not match the latest release tag), or when the metadata declares
 * dependencies in an unsupported format that cannot be represented as a string map. It
 * is an empty object when the metadata matches the latest release and declares no
 * dependencies (missing value or an empty `{}` string), otherwise the dependency map.
 *
 * @param item catalog item from the public snapshot
 * @returns locale-independent plugin summary with detail metadata
 */
export function pluginDetails(item: CatalogItem) {
    const plugin = item.plugin;
    const latest = item.latest;

    return {
        ...pluginSummary(item),
        pluginId: plugin.metadata?.id ?? null,
        description: readmePreview(item) || null,
        authors: Array.isArray(plugin.metadata?.authors) ? plugin.metadata.authors : [],
        license: plugin.metadata?.license ?? null,
        categories: plugin.categories ?? [],
        icon: plugin.icon || null,
        repository: isRepository(plugin.repo) ? repoUrl(plugin.repo) : null,
        tag: latest?.tag ?? null,
        publishedAt: latest?.publishedAt ?? null,
        releaseUrl: latest?.htmlUrl ?? null,
        dependencies: projectDependencies(item)
    };
}
