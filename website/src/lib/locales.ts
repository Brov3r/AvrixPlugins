import localeConfig from '../i18n/locales.json';

export interface LocaleLabel {
    label: string;
    htmlLang: string;
    flag: string;
    ogLocale: string;
    dir?: 'ltr' | 'rtl';
}

export type Translator = (key: string, variables?: Record<string, string | number>) => string;

/**
 * Supported interface language codes.
 *
 * Locale metadata lives in `src/i18n/locales.json`; adding a language only
 * requires a new dictionary file and an entry in that manifest.
 */
export type Lang = keyof typeof localeConfig.locales;

export const LOCALES = Object.keys(localeConfig.locales) as Lang[];

export const DEFAULT_LOCALE = localeConfig.defaultLocale as Lang;

export const LOCALE_LABELS = localeConfig.locales as Record<Lang, LocaleLabel>;

if (!LOCALES.includes(DEFAULT_LOCALE)) {
    throw new Error(`Default locale "${DEFAULT_LOCALE}" is not listed in locales.json.`);
}

for (const locale of LOCALES) {
    const meta = LOCALE_LABELS[locale];
    if (!meta?.label || !meta.htmlLang || !meta.flag || !meta.ogLocale) {
        throw new Error(`Incomplete locale metadata for "${locale}" in locales.json.`);
    }
}

/**
 * Checks whether a value is a supported locale code.
 *
 * @param value candidate locale code
 * @returns true when the value is a supported locale
 */
export function isLocale(value: unknown): value is Lang {
    return typeof value === 'string' && (LOCALES as string[]).includes(value);
}

/**
 * Resolves the active locale from a URL pathname.
 *
 * @param pathname browser pathname
 * @param base deployment base path
 * @returns supported locale code
 */
export function langFromPath(pathname: string, base = '/'): Lang {
    const relative = pathname.startsWith(base) ? pathname.slice(base.length) : pathname.replace(/^\/+/, '');
    const [first] = relative.split('/').filter(Boolean);

    return isLocale(first) ? first : DEFAULT_LOCALE;
}

/**
 * Returns the BCP-47 tag used by Intl formatters.
 *
 * @param lang interface language
 * @returns locale tag such as en-US or zh-CN
 */
export function localeTag(lang: Lang): string {
    return LOCALE_LABELS[lang].htmlLang;
}

/**
 * Builds a path for a localized route.
 *
 * @param lang interface language
 * @param route route relative to the locale root
 * @returns absolute path including the deployment base
 */
export function localePath(lang: Lang, route = ''): string {
    const base = import.meta.env.BASE_URL || '/';
    const clean = route.replace(/^\/+/, '');
    const prefix = lang === DEFAULT_LOCALE ? '' : `${lang}/`;

    return `${base}${prefix}${clean}`.replace(/\/{2,}/g, '/');
}

function lookup(dictionary: Record<string, unknown>, key: string): string | undefined {
    let current: unknown = dictionary;

    for (const part of key.split('.')) {
        if (!current || typeof current !== 'object' || Array.isArray(current)) return undefined;
        current = (current as Record<string, unknown>)[part];
    }

    return typeof current === 'string' ? current : undefined;
}

function interpolate(value: string, variables?: Record<string, string | number>): string {
    if (!variables) return value;

    return value.replace(/\{(\w+)\}/g, (match, name: string) => (
        Object.prototype.hasOwnProperty.call(variables, name) ? String(variables[name]) : match
    ));
}

/**
 * Builds a translator from one or two dictionaries.
 *
 * A fallback dictionary can be supplied for missing keys. This helper does not
 * load any dictionary itself, so the browser bundle only needs the active one.
 *
 * @param dictionary primary dictionary
 * @param fallback optional fallback dictionary
 * @returns translation function
 */
export function createDictionaryTranslator(
    dictionary: Record<string, unknown>,
    fallback?: Record<string, unknown>
): Translator {
    return (key, variables) => {
        const value = lookup(dictionary, key)
            ?? (fallback ? lookup(fallback, key) : undefined)
            ?? key;

        return interpolate(value, variables);
    };
}

/**
 * Returns alternate locale routes for a page, including the current one.
 *
 * @param route route relative to the locale root
 * @returns localized hrefs keyed by locale
 */
export function alternatePaths(route = ''): Record<Lang, string> {
    return Object.fromEntries(
        LOCALES.map((locale) => [locale, localePath(locale, route)])
    ) as Record<Lang, string>;
}
