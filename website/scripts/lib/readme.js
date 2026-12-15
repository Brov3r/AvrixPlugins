/**
 * Universal README parser.
 *
 * Splits a plugin README into an introduction and level-2 sections. Section
 * bodies are kept as Markdown so the shared renderer can display lists,
 * tables, code blocks and inline formatting without special cases.
 */

function trimBlankLines(lines) {
    let start = 0;
    let end = lines.length;
    while (start < end && !lines[start].trim()) start += 1;
    while (end > start && !lines[end - 1].trim()) end -= 1;
    return lines.slice(start, end).join('\n');
}

function fenceAfter(line, fence) {
    const match = /^ {0,3}(`{3,}|~{3,})(.*)$/.exec(line);
    if (!match) return fence;
    if (!fence) return { marker: match[1][0], length: match[1].length };
    if (match[1][0] === fence.marker && match[1].length >= fence.length && !match[2].trim()) return null;
    return fence;
}

function extractIntro(lines) {
    let fence = null;
    for (let start = 0; start < lines.length; start += 1) {
        const line = lines[start];
        const nextFence = fenceAfter(line, fence);
        const inCode = fence || nextFence;
        fence = nextFence;
        if (inCode || !line.trim() || /^(?: {4}|\t)/.test(line)) continue;
        if (/^(?:#{1,6}\s|[>|]|[-*+]\s|\d+[.)]\s|!\[|\[!\[|<|[-*_]{3,}\s*$)/.test(line.trim())) continue;

        let end = start + 1;
        while (end < lines.length && lines[end].trim()
            && !/^ {0,3}(?:#{1,6}\s|`{3,}|~{3,}|>)/.test(lines[end])) end += 1;
        return { text: lines.slice(start, end).join('\n'), start, end };
    }
    return { text: '', start: 0, end: 0 };
}

function extractImages(markdown) {
    const source = String(markdown ?? '');
    const images = [];

    const push = (value) => {
        const url = String(value ?? '').trim();
        if (!url || /^(https?:|data:|mailto:|#)/i.test(url)) return;
        if (!/\.(png|jpe?g|webp|gif|avif|svg)(\?.*)?$/i.test(url)) return;
        images.push(url);
    };

    for (const match of source.matchAll(/<img[^>]+src=["']([^"']+)["']/gi)) push(match[1]);
    for (const match of source.matchAll(/!\[[^\]]*]\(([^)\s]+)\)/g)) push(match[1]);

    return [...new Set(images)];
}

function extractVideos(markdown) {
    const source = String(markdown ?? '');
    const videos = [];

    const push = (value) => {
        const url = String(value ?? '').trim();
        if (!url) return;
        if (!/\.(mp4|webm|ogg|mov|m4v)(\?.*)?$/i.test(url)) return;
        if (!/^https?:\/\//i.test(url) && /^[a-z][a-z0-9+.-]*:/i.test(url)) return;
        videos.push(url);
    };

    for (const match of source.matchAll(/<video[^>]+src=["']([^"']+)["']/gi)) push(match[1]);
    for (const match of source.matchAll(/<source[^>]+src=["']([^"']+)["']/gi)) push(match[1]);
    for (const match of source.matchAll(/\]\(([^)\s]+)\)/g)) push(match[1]);

    return [...new Set(videos)];
}

/**
 * Parses a README into an introduction and readable sections.
 *
 * Author wording and Markdown are retained without translation or summaries.
 * Unsectioned preamble content is retained as a section with an empty title.
 * Headings inside backtick and tilde code fences do not split sections.
 *
 * @param {string} markdown README contents
 * @returns {{intro: string, sections: Array<{title: string, markdown: string}>, images: Array<string>, videos: Array<string>}}
 *     parsed README data
 */
export function parseReadme(markdown) {
    const lines = String(markdown ?? '').replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').split('\n');
    const preamble = [];
    const sections = [];
    let current = null;
    let fence = null;

    for (const line of lines) {
        const nextFence = fenceAfter(line, fence);
        if (!fence && !nextFence) {
            const heading = /^ {0,3}##\s+(.*)$/.exec(line);
            if (heading) {
                current = { title: heading[1].trim(), lines: [] };
                sections.push(current);
                continue;
            }
        }
        fence = nextFence;
        if (current) current.lines.push(line);
        else preamble.push(line);
    }

    const intro = extractIntro(preamble);
    const remaining = trimBlankLines([...preamble.slice(0, intro.start), ...preamble.slice(intro.end)]);
    if (remaining) sections.unshift({ title: '', lines: remaining.split('\n') });
    return {
        intro: intro.text,
        sections: sections
            .map((section) => ({
                title: section.title,
                markdown: trimBlankLines(section.lines)
            })),
        images: extractImages(markdown),
        videos: extractVideos(markdown)
    };
}
