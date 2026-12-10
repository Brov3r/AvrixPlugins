import { formatRelativeDate } from './catalog-shared';
import { DEFAULT_LOCALE, isLocale, type Lang } from './locales';

const RELATIVE_DATE_SELECTOR = '[data-relative-date]';

/**
 * Resolves the language of the current document.
 *
 * @returns supported locale code or the default locale
 */
function documentLang(): Lang {
    const lang = document.documentElement.dataset.lang;
    return isLocale(lang) ? lang : DEFAULT_LOCALE;
}

/**
 * Replaces server-rendered absolute dates with localized relative dates.
 *
 * Cached HTML always keeps the absolute GitHub timestamp so it never contains
 * stale phrases such as "5 minutes ago". The browser upgrades every marked
 * element on load and after each catalog re-render.
 *
 * @param root subtree that contains date elements
 * @param lang interface language; defaults to the document language
 */
export function localizeRelativeDates(root: ParentNode, lang: Lang = documentLang()): void {
    for (const element of root.querySelectorAll<HTMLElement>(RELATIVE_DATE_SELECTOR)) {
        const value = element.dataset.relativeDate;
        if (!value) continue;

        element.textContent = formatRelativeDate(value, lang);
    }
}
