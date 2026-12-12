import { DEFAULT_REPO, formatDownloads, sameRepo, type CatalogItem } from './catalog-shared';
import { localeTag, type Lang, type Translator } from './locales';

/** Choose the plural form before formatting the count for the current locale. */
export function assetDownloads(count: number, lang: Lang, t: Translator): string {
    const form = new Intl.PluralRules(localeTag(lang)).select(count);
    const key = form === 'one' ? 'assetDownloadOne' : form === 'few' ? 'assetDownloadFew' : 'assetDownloads';
    return t(`detail.${key}`, { count: formatDownloads(count, lang) });
}

/**
 * Identifies official plugins only by their explicitly declared repository.
 *
 * @param item catalog plugin to classify
 * @returns whether a valid repository matches the official publisher
 */
export function isOfficialPlugin(item: CatalogItem): boolean {
    return sameRepo(item.plugin.repo, DEFAULT_REPO);
}

/** Keep the standalone development template reachable without listing it as an installable plugin. */
export function isCatalogPlugin(item: CatalogItem): boolean {
    return item.id !== 'avrix-example' || !isOfficialPlugin(item);
}

/** Return the author's README introduction unchanged, without metadata or translated substitutes. */
export function readmeIntro(item: CatalogItem): string {
    return item.plugin.info?.intro ?? item.plugin.readmeIntro ?? '';
}

const previewCache = new WeakMap<CatalogItem, { source: string; text: string }>();

function plainInlineHtml(text: string): string {
    // Only recognized, paired formatting tags are markup; unknown examples stay literal.
    const tags = [...text.matchAll(/<(\/?)(a|b|strong|em|i|span|code|u|s|del|ins|small|sub|sup|mark|kbd|samp|var)(?=[\s>])(?:[^<>"']|"[^"]*"|'[^']*')*>|<br\s*\/?>/gi)];
    if (tags.length === 0) return text;

    const pending = new Map<string, number[]>();
    const paired = new Set<number>();
    for (const [index, tag] of tags.entries()) {
        if (!tag[2]) continue;
        const name = tag[2].toLowerCase();
        const openings = pending.get(name) ?? [];
        if (tag[1]) {
            const opening = openings.pop();
            if (opening !== undefined) {
                paired.add(opening);
                paired.add(index);
            }
        } else {
            openings.push(index);
            pending.set(name, openings);
        }
    }

    const parts: string[] = [];
    let offset = 0;
    for (const [index, tag] of tags.entries()) {
        parts.push(text.slice(offset, tag.index));
        if (!tag[2]) parts.push(' ');
        else if (!paired.has(index)) parts.push(tag[0]);
        offset = tag.index + tag[0].length;
    }
    parts.push(text.slice(offset));
    return parts.join('');
}

/**
 * Returns readable introductory README text without inline Markdown or paired HTML formatting.
 * Code and angle-bracket examples remain text; callers must escape HTML output.
 *
 * @param item plugin whose original README introduction supplies the preview
 * @returns author-provided text with soft line breaks joined, without metadata substitutes
 */
export function readmePreview(item: CatalogItem): string {
    const source = readmeIntro(item);
    const cached = previewCache.get(item);
    if (cached?.source === source) return cached.text;

    // Protect literal code and escaped punctuation from subsequent Markdown replacements.
    let marker = '\u0000';
    while (source.includes(marker)) marker += '\u0001';
    const literals: string[] = [];
    const protect = (value: string): string => `${marker}${literals.push(value) - 1}${marker}`;
    let text = source
        .replace(/\\([\\`*{}\[\]()#+\-.!_<>~])|(?<!`)(`+)(?!`)([\s\S]*?)(?<!`)\2(?!`)/g,
            (_match, escaped: string | undefined, _ticks: string, value: string) => {
                if (escaped !== undefined) return protect(escaped);
                const code = value.replace(/\r\n?|\n/g, ' ');
                return protect(code.startsWith(' ') && code.endsWith(' ') && /\S/.test(code)
                    ? code.slice(1, -1) : code);
            });
    text = plainInlineHtml(text)
        .replace(/\s+/g, ' ')
        .trim()
        .replace(/!?\[([^\]\n]*)\]\([^()\n]*(?:\([^()\n]*\)[^()\n]*)*\)/g, '$1')
        .replace(/<((?:https?:\/\/|mailto:)[^<>\s]+)>/gi, (_match, value: string) => value.replace(/^mailto:/i, ''))
        .replace(/\*\*(?=\S)(.+?)(?<=\S)\*\*/g, '$1')
        .replace(/(?<![\p{L}\p{N}_])__(?=\S)(.+?)(?<=\S)__(?![\p{L}\p{N}_])/gu, '$1')
        .replace(/\*(?=\S)([^*]*?\S)\*/g, '$1')
        .replace(/(?<![\p{L}\p{N}_])_(?=\S)([^_]*?\S)_(?![\p{L}\p{N}_])/gu, '$1')
        .replace(/~~(?=\S)(.+?)(?<=\S)~~/g, '$1');

    // Split rather than interpret author text as HTML, including literal "<...>" examples.
    text = text.split(marker).map((part, index) => (
        index % 2 === 1 ? literals[Number(part)] : part
    )).join('');
    previewCache.set(item, { source, text });
    return text;
}
