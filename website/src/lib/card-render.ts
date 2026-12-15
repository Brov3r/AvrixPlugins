import {
    accentOf,
    compatibilityLabel,
    formatAuthors,
    formatConstraint,
    formatDate,
    formatDownloads,
    freshnessOf,
    isRepository,
    minimumVersion,
    pluginRoute,
    releaseCount,
    repoLabel,
    repoUrl,
    sideOf,
    versionOf,
    type CatalogItem
} from './catalog-shared';
import { categoriesOf, categoryDefinition } from './categories';
import { esc } from './html';
import { localePath, type Lang, type Translator } from './locales';
import { iconMarkup } from './icons';
import { isOfficialPlugin, readmeIntro, readmePreview } from './plugin-text';

const MAX_VISIBLE_CATEGORIES = 2;

/**
 * Options that control optional card content.
 */
export interface CardRenderOptions {
    /**
     * Whether freshness badges may be rendered.
     *
     * Static HTML passes false to emit a hidden placeholder instead of a
     * time-sensitive badge. The browser render keeps the default.
     */
    freshness?: boolean;

    /**
     * Exact dependency names from catalog metadata, keyed by plugin ID.
     */
    dependencyNames?: ReadonlyMap<string, string>;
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
        readmePreview(item),
        ...authors,
        String(metadata.license ?? ''),
        isRepository(plugin.repo) ? repoLabel(plugin.repo) : '',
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
    const repository = isRepository(plugin.repo) ? plugin.repo : null;
    const metadata = plugin.metadata ?? {};
    const authors = Array.isArray(metadata.authors) ? metadata.authors : [];
    const side = sideOf(plugin);
    const accent = accentOf(plugin);
    const version = versionOf(item.latest);
    const updated = item.latest ? formatDate(item.latest.publishedAt, lang) : null;
    const license = String(metadata.license ?? '');
    const count = releaseCount(item);
    const fresh = options.freshness === false ? null : freshnessOf(item);
    const official = isOfficialPlugin(item);
    const dependencies = metadata.dependencies ?? {};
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
    const glyph = esc(String(plugin.glyph || plugin.name || '?').charAt(0).toUpperCase());
    const intro = readmePreview(item);
    const searchText = pluginSearchText(item, t);

    const sideIcon = side === 'client' ? 'monitor' : side === 'server' ? 'server' : side === 'both' ? 'layers' : 'circle-help';
    const sideVariant = side === 'other' ? 'muted' : side;
    const gameMin = minimumVersion(item, 'project-zomboid');
    const loaderMin = minimumVersion(item, 'avrix-loader');

    const badges = [
        { label: t(`side.${side}`), icon: sideIcon, variant: sideVariant },
        ...categoryBadges.slice(0, MAX_VISIBLE_CATEGORIES)
    ];
    const hiddenCategories = categoryBadges.slice(MAX_VISIBLE_CATEGORIES);

    const badge = (variant: string, icon: string, label: string): string => (
        `<span class="badge badge-${esc(variant)}">${iconMarkup(icon, 'size-3')}<span>${esc(label)}</span></span>`
    );

    const meta = (icon: string, label: string, value: string, title: string, numeric = false, relativeDate?: string): string => (
        `<div><dt>${iconMarkup(icon, 'size-3')}<span>${esc(label)}</span></dt><dd${numeric ? ' class="tabular-nums"' : ''}${relativeDate ? ` data-relative-date="${esc(relativeDate)}"` : ''} title="${esc(title)}">${esc(value)}</dd></div>`
    );

    const compatibility = (label: string, title: string, id: 'project-zomboid' | 'avrix-loader', icon: string): string => {
        const value = compatibilityLabel(item, id, t('catalog.anyVersion'));

        return `<div><dt title="${esc(title)}">${iconMarkup(icon, 'size-4')}<span>${esc(label)}</span></dt><dd>${esc(value)}</dd></div>`;
    };
    const pluginDependencies = Object.entries(dependencies)
        .filter(([id]) => id !== 'project-zomboid' && id !== 'avrix-loader' && id !== 'java')
        .map(([id, constraint]) => {
            const name = options.dependencyNames?.get(id) ?? id;

            return `<li><span class="card__dependency-name">${esc(name)}</span><span class="card__dependency-version">${esc(formatConstraint(constraint, t('catalog.anyVersion')))}</span></li>`;
        });
    const freshness = options.freshness === false
        ? `<span data-freshness data-published="${esc(item.latest?.publishedAt ?? '')}" data-releases="${count}" data-new-label="${esc(t('catalog.new'))}" data-updated-label="${esc(t('catalog.updated'))}" hidden></span>`
        : fresh
            ? badge(fresh, fresh === 'new' ? 'sparkles' : 'refresh-cw', t(fresh === 'new' ? 'catalog.new' : 'catalog.updated'))
            : '';

    const download = item.jar && item.latest
        ? `<a class="btn btn-primary btn-sm" href="${esc(item.jar.url)}" data-download-id="${esc(item.id)}" download>${iconMarkup('download', 'size-4')}<span>${esc(t('common.download'))}${version ? ` <span class="card__version">v${esc(version)}</span>` : ''}</span></a>`
        : `<span class="btn btn-secondary btn-sm" aria-disabled="true">${iconMarkup(item.latest ? 'package' : 'clock', 'size-4')}<span>${esc(t(item.latest ? 'detail.noJar' : 'catalog.noRelease'))}</span></span>`;

    return `
<article
    class="card group"
    style="--accent: ${esc(accent)}; --order: ${order}"
    data-card
    data-order="${order}"
    data-name="${esc(plugin.name)}"
    data-search="${esc(searchText)}"
    data-readme-intro="${esc(readmeIntro(item))}"
    data-side="${esc(side)}"
    data-released="${item.latest ? 'true' : 'false'}"
    data-authors="${esc(authors.join('|').toLowerCase())}"
    data-categories="${esc(categories.join('|'))}"
    data-game-min="${esc(gameMin)}"
    data-loader-min="${esc(loaderMin)}"
    data-updated="${esc(item.latest?.publishedAt ?? '')}"
    data-downloads="${item.totalDownloads}"
    data-releases="${count}"
>
    <div class="card__head flex items-start gap-3">
        <span
            class="card__icon relative grid size-10 shrink-0 place-items-center overflow-hidden rounded-lg border text-base font-extrabold"
            style="border-color: color-mix(in srgb, ${esc(accent)} 35%, transparent); background: color-mix(in srgb, ${esc(accent)} 14%, transparent); color: ${esc(accent)}"
            aria-hidden="true"
        >
            ${iconUrl
                ? `<img class="absolute inset-0 size-full object-cover" src="${esc(iconUrl)}" alt="" loading="lazy" decoding="async" data-glyph="${glyph}" onerror="this.replaceWith(this.dataset.glyph)">`
                : glyph}
        </span>

        <div class="card__title min-w-0 flex-1">
            <h3 class="card__name text-base font-bold leading-snug tracking-tight">
                <a class="after:absolute after:inset-0 after:content-['']" href="${esc(href)}">${esc(plugin.name)}</a>
            </h3>
            <div class="card__badges mt-1.5 flex flex-wrap gap-1.5">
                ${badges.map((entry) => badge(entry.variant, entry.icon, entry.label)).join('')}
                ${hiddenCategories.length > 0
                    ? `<span class="badge badge-muted" title="${esc(hiddenCategories.map((entry) => entry.label).join(', '))}">+${hiddenCategories.length}</span>`
                    : ''}
                ${item.latest?.prerelease ? badge('prerelease', 'clock', t('catalog.preRelease')) : ''}
                ${freshness}
            </div>
        </div>
    </div>

    ${intro ? `<p class="card__tagline text-sm leading-relaxed text-muted">${esc(intro)}</p>` : ''}

    <div class="card__requirements">
        <dl class="card__compat" aria-label="${esc(t('detail.requirements'))}">
            ${compatibility('PZ', t('catalog.gameVersion'), 'project-zomboid', 'gamepad')}
            ${compatibility('Avrix Loader', t('catalog.loaderVersion'), 'avrix-loader', 'layers')}
        </dl>
        ${pluginDependencies.length ? `<div class="card__dependencies"><span class="card__dependencies-label">${iconMarkup('package', 'size-3.5')}<span>${esc(t('catalog.requires'))}:</span></span><ul class="card__dependency-list" role="list">${pluginDependencies.join('')}</ul></div>` : ''}
    </div>

    ${repository ? `<div class="card__source">
        <a
            class="card__repository relative z-10"
            href="${esc(repoUrl(repository))}"
            target="_blank"
            rel="noopener noreferrer"
            aria-label="${esc(`${t('detail.source')}: ${repoLabel(repository)}`)}"
        >${iconMarkup('github', 'size-3.5')}<span>${esc(repoLabel(repository))}</span></a>
        ${official
            ? badge('official', 'badge-check', t('catalog.official'))
            : `<span class="card__source-label card__source-label--external">${esc(t('catalog.externalSource'))}</span>`}
    </div>` : ''}

    <dl class="card__meta">
        ${meta('user', t('common.author'), formatAuthors(authors) || '—', authors.join(', ') || '—')}
        ${meta('tag', t('common.version'), version ? `v${version}` : (item.latest?.tag ?? '—'), version ? `v${version}` : (item.latest?.tag ?? ''), true)}
        ${meta('badge-check', t('common.license'), license || '—', license)}
        ${meta('calendar', t('common.updated'), updated ?? '—', updated ?? '—', false, item.latest?.publishedAt)}
        ${meta('download', t('common.downloads'), formatDownloads(item.totalDownloads, lang), String(item.totalDownloads), true)}
        ${meta('list-ordered', t('common.releases'), String(count), String(count), true)}
    </dl>

    <div class="card__actions relative z-10">
        ${download}
        <a class="btn btn-secondary btn-sm" href="${esc(href)}">
            <span>${esc(t('common.details'))}</span>
            ${iconMarkup('arrow-right', 'size-4')}
        </a>
    </div>
</article>`.trim();
}
