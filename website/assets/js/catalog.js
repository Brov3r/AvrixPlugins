/**
 * Catalog page: discovers plugin modules and releases, then renders cards.
 */

import * as i18n from './i18n.js';
import './back-to-top.js';
import { loadLiveCatalog } from './catalog-model.js';
import { versionOf } from './github.js';
import { loadSources } from './sources.js';
import { accentOf, downloadButton, freshnessBadge, glyphOf, labelWithIcon, preBadge, sideBadge, sideOf } from './components.js';
import { hydrateDownloadLinks } from './downloads.js';
import { loadSnapshot } from './snapshot.js';
import { setJsonLd, updateSeo } from './seo.js';
import { icon } from './icons.js';
import { esc, formatAuthors, formatDate, formatDownloads, formatNumber, formatRelativeDate, repoLabel, sameRepo, versionAtLeast, compareVersions, extractVersion } from './util.js';
import { licenseUrl, repoUrl, resolveRepo } from './config.js';

const state = {
    repo: null,
    model: null,
    query: '',
    side: 'all',
    author: 'all',
    release: 'all',
    game: 'all',
    loader: 'all',
    sort: 'newest',
    loading: true,
    failed: false
};

const dom = {
    grid: document.getElementById('catalog-grid'),
    status: document.getElementById('catalog-status'),
    banner: document.getElementById('catalog-banner'),
    retry: document.getElementById('catalog-retry'),
    search: document.getElementById('catalog-search'),
    sort: document.getElementById('catalog-sort'),
    author: document.getElementById('catalog-author'),
    release: document.getElementById('catalog-release'),
    game: document.getElementById('catalog-game'),
    loader: document.getElementById('catalog-loader'),
    reset: document.getElementById('catalog-reset'),
    filters: Array.from(document.querySelectorAll('[data-side]')),
    counts: Array.from(document.querySelectorAll('[data-count]')),
    stats: {
        plugins: document.querySelector('[data-stat="plugins"]'),
        releases: document.querySelector('[data-stat="releases"]'),
        downloads: document.querySelector('[data-stat="downloads"]')
    }
};

const SIDES = ['all', 'client', 'server', 'both', 'other'];
const SORTS = ['newest', 'name', 'downloads', 'releases'];
const RELEASES = ['all', 'released', 'unreleased'];

init();

function init() {
    i18n.init();
    document.title = i18n.t('meta.title');

    restoreState();

    dom.search.addEventListener('input', () => {
        state.query = dom.search.value;
        updateFilters();
    });

    dom.sort.addEventListener('change', () => {
        state.sort = dom.sort.value;
        updateFilters();
    });

    dom.author.addEventListener('change', () => {
        state.author = dom.author.value;
        updateFilters();
    });

    dom.release.addEventListener('change', () => {
        state.release = dom.release.value;
        updateFilters();
    });

    dom.game.addEventListener('change', () => {
        state.game = dom.game.value;
        updateFilters();
    });

    dom.loader.addEventListener('change', () => {
        state.loader = dom.loader.value;
        updateFilters();
    });

    dom.reset.addEventListener('click', resetFilters);

    for (const chip of dom.filters) {
        chip.addEventListener('click', () => selectSide(chip.dataset.side));
    }

    dom.retry.addEventListener('click', () => load({ force: true }));

    dom.grid.addEventListener('click', handleCardClick);
    dom.grid.addEventListener('keydown', handleCardKey);

    i18n.onChange(() => {
        document.title = i18n.t('meta.title');
        renderStats();
        renderChips();
        renderAuthorOptions();
        renderCompatibilityOptions();
        renderCards();
        applySeo();
    });

    hydrateDownloadLinks();
    load();
}

function restoreState() {
    const params = new URLSearchParams(window.location.search);
    const side = params.get('side');
    const sort = params.get('sort');
    const release = params.get('release');

    state.query = params.get('q') || '';
    state.side = SIDES.includes(side) ? side : 'all';
    state.sort = SORTS.includes(sort) ? sort : 'newest';
    state.release = RELEASES.includes(release) ? release : 'all';
    state.author = params.get('author') || 'all';
    state.game = params.get('game') || 'all';
    state.loader = params.get('loader') || 'all';

    dom.search.value = state.query;
    dom.sort.value = state.sort;
    dom.release.value = state.release;
    setActiveSide();
    updateResetButton();
}

function updateFilters() {
    syncUrl();
    updateResetButton();
    renderCards();
}

function syncUrl() {
    const params = new URLSearchParams();

    if (state.query.trim()) params.set('q', state.query.trim());
    if (state.side !== 'all') params.set('side', state.side);
    if (state.sort !== 'newest') params.set('sort', state.sort);
    if (state.author !== 'all') params.set('author', state.author);
    if (state.release !== 'all') params.set('release', state.release);
    if (state.game !== 'all') params.set('game', state.game);
    if (state.loader !== 'all') params.set('loader', state.loader);

    const query = params.toString();
    window.history.replaceState(null, '', query ? `${window.location.pathname}?${query}` : window.location.pathname);
}

function updateResetButton() {
    const isDefault = !state.query.trim()
        && state.side === 'all'
        && state.sort === 'newest'
        && state.author === 'all'
        && state.release === 'all'
        && state.game === 'all'
        && state.loader === 'all';

    dom.reset.hidden = isDefault;
}

function resetFilters() {
    state.query = '';
    state.side = 'all';
    state.sort = 'newest';
    state.author = 'all';
    state.release = 'all';
    state.game = 'all';
    state.loader = 'all';

    dom.search.value = '';
    dom.sort.value = 'newest';
    dom.author.value = 'all';
    dom.release.value = 'all';
    dom.game.value = 'all';
    dom.loader.value = 'all';
    setActiveSide();
    updateFilters();
}

/**
 * Fetches the catalog data and re-renders the page.
 *
 * @param {{force?: boolean}} options pass force to bypass the release cache
 */
async function load({ force = false } = {}) {
    state.loading = true;
    state.failed = false;
    dom.banner.hidden = true;
    dom.status.hidden = true;
    dom.grid.setAttribute('aria-busy', 'true');
    renderSkeletons();

    state.repo = resolveRepo();

    const snapshot = await loadSnapshot();

    if (snapshot) {
        state.repo = snapshot.repo || state.repo;
        state.model = {
            items: snapshot.items,
            stats: snapshot.stats
        };
    } else {
        const sources = await loadSources();
        const live = await loadLiveCatalog(sources, { force });
        state.model = { items: live.items, stats: live.stats };
        state.failed = live.errors.length > 0 && live.items.length === 0;

        if (state.failed) {
            dom.banner.hidden = false;
        }

        if (live.errors.length) {
            console.warn('Some catalog sources failed to load', live.errors);
        }
    }

    applyRepoLinks();
    state.loading = false;
    dom.grid.setAttribute('aria-busy', 'false');

    renderStats();
    renderChips();
    renderAuthorOptions();
    renderCompatibilityOptions();
    renderCards();
    applySeo();
}

function applySeo() {
    if (!state.model) return;

    const pageUrl = `${window.location.origin}${window.location.pathname}`;

    updateSeo({
        title: i18n.t('meta.title'),
        description: i18n.t('hero.lead'),
        url: pageUrl
    });
    setJsonLd('catalog-jsonld', {
        '@context': 'https://schema.org',
        '@type': 'CollectionPage',
        name: 'Avrix Plugins',
        url: pageUrl,
        hasPart: state.model.items.map((item) => ({
            '@type': 'SoftwareApplication',
            name: item.plugin.name,
            applicationCategory: 'GameApplication',
            url: `${pageUrl}plugin.html?id=${encodeURIComponent(item.id)}`
        }))
    });
}

function taglineFor(item) {
    return item.plugin.metadata?.description || item.plugin.tagline || '';
}

function applyRepoLinks() {
    document.querySelectorAll('[data-repo-link]').forEach((link) => {
        link.href = repoUrl(state.repo);
    });
    document.querySelectorAll('[data-license-link]').forEach((link) => {
        link.href = licenseUrl(state.repo);
    });
    document.querySelectorAll('[data-suggest-plugin]').forEach((link) => {
        link.href = `${repoUrl(state.repo)}/issues/new?template=plugin_request.md`;
    });
}

function renderSkeletons() {
    dom.grid.innerHTML = Array.from({ length: 3 }, () => `
        <article class="card card--skeleton" aria-hidden="true">
            <div class="card__head">
                <span class="skeleton skeleton--glyph"></span>
                <span class="skeleton skeleton--title"></span>
            </div>
            <span class="skeleton skeleton--line"></span>
            <span class="skeleton skeleton--line skeleton--short"></span>
            <span class="skeleton skeleton--button"></span>
        </article>`).join('');
}

function handleCardClick(event) {
    const card = event.target.closest?.('[data-detail-url]');
    if (!card) return;
    if (event.target.closest?.('a, button, input, select, textarea')) return;
    if (window.getSelection()?.toString()) return;

    window.location.href = card.dataset.detailUrl;
}

function handleCardKey(event) {
    if (event.key !== 'Enter' && event.key !== ' ') return;

    const card = event.target.closest?.('[data-detail-url]');
    if (!card || event.target !== card) return;

    event.preventDefault();
    window.location.href = card.dataset.detailUrl;
}

function renderStats() {
    const stats = state.model ? state.model.stats : { plugins: 0, releases: 0, downloads: 0 };
    const locale = i18n.locale();

    dom.stats.plugins.textContent = formatNumber(stats.plugins, locale);
    dom.stats.releases.textContent = formatNumber(stats.releases, locale);
    dom.stats.downloads.textContent = formatDownloads(stats.downloads, locale);
}

function renderChips() {
    const counts = { all: 0, client: 0, server: 0, both: 0, other: 0 };

    if (state.model) {
        for (const item of state.model.items) {
            counts.all += 1;
            counts[sideOf(item.plugin)] += 1;
        }
    }

    for (const element of dom.counts) {
        element.textContent = String(counts[element.dataset.count] ?? 0);
    }

    const otherChip = dom.filters.find((chip) => chip.dataset.side === 'other');
    if (otherChip) {
        otherChip.hidden = counts.other === 0;
        if (counts.other === 0 && state.side === 'other') {
            selectSide('all');
        }
    }
}

function setActiveSide() {
    for (const chip of dom.filters) {
        const active = chip.dataset.side === state.side;
        chip.classList.toggle('is-active', active);
        chip.setAttribute('aria-pressed', String(active));
    }
}

function selectSide(side) {
    state.side = side;
    setActiveSide();
    updateFilters();
}

function renderAuthorOptions() {
    const previous = state.author;
    const authors = new Set();

    for (const item of state.model?.items || []) {
        for (const author of item.plugin.metadata?.authors || []) {
            authors.add(author);
        }
    }

    dom.author.innerHTML = '';
    dom.author.append(new Option(i18n.t('filter.authorAll'), 'all'));

    [...authors]
        .sort((left, right) => left.localeCompare(right, i18n.locale(), { sensitivity: 'base' }))
        .forEach((author) => dom.author.append(new Option(author, author)));

    if (previous !== 'all' && [...dom.author.options].some((option) => option.value === previous)) {
        dom.author.value = previous;
        state.author = previous;
    } else {
        state.author = 'all';
        dom.author.value = 'all';
    }

    syncUrl();
    updateResetButton();
}

function collectVersions(dependency) {
    const versions = new Set();

    for (const item of state.model?.items || []) {
        const version = extractVersion(item.plugin.metadata?.dependencies?.[dependency]);
        if (version) versions.add(version);
    }

    return [...versions].sort((left, right) => compareVersions(right, left));
}

function populateVersionSelect(select, versions, current, apply) {
    select.innerHTML = '';
    select.append(new Option(i18n.t('filter.anyVersion'), 'all'));
    versions.forEach((version) => select.append(new Option(version, version)));

    const value = current !== 'all' && versions.includes(current) ? current : 'all';
    select.value = value;
    apply(value);
}

function renderCompatibilityOptions() {
    const games = collectVersions('project-zomboid');
    const loaders = collectVersions('avrix-loader');

    populateVersionSelect(dom.game, games, state.game, (value) => {
        state.game = value;
    });
    populateVersionSelect(dom.loader, loaders, state.loader, (value) => {
        state.loader = value;
    });

    dom.game.closest('.select').hidden = games.length === 0;
    dom.loader.closest('.select').hidden = loaders.length === 0;

    syncUrl();
    updateResetButton();
}

function satisfies(constraint, selected) {
    if (selected === 'all') return true;

    const minimum = extractVersion(constraint);
    return !minimum || versionAtLeast(selected, minimum);
}

function isCompatible(item) {
    const dependencies = item.plugin.metadata?.dependencies || {};
    return satisfies(dependencies['project-zomboid'], state.game)
        && satisfies(dependencies['avrix-loader'], state.loader);
}

function filteredItems() {
    if (!state.model) return [];

    const query = state.query.trim().toLowerCase();

    const items = state.model.items.filter((item) => {
        if (state.side !== 'all' && sideOf(item.plugin) !== state.side) return false;
        if (state.release === 'released' && !item.latest) return false;
        if (state.release === 'unreleased' && item.latest) return false;
        if (!isCompatible(item)) return false;

        const authors = item.plugin.metadata?.authors || [];
        if (state.author !== 'all' && !authors.some((author) => author.toLowerCase() === state.author.toLowerCase())) {
            return false;
        }

        if (!query) return true;

        const plugin = item.plugin;

        return [
            plugin.name,
            item.id,
            plugin.metadata?.description || '',
            plugin.tagline || '',
            plugin.description || '',
            ...authors,
            plugin.metadata?.license || ''
        ].join(' ').toLowerCase().includes(query);
    });

    return sortItems(items);
}

function sortItems(items) {
    const sorted = [...items];

    switch (state.sort) {
        case 'name':
            sorted.sort((left, right) => left.plugin.name.localeCompare(
                right.plugin.name,
                i18n.locale(),
                { sensitivity: 'base' }
            ));
            break;
        case 'downloads':
            sorted.sort((left, right) => (right.totalDownloads || 0) - (left.totalDownloads || 0));
            break;
        case 'releases':
            sorted.sort((left, right) => right.releases.length - left.releases.length);
            break;
        default:
            sorted.sort((left, right) => {
                const leftDate = left.latest?.publishedAt || '';
                const rightDate = right.latest?.publishedAt || '';
                if (leftDate && rightDate) return rightDate.localeCompare(leftDate);
                if (leftDate) return -1;
                if (rightDate) return 1;
                return 0;
            });
    }

    return sorted;
}

function metaFor(item) {
    return item.plugin?.metadata || {};
}

function cardHtml(item) {
    const plugin = item.plugin;
    const metadata = metaFor(item);
    const authors = Array.isArray(metadata.authors) ? metadata.authors : [];
    const authorLabel = formatAuthors(authors);
    const license = metadata.license || '';
    const version = item.latest ? versionOf(item.latest) : '';
    const versionValue = item.latest ? (version ? `v${version}` : item.latest.tag) : '—';
    const updated = item.latest ? formatRelativeDate(item.latest.publishedAt, i18n.locale()) : '—';
    const updatedTitle = item.latest ? formatDate(item.latest.publishedAt, i18n.locale()) : '';
    const detailUrl = `plugin.html?id=${encodeURIComponent(item.id)}`;
    const externalRepo = plugin.repo && state.repo && !sameRepo(plugin.repo, state.repo);
    const source = externalRepo
        ? `<a class="card__source" href="${esc(repoUrl(plugin.repo))}" target="_blank" rel="noopener" title="${esc(i18n.t('source.external'))}">${icon('source', 'btn-icon')}<span>${esc(repoLabel(plugin.repo))}</span></a>`
        : '';

    return `
        <article class="card" style="--accent: ${accentOf(plugin)}" data-detail-url="${esc(detailUrl)}" tabindex="0" role="link">
            <div class="card__head">
                <span class="card__glyph" aria-hidden="true">${glyphOf(plugin)}</span>
                <div class="card__title">
                    <h3 class="card__name">${esc(plugin.name)}</h3>
                    <div class="card__badges">
                        ${sideBadge(plugin)}
                        ${freshnessBadge(item)}
                        ${preBadge(item)}
                    </div>
                </div>
            </div>
            <p class="card__tagline">${esc(taglineFor(item))}</p>
            ${source}
            <dl class="card__meta">
                <div>
                    <dt>${labelWithIcon('tag', i18n.t('card.latest'))}</dt>
                    <dd title="${esc(versionValue)}">${esc(versionValue)}</dd>
                </div>
                <div>
                    <dt>${labelWithIcon('calendar', i18n.t('card.updated'))}</dt>
                    <dd${updatedTitle ? ` title="${esc(updatedTitle)}"` : ''}>${esc(updated)}</dd>
                </div>
                ${authors.length ? `
                <div>
                    <dt>${labelWithIcon('user', i18n.t('detail.author'))}</dt>
                    <dd title="${esc(authors.join(', '))}">${esc(authorLabel)}</dd>
                </div>` : ''}
                ${license ? `
                <div>
                    <dt>${labelWithIcon('license', i18n.t('detail.license'))}</dt>
                    <dd title="${esc(license)}">${esc(license)}</dd>
                </div>` : ''}
                ${item.releases.length ? `
                <div>
                    <dt>${labelWithIcon('download', i18n.t('detail.downloads'))}</dt>
                    <dd title="${item.totalDownloads}">${formatDownloads(item.totalDownloads, i18n.locale())}</dd>
                </div>
                <div>
                    <dt>${labelWithIcon('releases', i18n.t('detail.releases'))}</dt>
                    <dd>${item.releases.length}</dd>
                </div>` : ''}
            </dl>
            <div class="card__actions">
                ${downloadButton(item)}
                <a class="btn btn--ghost" href="plugin.html?id=${encodeURIComponent(item.id)}">${esc(i18n.t('card.details'))}${icon('details', 'btn-icon')}</a>
            </div>
        </article>`;
}

function renderCards() {
    if (state.loading) return;

    const items = filteredItems();

    if (!items.length) {
        dom.grid.innerHTML = '';
        dom.status.hidden = false;
        dom.status.textContent = i18n.t(state.failed ? 'state.error' : 'state.empty');
        return;
    }

    dom.status.hidden = true;
    dom.grid.innerHTML = items.map(cardHtml).join('');
}
