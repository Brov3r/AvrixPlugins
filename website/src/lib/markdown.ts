/**
 * Minimal Markdown renderer for README sections and GitHub release notes.
 *
 * The source is HTML-escaped before formatting is applied. README-only HTML
 * patterns are rebuilt from validated values, never inserted as raw markup.
 */

import { esc } from './html';
import { iconMarkup } from './icons';

const SAFE_URL = /^(https?:\/\/|mailto:)/i;
const README_IMAGE = /^!\[((?:\\.|[^\]\\])*)]\(\s*(?:<([^<>\r\n]+)>|((?:\\[^\r\n]|[^\s()\\])+))\s*(?:(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')\s*)?\)/;
const ALERT_MARKER = /^ {0,3}> {0,4}\[!([a-z]+)\][ \t]*$/i;
const ALERT_QUOTE = /^ {0,3}>[ \t]?(.*)$/;
const ALERT_TYPES = new Map<string, { icon: string; title: string }>([
    ['note', { icon: 'info', title: 'Note' }],
    ['tip', { icon: 'lightbulb', title: 'Tip' }],
    ['important', { icon: 'message-square', title: 'Important' }],
    ['warning', { icon: 'alert-triangle', title: 'Warning' }],
    ['caution', { icon: 'flame', title: 'Caution' }],
]);

export interface MarkdownOptions {
    resolveLink?: (url: string) => string;
    /** Rebuild the centered author headings and image blocks used in READMEs. */
    readme?: boolean;
}

function htmlValue(value: string): string {
    const named: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };
    return value.replace(/&(amp|lt|gt|quot|apos|#\d+|#x[0-9a-f]+);/gi, (entity, name: string) => {
        const key = name.toLowerCase();
        if (named[key]) return named[key];
        const code = key.startsWith('#x') ? Number.parseInt(key.slice(2), 16) : Number.parseInt(key.slice(1), 10);
        return code <= 0x10ffff ? String.fromCodePoint(code) : entity;
    });
}

function attributes(source: string): Record<string, string> | null {
    const values: Record<string, string> = Object.create(null);
    const text = source.replace(/\/\s*$/, '');
    let cursor = 0;
    for (const match of text.matchAll(/\s+([a-z_:][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')/gi)) {
        const name = match[1].toLowerCase();
        if (text.slice(cursor, match.index).trim() || Object.hasOwn(values, name)) return null;
        values[name] = htmlValue(match[2] ?? match[3]);
        cursor = match.index + match[0].length;
    }
    return text.slice(cursor).trim() ? null : values;
}

function readmeUrl(value: string, resolveLink?: (url: string) => string): string {
    const input = value.trim();
    if (!input || /[\\\u0000-\u001f\u007f]/.test(value) || input.startsWith('//')) return '';
    const resolved = (resolveLink ? resolveLink(input) : input).trim();
    if (!resolved || /[\\\u0000-\u001f\u007f]/.test(resolved)) return '';
    if (resolved.startsWith('#')) return resolved;
    if (!/^(?:https?:\/\/|mailto:)/i.test(resolved)) return '';
    try {
        const url = new URL(resolved);
        return !url.username && !url.password ? resolved : '';
    } catch {
        return '';
    }
}

function readmeImage(source: string, resolveLink?: (url: string) => string): string | null {
    const match = /^<img\b((?:"[^"]*"|'[^']*'|[^"'<>])*)>$/i.exec(source);
    const values = match ? attributes(match[1]) : null;
    if (!values?.src) return null;
    return readmeImageValues(values.src, values.alt ?? '', resolveLink);
}

function readmeImageValues(source: string, alt: string, resolveLink?: (url: string) => string): string | null {
    const src = readmeUrl(source);
    if (src) {
        const url = new URL(src, 'https://img.shields.io/');
        if (url.protocol === 'https:' && url.hostname === 'img.shields.io' && !url.port && !src.startsWith('#')) {
            return `<img class="inline-block" loading="lazy" decoding="async" src="${esc(src)}" alt="${esc(alt)}">`;
        }
    }
    const href = readmeUrl(source, resolveLink);
    return /^https?:\/\//i.test(href)
        ? `<a href="${esc(href)}" target="_blank" rel="noopener noreferrer">${esc(alt || source)}</a>`
        : null;
}

function centeredReadmeContent(source: string, resolveLink?: (url: string) => string): string | null {
    // A strict, small grammar keeps unknown HTML and code examples on the escaped path.
    if (/^ {0,3}(?:`{3,}|~{3,})/m.test(source)) return null;
    const output: string[] = [];
    let remaining = source;
    while (remaining) {
        const text = /^[^<`]+/.exec(remaining);
        const code = /^(`+)([\s\S]*?)\1(?!`)/.exec(remaining);
        const heading = /^<h1\s*>([^<]*)<\/h1\s*>/i.exec(remaining);
        const image = /^<img\b(?:"[^"]*"|'[^']*'|[^"'<>])*>/i.exec(remaining);
        const link = /^<a\b((?:"[^"]*"|'[^']*'|[^"'<>])*)>([\s\S]*?)<\/a\s*>/i.exec(remaining);
        let consumed = '';
        if (text) {
            consumed = text[0];
            output.push(esc(htmlValue(consumed)));
        } else if (code) {
            consumed = code[0];
            output.push(`<code>${esc(code[2])}</code>`);
        } else if (heading) {
            consumed = heading[0];
            if (heading[1].trim()) output.push(`<h3>${esc(htmlValue(heading[1]))}</h3>`);
        } else if (image) {
            consumed = image[0];
            const markup = readmeImage(consumed, resolveLink);
            if (markup === null) return null;
            output.push(markup);
        } else if (link) {
            consumed = link[0];
            const values = attributes(link[1]);
            const href = values?.href ? readmeUrl(values.href, resolveLink) : '';
            const label = link[2].trim();
            const imageMarkup = /^<img\b/i.test(label) ? readmeImage(label, resolveLink) : null;
            if (!href || (label.includes('<') && !imageMarkup) || imageMarkup?.startsWith('<a ')) return null;
            output.push(`<a href="${esc(href)}" target="_blank" rel="noopener noreferrer">${imageMarkup ?? esc(htmlValue(label))}</a>`);
        } else {
            return null;
        }
        remaining = remaining.slice(consumed.length);
    }
    return `<div class="text-center">${output.join('')}</div>`;
}

function centeredReadmeBlock(lines: string[], start: number, resolveLink?: (url: string) => string) {
    const opening = /^ {0,3}<(div|p)\s+align\s*=\s*(["'])center\2\s*>(.*)$/i.exec(lines[start]);
    if (!opening) return null;
    const closing = new RegExp(`</${opening[1]}\\s*>`, 'i');
    const body: string[] = [];
    for (let end = start; end < lines.length; end += 1) {
        const line = end === start ? opening[3] : lines[end];
        const match = closing.exec(line);
        if (match) {
            if (line.slice(match.index + match[0].length).trim()) return null;
            body.push(line.slice(0, match.index));
            const html = centeredReadmeContent(body.join('\n'), resolveLink);
            return html === null ? null : { html, end };
        }
        body.push(line);
    }
    return null;
}

function repositoryImagePath(value: string, base = ''): string | null {
    let path = htmlValue(value).trim();
    if (!path || /^[a-z][a-z0-9+.-]*:|^\/\//i.test(path)) return null;
    try {
        path = decodeURIComponent(path.split(/[?#]/, 1)[0]);
    } catch {
        return null;
    }
    if (/[\\\u0000-\u001f\u007f]/.test(path) || /^[a-z][a-z0-9+.-]*:|^\/\//i.test(path)) return null;
    const parts: string[] = [];
    for (const part of `${path.startsWith('/') ? '' : base ? `${base}/` : ''}${path.replace(/^\//, '')}`.split('/')) {
        if (!part || part === '.') continue;
        if (part === '..') {
            if (!parts.length) return null;
            parts.pop();
        } else {
            parts.push(part);
        }
    }
    return parts.length ? parts.join('/') : null;
}

function galleryImagePath(value: string, base = ''): string | null {
    const path = htmlValue(value).trim();
    if (/^https?:\/\//i.test(path)) {
        if (/[\\\u0000-\u001f\u007f]/.test(path)) return null;
        try {
            const url = new URL(path);
            return !url.username && !url.password ? url.href : null;
        } catch {
            return null;
        }
    }
    return repositoryImagePath(value, base);
}

/**
 * Identifies sections consisting entirely of images already shown in the gallery.
 *
 * Only image syntax and neutral centered wrappers are consumed. Text, links,
 * code, videos and unknown markup keep the entire author section visible.
 *
 * @param source original section Markdown
 * @param gallery module location, resolved README path and published gallery image paths
 * @returns whether the section and its heading are redundant with the gallery
 */
export function isGalleryOnlyReadmeSection(source: string, gallery: {
    source?: string | null;
    readmePath?: string | null;
    images?: readonly string[];
}): boolean {
    const images = new Set((gallery.images ?? []).map((image) => galleryImagePath(image)).filter(Boolean));
    if (!images.size) return false;
    const readme = gallery.readmePath ? repositoryImagePath(gallery.readmePath) : null;
    const module = gallery.source ? repositoryImagePath(gallery.source) : '';
    if ((gallery.readmePath && !readme) || module === null) return false;
    const base = readme ? readme.slice(0, readme.lastIndexOf('/') + 1) : module;
    const wrappers: string[] = [];
    let remaining = source;
    let offset = 0;
    let count = 0;
    while (remaining) {
        const whitespace = /^\s*/.exec(remaining)![0];
        remaining = remaining.slice(whitespace.length);
        offset += whitespace.length;
        if (!remaining) break;
        const lineStart = source.lastIndexOf('\n', offset - 1) + 1;
        if (!wrappers.length && /^(?: {4}| {0,3}\t)/.test(source.slice(lineStart, offset))) return false;
        const opening = /^<(div|p)\s+align\s*=\s*(["'])center\2\s*>/i.exec(remaining);
        const closing = /^<\/(div|p)\s*>/i.exec(remaining);
        const image = /^<img\b((?:"[^"]*"|'[^']*'|[^"'<>])*)>/i.exec(remaining);
        const markdown = README_IMAGE.exec(remaining);
        let consumed = '';
        if (opening) {
            consumed = opening[0];
            wrappers.push(opening[1].toLowerCase());
        } else if (closing) {
            consumed = closing[0];
            if (wrappers.pop() !== closing[1].toLowerCase()) return false;
        } else if (image || markdown) {
            consumed = image?.[0] ?? markdown![0];
            const values = image ? attributes(image[1]) : null;
            const path = image ? values?.src : (markdown![2] ?? markdown![3]).replace(/\\([\\ ()])/g, '$1');
            if (!path || !images.has(galleryImagePath(path, base) ?? '')) return false;
            count += 1;
        } else {
            return false;
        }
        remaining = remaining.slice(consumed.length);
        offset += consumed.length;
    }
    return count > 0 && wrappers.length === 0;
}

function inline(text: string, resolveLink?: (url: string) => string): string {
    return text
        .replace(/!\[([^\]]*)]\(([^)\s]+)(?:\s+[^)]*)?\)/g, '$1')
        .replace(/`([^`]+)`/g, '<code>$1</code>')
        .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
        .replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>')
        .replace(
            /\[([^\]]+)]\(([^)\s]+)(?:\s+[^)]*)?\)/g,
            (_match, label: string, url: string) => {
                const resolved = resolveLink ? resolveLink(url) : (SAFE_URL.test(url) ? url : '');
                return resolved
                    ? `<a href="${esc(resolved)}" target="_blank" rel="noopener noreferrer">${label}</a>`
                    : label;
            }
        )
        .replace(/(^|[\s(])(https?:\/\/[^\s<)]+)/g, '$1<a href="$2" target="_blank" rel="noopener noreferrer">$2</a>');
}

function splitTableRow(row: string): string[] {
    const cells: string[] = [];
    let cell = '';
    for (let index = 1; index < row.length; index += 1) {
        const char = row[index];
        if (char === '\\' && row[index + 1] === '\\') {
            cell += '\\\\';
            index += 1;
        } else if (char === '\\' && row[index + 1] === '|') {
            cell += '|';
            index += 1;
        } else if (char === '|') {
            cells.push(cell.trim());
            cell = '';
        } else {
            cell += char;
        }
    }
    if (cell.trim()) cells.push(cell.trim());
    return cells;
}

function renderTable(rows: string[], resolveLink?: (url: string) => string): string {
    const parsed = rows
        .map(splitTableRow)
        .filter((cells) => cells.some(Boolean));

    if (!parsed.length) return '';

    const separator = parsed[1] && parsed[1].every((cell) => /^:?-{2,}:?$/.test(cell));
    const header = parsed[0];
    const body = separator ? parsed.slice(2) : parsed.slice(1);
    const alignments = separator
        ? parsed[1].map((cell) => {
            const left = cell.startsWith(':');
            const right = cell.endsWith(':');
            if (left && right) return 'center';
            return right ? 'right' : '';
        })
        : [];

    const align = (index: number) => (alignments[index] ? ` style="text-align:${alignments[index]}"` : '');
    const head = header
        .map((cell, index) => `<th${align(index)}>${inline(cell, resolveLink)}</th>`)
        .join('');
    const bodyHtml = body
        .map((cells) => `<tr>${header
            .map((_, index) => `<td${align(index)}>${inline(cells[index] || '', resolveLink)}</td>`)
            .join('')}</tr>`)
        .join('');

    return `<div class="table-wrap"><table><thead><tr>${head}</tr></thead><tbody>${bodyHtml}</tbody></table></div>`;
}

function inlineLine(line: string, resolveLink?: (url: string) => string): string {
    const hardBreak = /(?: {2,}|\\)$/.test(line);
    const content = hardBreak ? line.replace(/(?: {2,}|\\)$/, '') : line.trimEnd();
    return inline(content.trimStart(), resolveLink) + (hardBreak ? '<br>' : '');
}

/**
 * Renders a Markdown document with a small supported subset of syntax.
 *
 * Supported: headings, paragraphs, emphasis, inline code, fenced code,
 * ordered and unordered lists, tables, blockquotes, GitHub alerts,
 * horizontal rules and links.
 *
 * @param source raw Markdown text
 * @param options optional relative link resolver and README-only block support
 * @returns safe HTML
 */
export function renderMarkdown(source: string, options: MarkdownOptions = {}): string {
    return renderBlocks(source, options, true);
}

function renderBlocks(source: string, options: MarkdownOptions, allowAlerts: boolean): string {
    const { resolveLink } = options;
    const text = String(source ?? '').replace(/\r\n?/g, '\n');
    if (!text.trim()) return '';

    const rawLines = text.split('\n');
    const lines = rawLines.map(esc);
    const html: string[] = [];
    let paragraph: string[] = [];
    const lists: Array<{
        type: 'ul' | 'ol';
        start: number;
        indent: number;
        contentIndent: number;
        items: string[];
    }> = [];
    let code: { marker: string; length: number; lines: string[] } | null = null;
    let table: string[] | null = null;

    const flushParagraph = () => {
        if (!paragraph.length) return;
        html.push(`<p>${paragraph.join(' ')}</p>`);
        paragraph = [];
    };

    const closeList = () => {
        const list = lists.pop();
        if (!list) return;
        const start = list.type === 'ol' && list.start !== 1 ? ` start="${list.start}"` : '';
        const rendered = `<${list.type}${start}>${list.items.map((item) => `<li>${item}</li>`).join('')}</${list.type}>`;
        const parent = lists.at(-1);
        if (parent) parent.items[parent.items.length - 1] += rendered;
        else html.push(rendered);
    };

    const flushList = () => {
        while (lists.length) closeList();
    };

    const flushTable = () => {
        if (!table) return;
        html.push(renderTable(table, resolveLink));
        table = null;
    };

    for (let index = 0; index < lines.length; index += 1) {
        const line = lines[index];
        const trimmed = line.trim();

        if (code) {
            const closing = /^ {0,3}(`{3,}|~{3,})\s*$/.exec(line);
            if (closing && closing[1][0] === code.marker && closing[1].length >= code.length) {
                html.push(`<pre><code>${code.lines.join('\n')}</code></pre>`);
                code = null;
            } else {
                code.lines.push(line);
            }
            continue;
        }

        const fence = /^ {0,3}(`{3,}|~{3,})/.exec(line);
        if (fence) {
            flushParagraph();
            flushList();
            flushTable();
            code = { marker: fence[1][0], length: fence[1].length, lines: [] };
            continue;
        }

        const centered = options.readme ? centeredReadmeBlock(rawLines, index, resolveLink) : null;
        if (centered) {
            flushParagraph();
            flushList();
            flushTable();
            html.push(centered.html);
            index = centered.end;
            continue;
        }

        const standaloneImage = options.readme && !lists.length && !/^(?: {4}| {0,3}\t)/.test(rawLines[index])
            ? README_IMAGE.exec(rawLines[index].trim()) : null;
        if (standaloneImage && standaloneImage[0] === rawLines[index].trim()) {
            const path = htmlValue((standaloneImage[2] ?? standaloneImage[3]).replace(/\\([\\ ()])/g, '$1'));
            const alt = htmlValue(standaloneImage[1].replace(/\\([\\[\]])/g, '$1'));
            const markup = readmeImageValues(path, alt, resolveLink);
            flushParagraph();
            flushTable();
            html.push(`<p>${markup ?? esc(rawLines[index].trim())}</p>`);
            continue;
        }

        if (!trimmed) {
            flushParagraph();
            flushTable();
            if (lists.length) {
                const next = lines.slice(index + 1).find((candidate) => candidate.trim());
                const indentation = next?.match(/^\s*/)?.[0].length ?? 0;
                // Blank lines between list items must not restart numbering.
                if (!next) {
                    flushList();
                } else if (!/^\s*(?:[-*+]|\d+[.)])\s+/.test(next)) {
                    while (lists.length && indentation < lists.at(-1)!.contentIndent) closeList();
                }
            }
            continue;
        }

        if (trimmed.startsWith('|')) {
            flushParagraph();
            flushList();
            if (!table) table = [];
            table.push(trimmed);
            continue;
        }

        flushTable();

        const heading = /^(#{1,4})\s+(.*)$/.exec(trimmed);
        if (heading) {
            flushParagraph();
            flushList();
            const level = Math.min(heading[1].length + 2, 5);
            html.push(`<h${level}>${inline(heading[2], resolveLink)}</h${level}>`);
            continue;
        }

        if (/^(-{3,}|\*{3,}|_{3,})$/.test(trimmed)) {
            flushParagraph();
            flushList();
            html.push('<hr>');
            continue;
        }

        const quote = /^&gt;\s?(.*)$/.exec(trimmed);
        if (quote) {
            const listQuote = lists.length > 0 && line.length - line.trimStart().length >= lists[0].contentIndent;
            const topLevelQuote = !listQuote && (index === 0 || !/^ {0,3}>/.test(rawLines[index - 1]));
            const marker = allowAlerts && topLevelQuote ? ALERT_MARKER.exec(rawLines[index]) : null;
            const type = marker?.[1].toLowerCase();
            const alert = type ? ALERT_TYPES.get(type) : undefined;
            if (type && alert) {
                const body: string[] = [];
                let end = index;
                for (let next = index + 1; next < rawLines.length; next += 1) {
                    const quoted = ALERT_QUOTE.exec(rawLines[next]);
                    if (!quoted) break;
                    body.push(quoted[1]);
                    end = next;
                }
                if (body.some((line) => line.trim())) {
                    flushParagraph();
                    flushList();
                    const content = renderBlocks(body.join('\n'), options, false);
                    html.push(
                        `<div class="markdown-alert markdown-alert--${type}"><p class="markdown-alert-title" lang="en">`
                        + `${iconMarkup(alert.icon, 'size-4 shrink-0')}${alert.title}</p>`
                        + `${content}</div>`
                    );
                    index = end;
                    continue;
                }
            }
            flushParagraph();
            flushList();
            html.push(`<blockquote>${inline(quote[1], resolveLink)}</blockquote>`);
            continue;
        }

        const marker = /^(\s*)([-*+]|\d+[.)])(\s+)(.*)$/.exec(line);
        if (marker) {
            flushParagraph();
            const indent = marker[1].length;
            const type = /^\d/.test(marker[2]) ? 'ol' : 'ul';
            while (lists.length && lists.at(-1)!.indent > indent) closeList();
            if (lists.at(-1)?.indent === indent && lists.at(-1)?.type !== type) closeList();
            if (!lists.length || lists.at(-1)!.indent < indent) {
                lists.push({
                    type,
                    start: type === 'ol' ? Number.parseInt(marker[2], 10) : 1,
                    indent,
                    contentIndent: indent + marker[2].length + marker[3].length,
                    items: []
                });
            }
            lists.at(-1)!.items.push(inlineLine(marker[4], resolveLink));
            continue;
        }

        const indent = line.match(/^\s*/)?.[0].length ?? 0;
        const lazyContinuation = index > 0 && Boolean(lines[index - 1].trim());
        while (lists.length > 1 && indent > 0 && indent < lists.at(-1)!.contentIndent) closeList();
        const list = lists.at(-1);
        if (list && (indent >= list.contentIndent || lazyContinuation)) {
            const last = list.items.length - 1;
            const separator = !lazyContinuation ? '<br><br>' : list.items[last].endsWith('<br>') ? '' : ' ';
            list.items[last] += separator + inlineLine(line, resolveLink);
            continue;
        }

        flushList();
        paragraph.push(inlineLine(line, resolveLink));
    }

    flushParagraph();
    flushList();
    flushTable();

    if (code) {
        html.push(`<pre><code>${code.lines.join('\n')}</code></pre>`);
    }

    return html.join('\n');
}
