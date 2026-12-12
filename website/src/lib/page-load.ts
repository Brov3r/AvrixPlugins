const registered = new Set<string>();

/**
 * Runs a setup callback on the initial page load and after every client-side
 * navigation performed by the Astro ClientRouter.
 *
 * Component scripts are executed only once per session, so any DOM-dependent
 * setup has to be repeated whenever the document is swapped. The key keeps a
 * callback from being registered twice when its bundle is executed again.
 *
 * @param key unique identifier of the callback owner
 * @param callback setup function for the current document
 */
export function onPageLoad(key: string, callback: () => void): void {
    if (registered.has(key)) return;

    registered.add(key);
    document.addEventListener('astro:page-load', callback);
}
