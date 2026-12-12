import { pluginSearchText, renderPluginCard } from './card-render';
import { categoriesOf } from './categories';
import { minimumVersion, sideOf, type CatalogItem } from './catalog-shared';
import { localizeRelativeDates } from './relative-date';
import {
    DEFAULT_FILTERS,
    isDefaultFilters,
    matchesFilters,
    parseFilters,
    sortCards,
    toSearchParams,
    type CatalogCardData,
    type CatalogFilters,
    type FreshFilter,
    type ReleaseFilter,
    type SideFilter,
    type SortOption
} from './catalog-query';
import {
    createDictionaryTranslator,
    DEFAULT_LOCALE,
    isLocale,
    type Lang,
    type Translator
} from './locales';

const DEFAULT_PAGE_SIZE = 9;
const PAGE_SIZES = [9, 18, 36, 72];
const VIEW_STORAGE_KEY = 'avrix:catalog-view';

type CatalogView = 'grid' | 'list';

interface Entry {
    item: CatalogItem;
    data: CatalogCardData;
    order: number;
}

function readStoredView(): CatalogView {
    try {
        return localStorage.getItem(VIEW_STORAGE_KEY) === 'list' ? 'list' : 'grid';
    } catch {
        return 'grid';
    }
}

function isPhoneViewport(): boolean {
    return window.matchMedia('(max-width: 767px)').matches;
}

function isCompactViewport(): boolean {
    return window.matchMedia('(max-width: 639px)').matches;
}

/**
 * Describes the layout breakpoints the catalog adapts to.
 *
 * Only these breakpoints change the rendered markup, so a resize that keeps
 * the same signature (for example when a mobile browser hides its address bar)
 * does not need to re-render the grid.
 *
 * @returns stable signature of the active layout breakpoints
 */
function layoutSignature(): string {
    return `${isPhoneViewport()}:${isCompactViewport()}`;
}

function toEntry(item: CatalogItem, order: number, t: Translator): Entry {
    const metadata = item.plugin.metadata ?? {};
    const authors = Array.isArray(metadata.authors) ? metadata.authors : [];

    return {
        item,
        order,
        data: {
            name: item.plugin.name,
            search: pluginSearchText(item, t),
            side: sideOf(item.plugin),
            released: Boolean(item.latest),
            authors,
            categories: categoriesOf(item.plugin),
            gameMin: minimumVersion(item, 'project-zomboid'),
            loaderMin: minimumVersion(item, 'avrix-loader'),
            updated: item.latest?.publishedAt ?? '',
            downloads: item.totalDownloads,
            releases: item.releases.length,
            order
        }
    };
}

function advancedCount(filters: CatalogFilters): number {
    return [
        filters.author,
        filters.category,
        filters.release,
        filters.fresh,
        filters.game,
        filters.loader
    ].filter((value) => value !== 'all').length;
}

function pageItems(pages: number, current: number): Array<number | '…'> {
    const compact = isCompactViewport();

    if (pages <= (compact ? 5 : 7)) {
        return Array.from({ length: pages }, (_, index) => index + 1);
    }

    if (compact) {
        const items: Array<number | '…'> = [1];
        if (current > 2) items.push('…');
        if (current > 1 && current < pages) items.push(current);
        if (current < pages - 1) items.push('…');
        items.push(pages);
        return items;
    }

    const items: Array<number | '…'> = [1];
    const start = Math.max(2, current - 1);
    const end = Math.min(pages - 1, current + 1);

    if (start > 2) items.push('…');
    for (let page = start; page <= end; page += 1) items.push(page);
    if (end < pages - 1) items.push('…');
    items.push(pages);

    return items;
}

let activeController: AbortController | null = null;

/**
 * Wires the catalog toolbar to the compact catalog index.
 *
 * Only the current page is rendered into the DOM. The first page is also
 * server-rendered for SEO and no-JS visitors.
 *
 * The function is called after every client-side navigation, so it aborts the
 * listeners of the previous catalog instance and leaves pages without a
 * catalog untouched.
 */
export function initCatalogFilters(): void {
    activeController?.abort();
    activeController = null;

    const root = document.querySelector<HTMLElement>('[data-catalog]');
    const grid = root?.querySelector<HTMLElement>('[data-catalog-grid]');
    if (!root || !grid) return;

    const controller = new AbortController();
    const { signal } = controller;
    activeController = controller;

    const search = root.querySelector<HTMLInputElement>('[data-search]');
    const reset = root.querySelector<HTMLElement>('[data-reset]');
    const status = root.querySelector<HTMLElement>('[data-catalog-status]');
    const empty = root.querySelector<HTMLElement>('[data-catalog-empty]');
    const advanced = root.querySelector<HTMLDetailsElement>('[data-advanced]');
    const filtersCount = root.querySelector<HTMLElement>('[data-filters-count]');
    const sideButtons = Array.from(root.querySelectorAll<HTMLButtonElement>('[data-filter-side]'));
    const viewButtons = Array.from(root.querySelectorAll<HTMLButtonElement>('[data-view-btn]'));
    const pagination = root.querySelector<HTMLElement>('[data-pagination]');
    const pageList = root.querySelector<HTMLElement>('[data-page-list]');
    const pageStatus = root.querySelector<HTMLElement>('[data-page-status]');
    const pagePrevious = root.querySelector<HTMLButtonElement>('[data-page-prev]');
    const pageNext = root.querySelector<HTMLButtonElement>('[data-page-next]');
    const detectedLang = document.documentElement.dataset.lang;
    const lang: Lang = isLocale(detectedLang) ? detectedLang : DEFAULT_LOCALE;

    const dropdowns = new Map<string, HTMLElement>();
    for (const element of root.querySelectorAll<HTMLElement>('[data-dropdown][data-dropdown-name]')) {
        const name = element.dataset.dropdownName;
        if (name) dropdowns.set(name, element);
    }

    const setDropdown = (name: string, value: string) => {
        const element = dropdowns.get(name);
        if (element) {
            element.dispatchEvent(new CustomEvent('dropdown:set', { bubbles: true, detail: { value } }));
        }
    };

    const hasDropdownValue = (name: string, value: string) => {
        if (value === 'all') return true;

        const element = dropdowns.get(name);
        if (!element) return false;

        return Array.from(element.querySelectorAll<HTMLElement>('[data-dropdown-option]'))
            .some((option) => option.dataset.value === value);
    };

    const normalizeFilters = () => {
        if (!hasDropdownValue('author', filters.author)) filters.author = 'all';
        if (!hasDropdownValue('category', filters.category)) filters.category = 'all';
        if (!hasDropdownValue('game', filters.game)) filters.game = 'all';
        if (!hasDropdownValue('loader', filters.loader)) filters.loader = 'all';
    };

    const params = new URLSearchParams(window.location.search);
    const requestedPageSize = Number(params.get('per'));
    const requestedView = params.get('view');

    let filters = parseFilters(params);
    let view: CatalogView = requestedView === 'list' || requestedView === 'grid'
        ? requestedView
        : readStoredView();
    let pageSize = PAGE_SIZES.includes(requestedPageSize) ? requestedPageSize : DEFAULT_PAGE_SIZE;
    let page = Math.max(1, Number(params.get('page')) || 1);
    let entries: Entry[] = [];
    let entryFor = new Map<CatalogCardData, Entry>();
    let t: Translator = (key) => key;
    let frame = 0;
    let urlTimer = 0;

    const applyView = () => {
        const phone = isPhoneViewport();
        grid.dataset.view = phone ? 'grid' : view;

        for (const button of viewButtons) {
            const active = button.dataset.viewBtn === view;
            button.setAttribute('aria-pressed', String(active));
        }

        if (phone) return;

        try {
            localStorage.setItem(VIEW_STORAGE_KEY, view);
        } catch {
            // The view still applies when storage is unavailable.
        }
    };

    const reflect = () => {
        if (search) search.value = filters.query;
        setDropdown('sort', filters.sort);
        setDropdown('author', filters.author);
        setDropdown('category', filters.category);
        setDropdown('release', filters.release);
        setDropdown('fresh', filters.fresh);
        setDropdown('game', filters.game);
        setDropdown('loader', filters.loader);
        setDropdown('pageSize', String(pageSize));

        for (const button of sideButtons) {
            const active = button.dataset.filterSide === filters.side;
            button.setAttribute('aria-pressed', String(active));
        }
    };

    const syncUrl = () => {
        if (signal.aborted) return;

        const query = toSearchParams(filters);
        if (view === 'list' && !isPhoneViewport()) query.set('view', 'list');
        if (pageSize !== DEFAULT_PAGE_SIZE) query.set('per', String(pageSize));
        if (page > 1) query.set('page', String(page));
        const value = query.toString();
        const url = value
            ? `${window.location.pathname}?${value}${window.location.hash}`
            : `${window.location.pathname}${window.location.hash}`;

        // Preserve the ClientRouter history state (index and scroll position).
        window.history.replaceState(window.history.state, '', url);
    };

    const renderPagination = (total: number) => {
        const pages = Math.max(1, Math.ceil(total / pageSize));
        if (page > pages) page = pages;

        const start = (page - 1) * pageSize;
        const from = total ? start + 1 : 0;
        const to = Math.min(start + pageSize, total);

        if (pagination) pagination.hidden = total === 0;

        if (pageStatus) {
            const template = root.dataset.showingTemplate ?? '{from}–{to} of {total}';
            pageStatus.textContent = template
                .replace('{from}', String(from))
                .replace('{to}', String(to))
                .replace('{total}', String(total));
        }

        if (pageList) {
            const labelTemplate = pageList.dataset.pageLabel ?? 'Page {n}';
            pageList.innerHTML = pageItems(pages, page).map((item) => {
                if (item === '…') {
                    return '<span class="px-1 text-xs text-subtle">…</span>';
                }

                const current = item === page;
                const label = labelTemplate.replace('{n}', String(item));

                return `<button class="grid size-9 place-items-center rounded-full border border-line bg-surface-2 text-xs font-bold text-muted transition-colors hover:border-line-strong hover:text-fg" type="button" data-page="${item}" data-active="${current}" aria-label="${label}"${current ? ' aria-current="page"' : ''}>${item}</button>`;
            }).join('');
        }

        if (pagePrevious) pagePrevious.disabled = page <= 1;
        if (pageNext) pageNext.disabled = page >= pages;
    };

    const apply = (updateUrl = true) => {
        if (signal.aborted || !entries.length) return;

        for (const entry of entries) {
            entry.data.order = entry.order;
        }

        const matched = entries.filter((entry) => matchesFilters(entry.data, filters));
        const total = matched.length;

        const pages = Math.max(1, Math.ceil(total / pageSize));
        if (page > pages) page = pages;

        const start = (page - 1) * pageSize;
        const sorted = sortCards(matched.map((entry) => entry.data), filters.sort);
        const visible = sorted
            .slice(start, start + pageSize)
            .map((data) => entryFor.get(data))
            .filter((entry): entry is Entry => Boolean(entry));

        grid.innerHTML = visible
            .map((entry) => renderPluginCard(entry.item, lang, entry.order, t))
            .join('');
        localizeRelativeDates(grid, lang);

        if (empty) empty.hidden = total > 0;
        grid.hidden = total === 0;
        renderPagination(total);

        if (status) {
            const template = total > 0
                ? root.dataset.foundTemplate ?? '{n}'
                : root.dataset.emptyTemplate ?? '';
            status.textContent = template.replace('{n}', String(total));
        }

        const advancedTotal = advancedCount(filters);
        if (reset) reset.hidden = isDefaultFilters(filters);
        if (filtersCount) {
            filtersCount.textContent = String(advancedTotal);
            filtersCount.hidden = advancedTotal === 0;
        }
        if (advanced && advancedTotal > 0) advanced.open = true;

        if (updateUrl) {
            window.clearTimeout(urlTimer);
            urlTimer = window.setTimeout(syncUrl, 180);
        }
    };

    const schedule = () => {
        if (frame) return;

        frame = window.requestAnimationFrame(() => {
            frame = 0;
            apply();
        });
    };

    const resetPage = () => {
        page = 1;
    };

    search?.addEventListener('input', () => {
        filters.query = search.value;
        resetPage();
        schedule();
    }, { signal });

    root.addEventListener('dropdown:change', (event) => {
        const detail = (event as CustomEvent<{ name?: string; value?: string }>).detail;
        if (!detail?.name || detail.value === undefined) return;

        if (detail.name === 'pageSize') {
            const nextSize = Number(detail.value);
            pageSize = PAGE_SIZES.includes(nextSize) ? nextSize : DEFAULT_PAGE_SIZE;
            resetPage();
            apply();
            return;
        }

        switch (detail.name) {
            case 'sort':
                filters.sort = detail.value as SortOption;
                break;
            case 'author':
                filters.author = detail.value;
                break;
            case 'category':
                filters.category = detail.value;
                break;
            case 'release':
                filters.release = detail.value as ReleaseFilter;
                break;
            case 'fresh':
                filters.fresh = detail.value as FreshFilter;
                break;
            case 'game':
                filters.game = detail.value;
                break;
            case 'loader':
                filters.loader = detail.value;
                break;
            default:
                return;
        }

        resetPage();
        apply();
    }, { signal });

    for (const button of sideButtons) {
        button.addEventListener('click', () => {
            filters.side = (button.dataset.filterSide ?? 'all') as SideFilter;
            resetPage();
            reflect();
            apply();
        }, { signal });
    }

    reset?.addEventListener('click', () => {
        filters = { ...DEFAULT_FILTERS };
        resetPage();
        reflect();
        apply();
    }, { signal });

    for (const button of viewButtons) {
        button.addEventListener('click', () => {
            view = button.dataset.viewBtn === 'list' ? 'list' : 'grid';
            applyView();
            syncUrl();
        }, { signal });
    }

    pagePrevious?.addEventListener('click', () => {
        if (page <= 1) return;
        page -= 1;
        apply();
    }, { signal });

    pageNext?.addEventListener('click', () => {
        page += 1;
        apply();
    }, { signal });

    pageList?.addEventListener('click', (event) => {
        const button = (event.target as HTMLElement).closest<HTMLButtonElement>('[data-page]');
        if (!button) return;

        page = Number(button.dataset.page) || 1;
        apply();
    }, { signal });

    // Mobile browsers fire resize when the address bar hides, which changes
    // only the viewport height. Re-rendering the grid then recreates every
    // card and replays the entrance animation, so the catalog flickers while
    // scrolling. Ignore resizes that keep the layout breakpoints unchanged.
    let currentLayout = layoutSignature();
    let resizeTimer = 0;
    window.addEventListener('resize', () => {
        if (layoutSignature() === currentLayout) return;

        window.clearTimeout(resizeTimer);
        resizeTimer = window.setTimeout(() => {
            if (signal.aborted) return;

            const nextLayout = layoutSignature();
            if (nextLayout === currentLayout) return;
            currentLayout = nextLayout;
            applyView();
            apply(false);
        }, 150);
    }, { signal });

    window.addEventListener('popstate', () => {
        const nextParams = new URLSearchParams(window.location.search);
        const nextPageSize = Number(nextParams.get('per'));
        const nextView = nextParams.get('view');

        filters = parseFilters(nextParams);
        view = nextView === 'list' || nextView === 'grid' ? nextView : readStoredView();
        pageSize = PAGE_SIZES.includes(nextPageSize) ? nextPageSize : DEFAULT_PAGE_SIZE;
        page = Math.max(1, Number(nextParams.get('page')) || 1);
        applyView();
        normalizeFilters();
        reflect();
        apply(false);
    }, { signal });

    applyView();
    normalizeFilters();
    reflect();
    localizeRelativeDates(grid, lang);

    const indexUrl = root.dataset.indexUrl;
    if (!indexUrl) return;

    grid.setAttribute('aria-busy', 'true');

    const dictionaryPromise = import(`../i18n/${lang}.json`)
        .then((module) => (module.default ?? module) as Record<string, unknown>)
        .catch((error) => {
            console.warn('Could not load the translation dictionary', error);
            return {} as Record<string, unknown>;
        });

    fetch(indexUrl, { cache: 'no-cache' })
        .then((response) => {
            if (!response.ok) throw new Error(`Catalog index responded with ${response.status}`);
            return response.json() as Promise<{ items?: CatalogItem[] }>;
        })
        .then(async (payload) => {
            const dictionary = await dictionaryPromise;
            if (signal.aborted) return;

            t = createDictionaryTranslator(dictionary);
            entries = (payload.items ?? []).map((item, index) => toEntry(item, index, t));
            entryFor = new Map(entries.map((entry) => [entry.data, entry]));
            normalizeFilters();
            reflect();
            apply(false);
        })
        .catch((error) => {
            if (signal.aborted) return;

            console.warn('Could not load the catalog index', error);
            if (status) {
                status.textContent = root.dataset.errorTemplate ?? '';
                status.hidden = false;
            }
        })
        .finally(() => {
            if (signal.aborted) return;

            grid.setAttribute('aria-busy', 'false');
            window.requestAnimationFrame(() => {
                if (signal.aborted) return;

                applyView();
                reflect();
            });
        });
}
