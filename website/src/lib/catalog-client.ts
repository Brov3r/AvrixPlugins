import { pluginSearchText, renderPluginCard } from './card-render';
import { categoriesOf } from './categories';
import { dependencyNames } from './dependencies';
import { minimumVersion, pluginRoute, releaseCount, sideOf, type CatalogItem } from './catalog-shared';
import { registerCatalogDownloads } from './download-client';
import { localizeRelativeDates } from './relative-date';
import { hydrateFreshnessBadges } from './freshness-badge';
import { esc } from './html';
import { isCatalogPlugin } from './plugin-text';
import { visiblePageCache } from './catalog-page-cache';
import {
    DEFAULT_FILTERS,
    DEFAULT_PAGE_SIZE,
    PAGE_SIZES,
    isDefaultFilters,
    matchesFilters,
    parseFilters,
    parsePage,
    paginationState,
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
    localePath,
    type Lang,
    type Translator
} from './locales';

const VIEW_STORAGE_KEY = 'avrix:catalog-view';

type CatalogView = 'grid' | 'list';

interface Entry {
    item: CatalogItem;
    data: CatalogCardData;
    order: number;
}

interface RenderJob {
    visible: Entry[];
    missing: Entry[];
    created: Map<Entry, HTMLElement>;
    template: HTMLTemplateElement | null;
    index: number;
    timer: number;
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
            gameConstraint: metadata.dependencies?.['project-zomboid'] ?? null,
            loaderConstraint: metadata.dependencies?.['avrix-loader'] ?? null,
            updated: item.latest?.publishedAt ?? '',
            downloads: item.totalDownloads,
            releases: releaseCount(item),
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
    document.addEventListener('astro:before-swap', () => controller.abort(), { signal });

    const search = root.querySelector<HTMLInputElement>('[data-search]');
    const reset = root.querySelector<HTMLElement>('[data-reset]');
    const status = root.querySelector<HTMLElement>('[data-catalog-status]');
    const empty = root.querySelector<HTMLElement>('[data-catalog-empty]');
    const filtersCount = root.querySelector<HTMLElement>('[data-filters-count]');
    const activeFiltersBar = root.querySelector<HTMLElement>('[data-active-filters-bar]');
    const activeFilters = root.querySelector<HTMLElement>('[data-active-filters]');
    const errorPanel = root.querySelector<HTMLElement>('[data-catalog-error]');
    const retry = root.querySelector<HTMLButtonElement>('[data-catalog-retry]');
    const sideButtons = Array.from(root.querySelectorAll<HTMLButtonElement>('[data-filter-side]'));
    const viewButtons = Array.from(root.querySelectorAll<HTMLButtonElement>('[data-view-btn]'));
    const pagination = root.querySelector<HTMLElement>('[data-pagination]');
    const pageList = root.querySelector<HTMLElement>('[data-page-list]');
    const pageStatus = root.querySelector<HTMLElement>('[data-page-status]');
    const pagePrevious = root.querySelector<HTMLButtonElement>('[data-page-prev]');
    const pageNext = root.querySelector<HTMLButtonElement>('[data-page-next]');
    for (const button of [pagePrevious, pageNext]) {
        button?.classList.remove('size-9');
        button?.classList.add('size-11', 'min-w-11', 'min-h-11', 'shrink-0', 'rounded-full');
    }
    pageList?.classList.add('min-w-0', 'max-w-full', 'flex-wrap', 'justify-center');
    pageList?.parentElement?.classList.add('min-w-0', 'max-w-full', 'flex-wrap');
    const detectedLang = document.documentElement.dataset.lang;
    const lang: Lang = isLocale(detectedLang) ? detectedLang : DEFAULT_LOCALE;
    const staticIntros = new Map<string, string>();
    for (const card of grid.querySelectorAll<HTMLElement>('[data-card][data-readme-intro]')) {
        const href = card.querySelector('h3 a')?.getAttribute('href');
        const intro = card.dataset.readmeIntro;
        if (href && intro !== undefined) staticIntros.set(href, intro);
    }

    const dropdowns = new Map<string, HTMLElement>();
    const dropdownValues = new Map<string, Map<string, string>>();
    const dropdownLabels = new Map<string, string>();
    for (const element of root.querySelectorAll<HTMLElement>('[data-dropdown][data-dropdown-name]')) {
        const name = element.dataset.dropdownName;
        if (!name) continue;
        dropdowns.set(name, element);
        const values = new Map<string, string>();
        for (const option of element.querySelectorAll<HTMLElement>('[data-dropdown-option]')) {
            if (option.dataset.value !== undefined) {
                values.set(option.dataset.value, option.dataset.label ?? '');
            }
        }
        dropdownValues.set(name, values);
        dropdownLabels.set(name, element.querySelector('summary')?.getAttribute('data-dropdown-trigger-label') ?? '');
    }
    const sideLabels = new Map(sideButtons.map((button) => (
        [button.dataset.filterSide ?? '', button.querySelector('span')?.textContent ?? '']
    )));
    const sideLabel = sideButtons[0]?.closest('[role="group"]')?.getAttribute('aria-label') ?? '';

    const setDropdown = (name: string, value: string) => {
        const element = dropdowns.get(name);
        if (element && element.dataset.dropdownValue !== value) {
            element.dispatchEvent(new CustomEvent('dropdown:set', { bubbles: true, detail: { value } }));
        }
    };

    const hasDropdownValue = (name: string, value: string) => {
        if (value === 'all') return true;

        return dropdownValues.get(name)?.has(value) ?? false;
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
    let page = parsePage(params.get('page'));
    let entries: Entry[] = [];
    let names: ReadonlyMap<string, string> = new Map();
    let entryFor = new Map<CatalogCardData, Entry>();
    let cardElements = new Map<Entry, HTMLElement>();
    const sortedOrders = new Map<SortOption, Entry[]>();
    let loaded = false;
    let loading = false;
    let filteringAvailable = false;
    let availabilityApplied: boolean | null = null;
    let t: Translator = (key) => key;
    let pendingRender: RenderJob | null = null;
    let lastReflectedFilters = '';
    let lastPagination = '';
    let resultTotal = 0;
    let canReuseSSR = true;

    const updateBusy = () => {
        grid.setAttribute('aria-busy', String(loading || pendingRender !== null));
    };

    const cancelRender = () => {
        const job = pendingRender;
        pendingRender = null;
        if (job) {
            window.clearTimeout(job.timer);
            job.created.clear();
            job.visible.length = 0;
            job.missing.length = 0;
            job.template?.content.replaceChildren();
        }
        updateBusy();
    };

    const setFilteringAvailable = (available: boolean) => {
        filteringAvailable = available;
        if (availabilityApplied === available) return;
        availabilityApplied = available;
        const controls = root.querySelectorAll<HTMLInputElement | HTMLButtonElement>(
            '[data-search], [data-filter-side], [data-reset], [data-remove-filter], '
            + '[data-page-prev], [data-page-next], [data-page], [data-dropdown] button'
        );
        for (const control of controls) {
            control.disabled = !available;
            if (available && control === pagePrevious) control.disabled = page <= 1;
            if (available && control === pageNext) control.disabled = page >= Math.max(1, Math.ceil(resultTotal / pageSize));
            control.classList.toggle('opacity-50', !available);
            control.classList.toggle('cursor-not-allowed', !available);
        }
        for (const dropdown of dropdowns.values()) {
            dropdown.inert = !available;
            dropdown.setAttribute('aria-disabled', String(!available));
            dropdown.classList.toggle('opacity-50', !available);
            if (!available) {
                const details = dropdown.querySelector<HTMLDetailsElement>('details');
                if (details) details.open = false;
            }
        }
    };

    const reflectActiveFilters = () => {
        const signature = JSON.stringify(filters);
        if (signature === lastReflectedFilters) return;
        lastReflectedFilters = signature;
        const active = !isDefaultFilters(filters);
        if (reset) reset.hidden = !active;
        if (activeFiltersBar) activeFiltersBar.hidden = !active;

        const advancedTotal = advancedCount(filters);
        if (filtersCount) {
            filtersCount.textContent = String(advancedTotal);
            filtersCount.hidden = advancedTotal === 0;
        }

        if (!activeFilters) return;
        const chips: HTMLButtonElement[] = [];
        for (const key of Object.keys(DEFAULT_FILTERS) as Array<keyof CatalogFilters>) {
            const value = filters[key];
            if (value === DEFAULT_FILTERS[key] || (key === 'query' && !value.trim())) continue;

            const label = key === 'query'
                ? ''
                : key === 'side'
                    ? sideLabel
                    : dropdownLabels.get(key);
            const text = key === 'side' ? sideLabels.get(value) : dropdownValues.get(key)?.get(value);
            const description = `${label || ''}${label ? ': ' : ''}${text || value.trim()}`;
            const chip = document.createElement('button');
            chip.type = 'button';
            chip.className = 'chip min-w-0 max-w-full gap-2 rounded-full text-left disabled:cursor-not-allowed disabled:opacity-50';
            chip.disabled = !filteringAvailable;
            chip.dataset.removeFilter = key;
            chip.title = description;
            const content = document.createElement('span');
            content.className = 'min-w-0 truncate';
            content.textContent = description;
            const close = document.createElement('span');
            close.className = 'shrink-0';
            close.setAttribute('aria-hidden', 'true');
            close.textContent = '×';
            chip.append(content, close);
            chip.setAttribute('aria-label', `${reset?.textContent?.trim() || ''}: ${description}`);
            chips.push(chip);
        }
        activeFilters.replaceChildren(...chips);
    };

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
        reflectActiveFilters();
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
        const state = paginationState(total, pageSize, page);
        const { pages, start } = state;
        page = state.page;
        const from = total ? start + 1 : 0;
        const to = state.end;

        if (pagination) pagination.hidden = !state.visible;
        const controls = pageList?.parentElement;
        if (controls) controls.hidden = !state.controls;

        if (pageStatus) {
            const template = root.dataset.showingTemplate ?? '{from}–{to} of {total}';
            pageStatus.textContent = template
                .replace('{from}', String(from))
                .replace('{to}', String(to))
                .replace('{total}', String(total));
        }

        const paginationSignature = `${pages}:${page}:${isCompactViewport()}`;
        if (pageList && paginationSignature !== lastPagination) {
            lastPagination = paginationSignature;
            const labelTemplate = pageList.dataset.pageLabel ?? 'Page {n}';
            pageList.innerHTML = pageItems(pages, page).map((item) => {
                if (item === '…') {
                    return '<span class="px-1 text-xs text-subtle">…</span>';
                }

                const current = item === page;
                const label = esc(labelTemplate.replace('{n}', String(item)));

                return `<button class="grid size-11 shrink-0 place-items-center rounded-full border border-line bg-surface-2 text-xs font-bold text-muted transition-colors hover:border-line-strong hover:text-fg" type="button" data-page="${item}" data-active="${current}" aria-label="${label}"${current ? ' aria-current="page"' : ''}>${item}</button>`;
            }).join('');
        }

        if (pagePrevious) pagePrevious.disabled = page <= 1;
        if (pageNext) pageNext.disabled = page >= pages;
    };

    const commitRender = (job: RenderJob) => {
        if (pendingRender !== job || signal.aborted) return;
        const nextCache = visiblePageCache(cardElements, job.visible, (entry) => {
            const element = job.created.get(entry);
            if (!element) throw new Error('Catalog render is missing a prepared card');
            return element;
        });
        const elements = [...nextCache.values()];
        const current = Array.from(grid.children);
        const changed = elements.length !== current.length || elements.some((element, index) => element !== current[index]);
        const focused = document.activeElement instanceof HTMLElement && grid.contains(document.activeElement)
            ? document.activeElement : null;

        if (changed) {
            const desired = new Set(elements);
            for (const element of elements) element.style.animation = 'none';
            const retained = current.some((element) => desired.has(element as HTMLElement));
            if (!retained) {
                const fragment = document.createDocumentFragment();
                fragment.append(...elements);
                grid.replaceChildren(fragment);
            } else {
                for (const element of current) {
                    if (!desired.has(element as HTMLElement)) element.remove();
                }
                let cursor = grid.firstElementChild;
                let additions = document.createDocumentFragment();
                const insertAdditions = () => {
                    if (additions.childNodes.length) {
                        grid.insertBefore(additions, cursor);
                        additions = document.createDocumentFragment();
                    }
                };
                for (const element of elements) {
                    if (element === cursor) {
                        insertAdditions();
                        cursor = cursor.nextElementSibling;
                    } else if (element.parentNode === grid) {
                        insertAdditions();
                        grid.insertBefore(element, cursor);
                    } else {
                        additions.append(element);
                    }
                }
                insertAdditions();
            }
        }

        cardElements = nextCache;
        pendingRender = null;
        job.created.clear();
        job.template?.content.replaceChildren();
        job.visible.length = 0;
        job.missing.length = 0;
        updateBusy();

        // Moving a retained focused card can reset focus; never steal it from a newer user action.
        if (focused && document.activeElement === document.body) {
            if (focused.isConnected) {
                focused.focus({ preventScroll: true });
            } else {
                const target = grid.hidden ? empty : grid;
                target?.setAttribute('tabindex', '-1');
                target?.focus({ preventScroll: true });
            }
        }
    };

    const renderPage = (visible: Entry[]) => {
        const missing = visible.filter((entry) => !cardElements.has(entry));
        const job: RenderJob = {
            visible,
            missing,
            created: new Map(),
            template: missing.length ? document.createElement('template') : null,
            index: 0,
            timer: 0
        };
        pendingRender = job;
        updateBusy();
        const synchronous = missing.length <= DEFAULT_PAGE_SIZE;
        const step = () => {
            if (pendingRender !== job || signal.aborted) return;
            if (!root.isConnected) {
                controller.abort();
                return;
            }
            try {
                const batch: Entry[] = [];
                const html: string[] = [];
                const started = performance.now();
                while (job.index < missing.length && batch.length < DEFAULT_PAGE_SIZE
                    && (synchronous || !batch.length || performance.now() - started < 8)) {
                    const entry = missing[job.index++];
                    batch.push(entry);
                    html.push(renderPluginCard(entry.item, lang, entry.order, t, { dependencyNames: names }));
                }
                if (batch.length && job.template) {
                    job.template.innerHTML = html.join('');
                    localizeRelativeDates(job.template.content, lang);
                    const elements = Array.from(job.template.content.children) as HTMLElement[];
                    if (elements.length !== batch.length) throw new Error('Catalog renderer returned invalid cards');
                    for (let index = 0; index < batch.length; index += 1) {
                        elements[index].style.animation = 'none';
                        job.created.set(batch[index], elements[index]);
                    }
                    job.template.content.replaceChildren();
                }
                if (job.index < missing.length) {
                    job.timer = window.setTimeout(step, 0);
                } else {
                    commitRender(job);
                }
            } catch (error) {
                if (pendingRender !== job || signal.aborted) return;
                cancelRender();
                console.warn('Could not render the catalog page', error);
                setFilteringAvailable(false);
                if (errorPanel) errorPanel.hidden = false;
                if (status) status.textContent = root.dataset.errorTemplate ?? '';
            }
        };
        if (synchronous) step();
        else job.timer = window.setTimeout(step, 0);
    };

    const apply = (updateUrl = true) => {
        if (signal.aborted) return;
        cancelRender();
        reflectActiveFilters();
        if (!loaded || !filteringAvailable) return;

        let ordered = sortedOrders.get(filters.sort);
        if (!ordered) {
            ordered = sortCards(entries.map((entry) => entry.data), filters.sort)
                .map((data) => entryFor.get(data)!);
            sortedOrders.set(filters.sort, ordered);
        }

        const matched = ordered.filter((entry) => matchesFilters(entry.data, filters));
        const total = matched.length;
        resultTotal = total;

        const state = paginationState(total, pageSize, page);
        page = state.page;
        const { start, end } = state;
        const visible = matched.slice(start, end);

        if (empty) empty.hidden = total > 0;
        grid.hidden = total === 0;
        renderPagination(total);

        if (status) {
            const template = total > 0
                ? root.dataset.foundTemplate ?? '{n}'
                : root.dataset.emptyTemplate ?? '';
            status.textContent = template.replace('{n}', String(total));
        }

        if (updateUrl) {
            syncUrl();
        }
        renderPage(visible);
    };

    const resetPage = () => {
        page = 1;
    };

    const scrollToResults = () => {
        grid.setAttribute('tabindex', '-1');
        grid.focus({ preventScroll: true });
        grid.scrollIntoView({
            block: 'start',
            behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
        });
    };

    search?.addEventListener('input', () => {
        if (!filteringAvailable) return;
        filters.query = search.value;
        resetPage();
        apply();
    }, { signal });

    root.addEventListener('dropdown:change', (event) => {
        if (!filteringAvailable) return;
        const detail = (event as CustomEvent<{ name?: string; value?: string }>).detail;
        if (!detail?.name || detail.value === undefined) return;

        if (detail.name === 'pageSize') {
            const nextSize = Number(detail.value);
            pageSize = PAGE_SIZES.includes(nextSize) ? nextSize : DEFAULT_PAGE_SIZE;
            resetPage();
            apply();
            scrollToResults();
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
            if (!filteringAvailable) return;
            filters.side = (button.dataset.filterSide ?? 'all') as SideFilter;
            resetPage();
            reflect();
            apply();
        }, { signal });
    }

    reset?.addEventListener('click', () => {
        if (!filteringAvailable) return;
        filters = { ...DEFAULT_FILTERS };
        resetPage();
        reflect();
        apply();
    }, { signal });

    activeFilters?.addEventListener('click', (event) => {
        if (!filteringAvailable) return;
        const button = (event.target as Element).closest<HTMLElement>('[data-remove-filter]');
        const key = button?.dataset.removeFilter as keyof CatalogFilters | undefined;
        if (!key || !Object.hasOwn(DEFAULT_FILTERS, key)) return;
        filters = { ...filters, [key]: DEFAULT_FILTERS[key] };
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
        if (!filteringAvailable || page <= 1) return;
        page -= 1;
        apply();
        scrollToResults();
    }, { signal });

    pageNext?.addEventListener('click', () => {
        if (!filteringAvailable || pageNext.disabled) return;
        page += 1;
        apply();
        scrollToResults();
    }, { signal });

    pageList?.addEventListener('click', (event) => {
        if (!filteringAvailable) return;
        const button = (event.target as HTMLElement).closest<HTMLButtonElement>('[data-page]');
        if (!button) return;

        const nextPage = parsePage(button.dataset.page ?? null);
        if (nextPage === page) return;
        page = nextPage;
        apply();
        scrollToResults();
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
        page = parsePage(nextParams.get('page'));
        applyView();
        normalizeFilters();
        reflect();
        apply(false);
        if (loaded && filteringAvailable) syncUrl();
    }, { signal });

    applyView();
    normalizeFilters();
    reflect();
    hydrateFreshnessBadges(grid);
    localizeRelativeDates(grid, lang);

    const indexUrl = root.dataset.indexUrl;
    if (!indexUrl) return;

    const load = async (reload = false) => {
        if (loading || signal.aborted) return;
        cancelRender();
        loading = true;
        setFilteringAvailable(false);
        updateBusy();
        if (errorPanel) errorPanel.hidden = true;
        if (retry) retry.disabled = true;

        try {
            const [payload, module] = await Promise.all([
                fetch(indexUrl, { cache: reload ? 'reload' : 'default', signal }).then((response) => {
                    if (!response.ok) throw new Error(`Catalog index responded with ${response.status}`);
                    return response.json() as Promise<{ items?: CatalogItem[] }>;
                }),
                import(`../i18n/${lang}.json`)
            ]);
            if (signal.aborted) return;
            if (!Array.isArray(payload.items)) throw new Error('Catalog index is missing its items');

            const dictionary = (module.default ?? module) as Record<string, unknown>;
            const translate = createDictionaryTranslator(dictionary);
            if (translate('catalog.new') === 'catalog.new') throw new Error('Catalog dictionary is unavailable');
            const items = payload.items.filter(isCatalogPlugin);
            names = dependencyNames(items);
            const nextEntries = items.map((item, index) => {
                const intro = staticIntros.get(localePath(lang, pluginRoute(item)));
                const withIntro = !Object.hasOwn(item.plugin, 'readmeIntro') && intro !== undefined
                    ? { ...item, plugin: { ...item.plugin, readmeIntro: intro } }
                    : item;
                return toEntry(withIntro, index, translate);
            });
            t = translate;
            entries = nextEntries;
            registerCatalogDownloads(root, items, lang, translate('catalog.anyVersion'));
            entryFor = new Map(entries.map((entry) => [entry.data, entry]));
            sortedOrders.clear();
            cardElements.clear();
            if (canReuseSSR) {
                const candidates = new Map<string, HTMLElement>();
                for (const element of grid.querySelectorAll<HTMLElement>('[data-card]')) {
                    const href = element.querySelector('h3 a')?.getAttribute('href');
                    if (href) candidates.set(href, element);
                }
                const matches: Array<{ entry: Entry; element: HTMLElement }> = [];
                for (const entry of entries) {
                    if (!candidates.size) break;
                    const href = localePath(lang, pluginRoute(entry.item));
                    const element = candidates.get(href);
                    if (element) {
                        matches.push({ entry, element });
                        candidates.delete(href);
                    }
                }
                if (matches.length) {
                    // Compare the entire hydrated card, not just its filter fields:
                    // a newer snapshot can change JAR URLs, constraints or dependency labels.
                    const template = document.createElement('template');
                    template.innerHTML = matches.map(({ entry }) => renderPluginCard(
                        entry.item, lang, entry.order, t, { dependencyNames: names, freshness: false }
                    )).join('');
                    hydrateFreshnessBadges(template.content);
                    localizeRelativeDates(template.content, lang);
                    const expected = Array.from(template.content.children);
                    for (let index = 0; index < matches.length; index += 1) {
                        const { entry, element } = matches[index];
                        if (element.isEqualNode(expected[index])) cardElements.set(entry, element);
                    }
                    template.content.replaceChildren();
                }
            }
            canReuseSSR = false;
            staticIntros.clear();
            loaded = true;
            setFilteringAvailable(true);
            normalizeFilters();
            reflect();
            apply(false);
            syncUrl();
        } catch (error) {
            if (signal.aborted) return;
            console.warn('Could not load the catalog or its translation dictionary', error);
            setFilteringAvailable(false);
            if (errorPanel) errorPanel.hidden = false;
            if (status) status.textContent = root.dataset.errorTemplate ?? '';
        } finally {
            loading = false;
            if (!signal.aborted) {
                updateBusy();
                if (retry) retry.disabled = false;
            }
        }
    };

    retry?.addEventListener('click', () => { void load(true); }, { signal });
    signal.addEventListener('abort', () => {
        window.clearTimeout(resizeTimer);
        cancelRender();
        loading = false;
        updateBusy();
        cardElements.clear();
        sortedOrders.clear();
        entryFor.clear();
        entries = [];
        names = new Map();
        staticIntros.clear();
        dropdownValues.clear();
        dropdownLabels.clear();
        dropdowns.clear();
        sideLabels.clear();
        if (activeController === controller) activeController = null;
    }, { once: true });
    void load();
}
