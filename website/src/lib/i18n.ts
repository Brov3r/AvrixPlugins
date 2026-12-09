import {
    createDictionaryTranslator,
    DEFAULT_LOCALE,
    LOCALES,
    type Lang,
    type Translator
} from './locales';

export * from './locales';

const modules = import.meta.glob<{ default: Record<string, unknown> }>('../i18n/*.json', {
    eager: true
});

const DICTIONARIES = Object.fromEntries(
    Object.entries(modules)
        .filter(([path]) => !path.endsWith('/locales.json'))
        .map(([path, module]) => [
            path.slice(path.lastIndexOf('/') + 1).replace(/\.json$/, ''),
            module.default
        ])
) as Record<Lang, Record<string, unknown>>;

for (const locale of LOCALES) {
    if (!DICTIONARIES[locale]) {
        throw new Error(`Missing translation dictionary for locale "${locale}".`);
    }
}

const unregistered = Object.keys(DICTIONARIES).filter((locale) => !(LOCALES as string[]).includes(locale));
if (unregistered.length > 0) {
    throw new Error(`Translation dictionaries are missing from locales.json: ${unregistered.join(', ')}.`);
}

const TRANSLATORS = Object.fromEntries(
    LOCALES.map((locale) => [
        locale,
        createDictionaryTranslator(DICTIONARIES[locale], DICTIONARIES[DEFAULT_LOCALE])
    ])
) as Record<Lang, Translator>;

/**
 * Returns a translated string, falling back to the default locale and then to
 * the key itself.
 *
 * @param lang interface language
 * @param key dot-separated dictionary key
 * @param variables optional interpolation values
 * @returns translated string
 */
export function translate(lang: Lang, key: string, variables?: Record<string, string | number>): string {
    return TRANSLATORS[lang](key, variables);
}

/**
 * Creates a translator bound to one language.
 *
 * @param lang interface language
 * @returns translation function
 */
export function createTranslator(lang: Lang): Translator {
    return TRANSLATORS[lang];
}
