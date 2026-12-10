import { localeTag, type Lang } from './locales';

export interface Repository {
    owner: string;
    name: string;
}

export interface ReleaseAsset {
    name: string;
    size: number;
    downloads: number;
    url: string;
    sha256?: string;
    digest?: string;
}

export interface Release {
    tag: string;
    name: string;
    body: string;
    publishedAt: string;
    prerelease: boolean;
    htmlUrl: string;
    assets: ReleaseAsset[];
}

export interface PluginMetadata {
    dependencies?: Record<string, string>;
    authors?: string[];
    license?: string;
    description?: string;
    name?: string;
    id?: string;
    environment?: string;
    [key: string]: unknown;
}

export interface ReadmeSection {
    title: string;
    markdown: string;
}

export interface PluginInfo {
    intro?: string;
    sections?: ReadmeSection[];
}

export interface Plugin {
    id: string;
    name: string;
    source?: string | null;
    side?: string;
    glyph?: string;
    color?: string;
    tagline?: string;
    description?: string;
    images?: string[];
    videos?: string[];
    categories?: string[];
    metadata?: PluginMetadata;
    info?: PluginInfo;
    repo?: Repository | null;
    icon?: string;
}

export interface CatalogItem {
    id: string;
    plugin: Plugin;
    releases: Release[];
    latest: Release | null;
    jar: ReleaseAsset | null;
    downloads: number;
    totalDownloads: number;
}

export interface ExternalRelease {
    version: string;
    url: string;
}

export interface SnapshotStats {
    plugins: number;
    releases: number;
    downloads: number;
}

export interface Snapshot {
    generatedAt?: string;
    repo: Repository;
    sources: string[];
    items: CatalogItem[];
    stats: SnapshotStats;
    externals?: {
        loader?: ExternalRelease | null;
    };
}

export const DEFAULT_REPO: Repository = { owner: 'Brov3r', name: 'AvrixPlugins' };

const SIDES = ['client', 'server', 'both'] as const;
export type Side = (typeof SIDES)[number] | 'other';

/**
 * Returns the route of a plugin detail page relative to the locale root.
 *
 * @param item catalog item
 * @returns route such as plugins/example/
 */
export function pluginRoute(item: CatalogItem): string {
    return `plugins/${encodeURIComponent(item.id)}/`;
}

/**
 * Returns a known side identifier for styling.
 *
 * @param plugin plugin manifest
 * @returns client, server, both or other
 */
export function sideOf(plugin: Plugin): Side {
    return SIDES.includes(plugin.side as (typeof SIDES)[number])
        ? plugin.side as Side
        : 'other';
}

/**
 * Returns a safe accent color for a plugin.
 *
 * @param plugin plugin manifest
 * @returns hex color
 */
export function accentOf(plugin: Plugin): string {
    const color = String(plugin.color ?? '');
    return /^#[0-9a-f]{3,8}$/i.test(color) ? color : '#ff5c4d';
}

/**
 * Returns the short description of a plugin.
 *
 * @param plugin plugin manifest
 * @returns human-readable description
 */
export function taglineOf(plugin: Plugin): string {
    return plugin.metadata?.description
        || plugin.tagline
        || plugin.description
        || plugin.info?.intro
        || '';
}

/**
 * Returns the repository that hosts a plugin.
 *
 * @param item catalog item
 * @returns repository
 */
export function pluginRepo(item: CatalogItem): Repository {
    return item.plugin.repo ?? DEFAULT_REPO;
}

/**
 * Builds a GitHub repository URL.
 *
 * @param repo repository
 * @returns web URL
 */
export function repoUrl(repo: Repository): string {
    return `https://github.com/${repo.owner}/${repo.name}`;
}

/**
 * Builds a GitHub license URL.
 *
 * @param repo repository
 * @returns web URL
 */
export function licenseUrl(repo: Repository): string {
    return `${repoUrl(repo)}/blob/main/LICENSE`;
}

/**
 * Builds a URL to a path inside a repository.
 *
 * @param repo repository
 * @param path repository-relative path
 * @returns web URL
 */
export function sourceUrl(repo: Repository, path: string): string {
    return `${repoUrl(repo)}/tree/main/${path}`;
}

/**
 * Builds a URL to a raw file in a repository.
 *
 * @param repo repository
 * @param path repository-relative path
 * @returns raw content URL
 */
export function rawUrl(repo: Repository, path: string): string {
    return `https://raw.githubusercontent.com/${repo.owner}/${repo.name}/HEAD/${path}`;
}

/**
 * Formats a repository as owner/name.
 *
 * @param repo repository
 * @returns short label
 */
export function repoLabel(repo: Repository | null | undefined): string {
    return repo ? `${repo.owner}/${repo.name}` : '';
}

/**
 * Checks whether two repositories identify the same GitHub repository.
 *
 * @param left first repository
 * @param right second repository
 * @returns true when both point to the same repository
 */
export function sameRepo(left: Repository | null | undefined, right: Repository | null | undefined): boolean {
    if (!left || !right) return false;

    return left.owner.toLowerCase() === right.owner.toLowerCase()
        && left.name.toLowerCase() === right.name.toLowerCase();
}

function isJarAsset(name: string): boolean {
    return /\.jar$/i.test(name) && !/-(sources|javadoc)\.jar$/i.test(name);
}

/**
 * Extracts a version from a release tag or JAR name.
 *
 * @param release release
 * @returns version without a leading v, or an empty string
 */
export function versionOf(release: Release | null | undefined): string {
    if (!release) return '';

    const pattern = /(\d+(?:\.\d+){0,3}(?:-[0-9A-Za-z][0-9A-Za-z.-]*)?)/;
    const tag = release.tag.split('/').filter(Boolean).pop() ?? '';
    const fromTag = pattern.exec(tag);
    if (fromTag) return fromTag[1];

    const jar = release.assets.find((asset) => isJarAsset(asset.name));
    const fromJar = jar ? pattern.exec(jar.name) : null;

    return fromJar ? fromJar[1] : '';
}

/**
 * Extracts the first numeric version from a dependency constraint.
 *
 * @param value constraint such as >=2.6.0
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

/**
 * Checks whether a version satisfies a minimum requirement.
 *
 * @param version selected version
 * @param minimum minimum required version
 * @returns true when version is at least the minimum
 */
export function versionAtLeast(version: string, minimum: string): boolean {
    return compareVersions(version, minimum) >= 0;
}

/**
 * Formats a date for the active language.
 *
 * @param value ISO timestamp
 * @param lang interface language
 * @returns localized date or an em dash
 */
export function formatDate(value: string | null | undefined, lang: Lang): string {
    if (!value) return '—';

    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return '—';

    return new Intl.DateTimeFormat(localeTag(lang), {
        day: 'numeric',
        month: 'short',
        year: 'numeric'
    }).format(date);
}

/**
 * Formats a date relative to now, falling back to an absolute date after a
 * month.
 *
 * @param value ISO timestamp
 * @param lang interface language
 * @returns localized relative date or an em dash
 */
export function formatRelativeDate(value: string | null | undefined, lang: Lang): string {
    if (!value) return '—';

    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return '—';

    const difference = date.getTime() - Date.now();
    const absolute = Math.abs(difference);
    const locale = localeTag(lang);
    const relative = new Intl.RelativeTimeFormat(locale, { numeric: 'auto' });

    if (absolute < 60_000) return relative.format(0, 'second');
    if (absolute < 3_600_000) return relative.format(Math.round(difference / 60_000), 'minute');
    if (absolute < 86_400_000) return relative.format(Math.round(difference / 3_600_000), 'hour');
    if (absolute < 604_800_000) return relative.format(Math.round(difference / 86_400_000), 'day');
    if (absolute < 2_592_000_000) return relative.format(Math.round(difference / 604_800_000), 'week');

    return formatDate(value, lang);
}

/**
 * Formats a counter with compact notation.
 *
 * @param value counter value
 * @param lang interface language
 * @returns localized compact number
 */
export function formatNumber(value: number, lang: Lang): string {
    return new Intl.NumberFormat(localeTag(lang), {
        notation: 'compact',
        maximumFractionDigits: 1
    }).format(Number(value) || 0);
}

/**
 * Formats a download counter, keeping exact values below 10 000 and using
 * compact suffixes above that.
 *
 * @param value download count
 * @param lang interface language
 * @returns formatted count
 */
export function formatDownloads(value: number, lang: Lang): string {
    const number = Number(value) || 0;
    const locale = localeTag(lang);

    if (Math.abs(number) < 10_000) {
        return new Intl.NumberFormat(locale, { maximumFractionDigits: 0 }).format(number);
    }

    return new Intl.NumberFormat(locale, {
        notation: 'compact',
        maximumFractionDigits: 1
    }).format(number);
}

/**
 * Formats a byte count for the active language.
 *
 * @param value size in bytes
 * @param lang interface language
 * @returns localized size such as 1.2 MB
 */
export function formatBytes(value: number, lang: Lang): string {
    const bytes = Number(value) || 0;
    if (bytes < 1024) return `${bytes} B`;

    const units = ['KB', 'MB', 'GB'];
    let size = bytes;
    let index = -1;

    do {
        size /= 1024;
        index += 1;
    } while (size >= 1024 && index < units.length - 1);

    const formatted = new Intl.NumberFormat(localeTag(lang), { maximumFractionDigits: 1 }).format(size);
    return `${formatted} ${units[index]}`;
}

/**
 * Formats authors for compact display.
 *
 * @param authors author names
 * @returns compact label or an empty string
 */
export function formatAuthors(authors: string[] | undefined): string {
    if (!Array.isArray(authors) || authors.length === 0) return '';
    if (authors.length === 1) return authors[0];

    return `${authors[0]} +${authors.length - 1}`;
}

/**
 * Returns the latest JAR asset of a catalog item.
 *
 * @param item catalog item
 * @returns JAR asset or null
 */
export function jarOf(item: CatalogItem): ReleaseAsset | null {
    return item.jar ?? null;
}

/**
 * Returns the dependency minimum versions for a plugin.
 *
 * @param item catalog item
 * @param dependency dependency identifier
 * @returns version string or an empty string
 */
export function minimumVersion(item: CatalogItem, dependency: string): string {
    return extractVersion(item.plugin.metadata?.dependencies?.[dependency]);
}

/**
 * Collects unique authors across the catalog.
 *
 * @param items catalog items
 * @returns sorted authors
 */
export function uniqueAuthors(items: CatalogItem[]): string[] {
    const authors = new Set<string>();

    for (const item of items) {
        for (const author of item.plugin.metadata?.authors ?? []) {
            if (author) authors.add(author);
        }
    }

    return [...authors].sort((left, right) => left.localeCompare(right, undefined, { sensitivity: 'base' }));
}

/**
 * Collects unique minimum versions for a dependency across the catalog.
 *
 * @param items catalog items
 * @param dependency dependency identifier
 * @returns versions sorted newest first
 */
export function uniqueVersions(items: CatalogItem[], dependency: string): string[] {
    const versions = new Set<string>();

    for (const item of items) {
        const version = minimumVersion(item, dependency);
        if (version) versions.add(version);
    }

    return [...versions].sort((left, right) => compareVersions(right, left));
}

/**
 * Counts catalog items by side.
 *
 * @param items catalog items
 * @returns counts keyed by side
 */
export function sideCounts(items: CatalogItem[]): Record<'all' | Side, number> {
    const counts: Record<'all' | Side, number> = {
        all: items.length,
        client: 0,
        server: 0,
        both: 0,
        other: 0
    };

    for (const item of items) {
        const side = sideOf(item.plugin);

        if (side === 'client' || side === 'both') counts.client += 1;
        if (side === 'server' || side === 'both') counts.server += 1;
        if (side === 'both') counts.both += 1;
        if (side === 'other') counts.other += 1;
    }

    return counts;
}

/**
 * Returns a freshness badge kind for a release published within the last week.
 *
 * @param publishedAt ISO timestamp of the latest release
 * @param releaseCount number of releases in the catalog item
 * @param now current timestamp used for the age check
 * @returns new, updated or null
 */
export function freshnessFrom(
    publishedAt: string | null | undefined,
    releaseCount: number,
    now = Date.now()
): 'new' | 'updated' | null {
    if (!publishedAt) return null;

    const date = new Date(publishedAt);
    if (Number.isNaN(date.getTime())) return null;

    const age = now - date.getTime();
    if (age < 0 || age > 7 * 24 * 60 * 60 * 1000) return null;

    return releaseCount <= 1 ? 'new' : 'updated';
}

/**
 * Returns a freshness badge kind for recently published releases.
 *
 * @param item catalog item
 * @returns new, updated or null
 */
export function freshnessOf(item: CatalogItem): 'new' | 'updated' | null {
    return freshnessFrom(item.latest?.publishedAt, item.releases.length);
}

/**
 * Extracts the plugin prefix used by a repository release query.
 *
 * @param item catalog item
 * @returns query string or an empty string
 */
export function releaseQuery(item: CatalogItem): string {
    const parts = (item.latest?.tag ?? '').split('/').filter(Boolean);
    return parts.length >= 2 ? parts[parts.length - 2] : '';
}

/**
 * Builds a releases page URL filtered to the plugin when possible.
 *
 * @param item catalog item
 * @returns GitHub releases URL
 */
export function releasesUrlFor(item: CatalogItem): string {
    const base = `${repoUrl(pluginRepo(item))}/releases`;
    const query = releaseQuery(item);

    return query ? `${base}?q=${encodeURIComponent(query)}` : base;
}

/**
 * Formats a dependency constraint for display.
 *
 * @param value constraint such as >=2.6.0
 * @param anyLabel label for an unrestricted constraint
 * @returns formatted constraint
 */
export function formatConstraint(value: unknown, anyLabel: string): string {
    const text = String(value ?? '').trim();
    if (!text || text === '*') return anyLabel;

    const atLeast = /^>=\s*(.+)$/.exec(text);
    return atLeast ? `${atLeast[1]}+` : text;
}
