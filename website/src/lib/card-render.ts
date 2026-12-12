import {
    accentOf,
    formatAuthors,
    formatDate,
    formatDownloads,
    freshnessOf,
    minimumVersion,
    pluginRepo,
    pluginRoute,
    repoLabel,
    repoUrl,
    sideOf,
    taglineOf,
    versionOf,
    type CatalogItem
} from './catalog-shared';
import { categoriesOf, categoryDefinition } from './categories';
import { esc } from './html';
import { localePath, type Lang, type Translator } from './locales';
import { iconMarkup } from './icons';

const MAX_VISIBLE_BADGES = 3;

/**
 * Options that control optional card content.
 */
export interface CardRenderOptions {
    /**
     * Whether freshness badges may be rendered.
     *
     * Static HTML passes false so cached pages never contain stale
     * "New"/"Updated" badges. The browser render keeps the default.
     */
    freshness?: boolean;
}

/**
 * Builds the lowercase search corpus used by the catalog search.
 *
 * @param item catalog item
 * @param t active translator
 * @returns normalized search text
 */
export function pluginSearchText(item: CatalogItem, t: Translator): string {
    const plugin = item.plugin;
    const metadata = plugin.metadata ?? {};
    const authors = Array.isArray(metadata.authors) ? metadata.authors : [];
    const categories = categoriesOf(plugin);

    return [
        plugin.name,
        item.id,
        taglineOf(plugin),
        ...authors,
        String(metadata.license ?? ''),
        repoLabel(pluginRepo(item)),
        ...categories.map((key) => t(categoryDefinition(key)?.labelKey ?? 'category.other'))
    ].join(' ').toLowerCase();
}

/**
 * Renders a plugin card as HTML.
 *
 * The same template is used by Astro at build time and by the catalog client
 * when it renders filtered or paginated results.
 *
 * @param item catalog item
 * @param lang interface language
 * @param order original item order for the entrance animation
 * @param t active translator
 * @param options optional render flags
 * @returns safe card markup
 */
export function renderPluginCard(
    item: CatalogItem,
    lang: Lang,
    order: number,
    t: Translator,
    options: CardRenderOptions = {}
): string {
    const plugin = item.plugin;
    const repository = pluginRepo(item);
    const metadata = plugin.metadata ?? {};
    const authors = Array.isArray(metadata.authors) ? metadata.authors : [];
    const side = sideOf(plugin);
    const accent = accentOf(plugin);
    const version = versionOf(item.latest);
    const updated = item.latest ? formatDate(item.latest.publishedAt, lang) : null;
    const updatedTitle = updated ?? '';
    const license = String(metadata.license ?? '');
    const fresh = options.freshness === false ? null : freshnessOf(item);
    const categories = categoriesOf(plugin);
    const categoryBadges = categories
        .map((key) => categoryDefinition(key))
        .filter((definition) => Boolean(definition))
        .map((definition) => ({
            label: t(definition!.labelKey),
            icon: definition!.icon,
            variant: 'muted'
        }));
    const href = localePath(lang, pluginRoute(item));
    const iconUrl = /^https?:\/\//i.test(plugin.icon ?? '') ? plugin.icon : null;
    const searchText = pluginSearchText(item, t);

    const sideIcon = side === 'client' ? 'monitor' : side === 'server' ? 'server' : side === 'both' ? 'layers' : 'circle-help';
    const sideVariant = side === 'other' ? 'muted' : side;
    const gameMin = minimumVersion(item, 'project-zomboid');
    const loaderMin = minimumVersion(item, 'avrix-loader');

    const badges = [
        { label: t(`side.${side}`), icon: sideIcon, variant: sideVariant },
        ...categoryBadges,
        ...(fresh ? [{
            label: t(fresh === 'new' ? 'catalog.new' : 'catalog.updated'),
            icon: fresh === 'new' ? 'sparkles' : 'refresh-cw',
            variant: fresh
        }] : []),
        ...(item.latest?.prerelease ? [{
            label: t('catalog.preRelease'),
            icon: 'clock',
            variant: 'muted'
        }] : [])
    ];
    const visibleBadges = badges.slice(0, MAX_VISIBLE_BADGES);
    const hiddenBadges = badges.slice(MAX_VISIBLE_BADGES);

    const badge = (variant: string, icon: string, label: string): string => (
        `<span class="badge badge-${esc(variant)}">${iconMarkup(icon, 'size-3')}<span>${esc(label)}</span></span>`
    );

    const meta = (icon: string, label: string, value: string, title: string, numeric = false, relativeDate?: string): string => (
        `<div><dt class="flex items-center gap-1.5 text-[0.68rem] font-bold uppercase tracking-wider text-subtle">${iconMarkup(icon, 'size-3')}<span>${esc(label)}</span></dt><dd class="mt-0.5 truncate font-semibold${numeric ? ' tabular-nums' : ''}"${relativeDate ? ` data-relative-date="${esc(relativeDate)}"` : ''} title="${esc(title)}">${esc(value)}</dd></div>`
    );

    const download = item.jar && item.latest
        ? `<a class="btn btn-primary btn-sm min-w-0 flex-1" href="${esc(item.jar.url)}" download>${iconMarkup('download', 'size-4')}<span class="inline-flex items-center gap-1.5"><span>${esc(t('common.download'))}</span>${version ? `<span class="text-[0.72em] font-medium opacity-75">v${esc(version)}</span>` : ''}</span></a>`
        : `<span class="btn btn-secondary btn-sm min-w-0 flex-1 cursor-not-allowed opacity-60" aria-disabled="true">${iconMarkup('clock', 'size-4')}<span class="inline-flex items-center gap-1.5"><span>${esc(t('catalog.noRelease'))}</span></span></span>`;

    return `
<article
    class="card group"
    style="--accent: ${esc(accent)}; --order: ${order}"
    data-card
    data-order="${order}"
    data-name="${esc(plugin.name)}"
    data-search="${esc(searchText)}"
    data-side="${esc(side)}"
    data-released="${item.latest ? 'true' : 'false'}"
    data-authors="${esc(authors.join('|').toLowerCase())}"
    data-categories="${esc(categories.join('|'))}"
    data-game-min="${esc(gameMin)}"
    data-loader-min="${esc(loaderMin)}"
    data-updated="${esc(item.latest?.publishedAt ?? '')}"
    data-downloads="${item.totalDownloads}"
    data-releases="${item.releases.length}"
>
    <div class="card__head flex items-start gap-3.5">
        <span
            class="card__icon relative grid size-12 shrink-0 place-items-center overflow-hidden rounded-2xl border text-lg font-extrabold"
            style="border-color: color-mix(in srgb, ${esc(accent)} 35%, transparent); background: color-mix(in srgb, ${esc(accent)} 14%, transparent); color: ${esc(accent)}"
            aria-hidden="true"
        >
            ${esc(String(plugin.glyph || plugin.name || '?').charAt(0).toUpperCase())}
            ${iconUrl ? `<img class="absolute inset-0 size-full object-cover" src="${esc(iconUrl)}" alt="" loading="lazy" decoding="async" onerror="this.remove()">` : ''}
        </span>

        <div class="card__title min-w-0 flex-1">
            <h3 class="card__name truncate text-[1.05rem] font-bold leading-snug tracking-tight">
                <a class="after:absolute after:inset-0 after:content-['']" href="${esc(href)}">${esc(plugin.name)}</a>
            </h3>
            <div class="card__badges mt-1.5 flex flex-wrap gap-1.5">
                ${visibleBadges.map((entry) => badge(entry.variant, entry.icon, entry.label)).join('')}
                ${hiddenBadges.length > 0
                    ? `<span class="badge badge-muted" title="${esc(hiddenBadges.map((entry) => entry.label).join(', '))}">+${hiddenBadges.length}</span>`
                    : ''}
            </div>
        </div>
    </div>

    <p class="card__tagline line-clamp-3 text-sm leading-relaxed text-muted">${esc(taglineOf(plugin))}</p>

    <a
        class="card__source relative z-10 -mt-1 inline-flex items-center gap-1.5 text-xs text-subtle transition-colors hover:text-accent"
        href="${esc(repoUrl(repository))}"
        target="_blank"
        rel="noopener noreferrer"
        title="${esc(t('detail.source'))}"
    >
        ${iconMarkup('github', 'size-3.5')}
        <span class="truncate">${esc(repoLabel(repository))}</span>
    </a>

    <dl class="card__meta mt-auto grid grid-cols-2 gap-x-4 gap-y-3 border-t border-line pt-4 text-sm">
        ${meta('user', t('common.author'), formatAuthors(authors) || '—', authors.join(', '))}
        ${meta('tag', t('common.version'), version ? `v${version}` : (item.latest?.tag ?? '—'), version ? `v${version}` : (item.latest?.tag ?? ''), true)}
        ${meta('badge-check', t('common.license'), license || '—', license)}
        ${meta('calendar', t('common.updated'), updated ?? '—', updatedTitle, false, item.latest?.publishedAt)}
        ${meta('download', t('common.downloads'), formatDownloads(item.totalDownloads, lang), String(item.totalDownloads), true)}
        ${meta('list-ordered', t('common.releases'), String(item.releases.length), String(item.releases.length), true)}
    </dl>

    <div class="card__actions relative z-10 flex flex-wrap gap-2">
        ${download}
        <a class="btn btn-secondary btn-sm min-w-0 flex-1" href="${esc(href)}">
            <span class="inline-flex items-center gap-1.5"><span>${esc(t('common.details'))}</span></span>
            ${iconMarkup('arrow-right', 'size-4')}
        </a>
    </div>
</article>`.trim();
}
