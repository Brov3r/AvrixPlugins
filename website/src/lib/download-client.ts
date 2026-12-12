import type { CatalogItem } from './catalog-shared';
import { downloadOptions } from './dependencies';
import type { Lang } from './locales';
import { onPageLoad } from './page-load';

type DownloadOption = ReturnType<typeof downloadOptions>[number];

interface CatalogDownloads {
    items: CatalogItem[];
    byId: Map<string, CatalogItem>;
    lang: Lang;
    anyVersion: string;
}

let catalogs = new WeakMap<HTMLElement, CatalogDownloads>();
const staticDownloads = new WeakMap<HTMLDialogElement, Map<string, DownloadOption>>();
let initialized = false;
let returnFocus: HTMLElement | null = null;
let activeDialog: HTMLDialogElement | null = null;

function isDownloadOption(value: unknown): value is DownloadOption {
    if (!value || typeof value !== 'object') return false;
    const option = value as Record<string, unknown>;
    return ['id', 'title', 'file', 'url', 'source', 'game', 'loader']
        .every((key) => typeof option[key] === 'string')
        && Array.isArray(option.libraries)
        && option.libraries.every((library: unknown) => {
            if (!library || typeof library !== 'object') return false;
            const entry = library as Record<string, unknown>;
            return typeof entry.name === 'string'
                && ['file', 'url', 'source'].every((key) => entry[key] === undefined || typeof entry[key] === 'string');
        });
}

function readStaticDownloads(dialog: HTMLDialogElement): Map<string, DownloadOption> {
    const cached = staticDownloads.get(dialog);
    if (cached) return cached;
    const entries = new Map<string, DownloadOption>();
    staticDownloads.set(dialog, entries);
    const json = dialog.querySelector<HTMLScriptElement>('script[type="application/json"][data-download-options]');
    if (!json) return entries;
    try {
        const values: unknown = JSON.parse(json.textContent ?? '[]');
        if (Array.isArray(values)) {
            for (const value of values) {
                if (isDownloadOption(value)) entries.set(value.id, value);
            }
        }
    } catch (error) {
        console.warn('Could not read the embedded download options; direct downloads remain available', error);
    }
    return entries;
}

function prepareDialogs(): void {
    for (const dialog of document.querySelectorAll<HTMLDialogElement>('dialog[data-downloads]')) {
        readStaticDownloads(dialog);
    }
}

function resolveDownload(trigger: HTMLAnchorElement, dialog: HTMLDialogElement): DownloadOption | undefined {
    const id = trigger.dataset.downloadId;
    if (!id) return undefined;
    const root = trigger.closest<HTMLElement>('[data-catalog]');
    const catalog = root ? catalogs.get(root) : undefined;
    if (catalog) {
        // Never substitute an older embedded option for a registered catalog.
        const item = catalog.byId.get(id);
        return item ? downloadOptions(catalog.items, catalog.lang, catalog.anyVersion, [item])[0] : undefined;
    }
    return readStaticDownloads(dialog).get(id);
}

function downloadUrl(value: string | undefined): string | undefined {
    if (!value) return undefined;
    try {
        const url = new URL(value, document.baseURI);
        return url.protocol === 'https:' || url.protocol === 'http:' ? url.href : undefined;
    } catch {
        return undefined;
    }
}

function populateDialog(dialog: HTMLDialogElement, entry: DownloadOption, url: string): boolean {
    const title = dialog.querySelector<HTMLElement>('#download-title');
    const source = dialog.querySelector<HTMLElement>('[data-source]');
    const file = dialog.querySelector<HTMLElement>('[data-file]');
    const game = dialog.querySelector<HTMLElement>('[data-game]');
    const loader = dialog.querySelector<HTMLElement>('[data-loader]');
    const main = dialog.querySelector<HTMLAnchorElement>('[data-main]');
    const libraries = dialog.querySelector<HTMLElement>('[data-libraries]');
    const list = dialog.querySelector<HTMLElement>('[data-list]');
    const template = dialog.querySelector<HTMLTemplateElement>('template');
    if (!title || !source || !file || !game || !loader || !main || !libraries || !list || !template) return false;

    const rows = document.createDocumentFragment();
    for (const library of entry.libraries) {
        const row = template.content.cloneNode(true) as DocumentFragment;
        const name = row.querySelector('strong');
        const description = row.querySelector('p');
        const action = row.querySelector('a');
        const unavailable = row.querySelector<HTMLElement>('span');
        if (!name || !description || !action || !unavailable) return false;
        name.textContent = library.name;
        description.textContent = [library.file, library.source].filter(Boolean).join(' · ');
        const libraryUrl = downloadUrl(library.url);
        if (libraryUrl) {
            action.href = libraryUrl;
            action.setAttribute('aria-label', `${action.textContent?.trim()} ${library.name}`);
        } else {
            action.remove();
            unavailable.hidden = false;
        }
        rows.append(row);
    }

    title.textContent = entry.title;
    source.textContent = entry.source;
    file.textContent = entry.file;
    game.textContent = entry.game;
    loader.textContent = entry.loader;
    main.href = url;
    libraries.hidden = !entry.libraries.length;
    list.replaceChildren(rows);
    return true;
}

function handleClick(event: MouseEvent): void {
    if (!(event.target instanceof Element)) return;
    const dialog = document.querySelector<HTMLDialogElement>('dialog[data-downloads]');
    if (!dialog) return;
    if (event.target === dialog && dialog.open) {
        const bounds = dialog.getBoundingClientRect();
        if (event.clientX < bounds.left || event.clientX > bounds.right
            || event.clientY < bounds.top || event.clientY > bounds.bottom) dialog.close();
        return;
    }
    if (event.defaultPrevented || event.button || event.ctrlKey || event.shiftKey || event.altKey || event.metaKey) return;
    const trigger = event.target.closest<HTMLAnchorElement>('a[href][data-download-id]');
    if (!trigger || (trigger.target && trigger.target !== '_self') || typeof dialog.showModal !== 'function' || dialog.open) return;
    try {
        const entry = resolveDownload(trigger, dialog);
        const url = entry && downloadUrl(entry.url);
        // Cached HTML can coexist with a newer index. Intercept only the exact
        // download represented by the actual link.
        if (!entry || !url || trigger.href !== url || !populateDialog(dialog, entry, url)) return;
        returnFocus = trigger;
        activeDialog = dialog;
        dialog.showModal();
        event.preventDefault();
        dialog.scrollTop = 0;
    } catch (error) {
        activeDialog = null;
        returnFocus = null;
        console.warn('Could not open the download dialog; using the direct download', error);
    }
}

/**
 * Registers the already-loaded catalog for downloads inside its current root.
 * Options are projected only for the clicked item, using this catalog to resolve
 * dependencies instead of retaining a catalog from another page.
 *
 * @param root catalog element containing the dynamic download links
 * @param items complete loaded index, including available plugin dependencies
 * @param lang language used for download labels and file sizes
 * @param anyVersion localized label for unrestricted compatibility
 */
export function registerCatalogDownloads(root: HTMLElement, items: CatalogItem[], lang: Lang, anyVersion: string): void {
    // Ignore a late index response belonging to a document that already left.
    if (!root.isConnected || root.ownerDocument !== document) return;
    catalogs.set(root, { items, byId: new Map<string, CatalogItem>(items.map((item) => [item.id, item])), lang, anyVersion });
    initDownloadDialogs();
}

/**
 * Initializes delegated download handling once and reads each page's embedded
 * options once, leaving direct links untouched when enhancement is unavailable.
 */
export function initDownloadDialogs(): void {
    if (initialized) return;
    initialized = true;
    prepareDialogs();
    onPageLoad('download-dialogs', prepareDialogs);
    document.addEventListener('click', handleClick);
    document.addEventListener('close', (event) => {
        if (event.target !== activeDialog) return;
        const trigger = returnFocus;
        activeDialog = null;
        returnFocus = null;
        if (trigger?.isConnected) trigger.focus({ preventScroll: true });
    }, true);
    document.addEventListener('astro:before-swap', () => {
        const dialog = activeDialog;
        // The incoming page owns focus, and no catalog registration survives it.
        activeDialog = null;
        returnFocus = null;
        catalogs = new WeakMap();
        dialog?.close();
    });
}
