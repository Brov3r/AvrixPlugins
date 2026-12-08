/**
 * Minimal Markdown renderer for GitHub release notes.
 *
 * The source is HTML-escaped before any formatting is applied, so release
 * bodies cannot inject markup into the page.
 */

import { esc } from './util.js';

const SAFE_URL = /^(https?:\/\/|mailto:)/i;

/**
 * Converts inline Markdown to safe HTML.
 *
 * @param {string} text already escaped line of text
 * @param {(url: string) => string} [resolveLink] optional relative link resolver
 * @returns {string} HTML fragment
 */
function inline(text, resolveLink) {
    return text
        .replace(/!\[([^\]]*)]\(([^)\s]+)(?:\s+[^)]*)?\)/g, '$1')
        .replace(/`([^`]+)`/g, '<code>$1</code>')
        .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
        .replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>')
        .replace(
            /\[([^\]]+)]\(([^)\s]+)(?:\s+[^)]*)?\)/g,
            (match, label, url) => {
                const resolved = resolveLink ? resolveLink(url) : (SAFE_URL.test(url) ? url : '');
                return resolved
                    ? `<a href="${resolved}" target="_blank" rel="noopener noreferrer">${label}</a>`
                    : label;
            }
        )
        .replace(/(^|[\s(])(https?:\/\/[^\s<)]+)/g, '$1<a href="$2" target="_blank" rel="noopener noreferrer">$2</a>');
}

/**
 * Renders a Markdown table from escaped source rows.
 *
 * @param {Array<string>} rows escaped table lines
 * @returns {string} table HTML
 */
function renderTable(rows, resolveLink) {
    const parsed = rows
        .map((row) => row.trim().replace(/^\||\|$/g, '').split('|').map((cell) => cell.trim()))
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

    const align = (index) => (alignments[index] ? ` style="text-align:${alignments[index]}"` : '');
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

/**
 * Renders a Markdown document with a small supported subset of syntax.
 *
 * Supported: headings, paragraphs, emphasis, inline code, fenced code,
 * ordered and unordered lists, tables, blockquotes, horizontal rules and links.
 *
 * @param {string} source raw Markdown text
 * @returns {string} safe HTML
 */
export function renderMarkdown(source, { resolveLink } = {}) {
    const text = String(source ?? '').replace(/\r\n?/g, '\n').trim();
    if (!text) return '';

    const lines = esc(text).split('\n');
    const html = [];
    let paragraph = [];
    let list = null;
    let code = null;
    let table = null;

    const flushParagraph = () => {
        if (!paragraph.length) return;
        html.push(`<p>${paragraph.join(' ')}</p>`);
        paragraph = [];
    };

    const flushList = () => {
        if (!list) return;
        html.push(`<${list.type}>${list.items.map((item) => `<li>${item}</li>`).join('')}</${list.type}>`);
        list = null;
    };

    const flushTable = () => {
        if (!table) return;
        html.push(renderTable(table, resolveLink));
        table = null;
    };

    for (const line of lines) {
        const trimmed = line.trim();

        if (code) {
            if (trimmed === '```') {
                html.push(`<pre><code>${code.join('\n')}</code></pre>`);
                code = null;
            } else {
                code.push(line);
            }
            continue;
        }

        if (trimmed.startsWith('```')) {
            flushParagraph();
            flushList();
            flushTable();
            code = [];
            continue;
        }

        if (!trimmed) {
            flushParagraph();
            flushList();
            flushTable();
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
            flushParagraph();
            flushList();
            html.push(`<blockquote>${inline(quote[1], resolveLink)}</blockquote>`);
            continue;
        }

        const unordered = /^[-*+]\s+(.*)$/.exec(trimmed);
        if (unordered) {
            flushParagraph();
            if (!list || list.type !== 'ul') {
                flushList();
                list = { type: 'ul', items: [] };
            }
            list.items.push(inline(unordered[1], resolveLink));
            continue;
        }

        const ordered = /^\d+[.)]\s+(.*)$/.exec(trimmed);
        if (ordered) {
            flushParagraph();
            if (!list || list.type !== 'ol') {
                flushList();
                list = { type: 'ol', items: [] };
            }
            list.items.push(inline(ordered[1], resolveLink));
            continue;
        }

        flushList();
        paragraph.push(inline(trimmed, resolveLink));
    }

    flushParagraph();
    flushList();
    flushTable();

    if (code) {
        html.push(`<pre><code>${code.join('\n')}</code></pre>`);
    }

    return html.join('\n');
}
