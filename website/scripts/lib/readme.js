/**
 * Universal README parser.
 *
 * Splits a plugin README into an introduction and level-2 sections. Section
 * bodies are kept as Markdown so the shared renderer can display lists,
 * tables, code blocks and inline formatting without special cases.
 */

const SKIP_SECTIONS = new Set([
    'quick start',
    'installation',
    'install',
    'setup',
    'build',
    'tests',
    'test',
    'dependencies',
    'demo',
    'screenshots',
    'license',
    'support',
    'requirements'
]);

function normalizeTitle(value) {
    return String(value ?? '')
        .toLowerCase()
        .replace(/[^a-z0-9 ]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim();
}

function cleanInline(value) {
    return String(value ?? '')
        .replace(/<!--[\s\S]*?-->/g, ' ')
        .replace(/<[^>]+>/g, ' ')
        .replace(/!\[[^\]]*]\([^)]*\)/g, ' ')
        .replace(/\[([^\]]+)]\([^)]*\)/g, '$1')
        .replace(/[*_`~]/g, '')
        .replace(/\s+/g, ' ')
        .trim();
}

function extractIntro(lines) {
    const blocks = lines.join('\n').split(/\n\s*\n/);

    for (const block of blocks) {
        const blockLines = block.split('\n').map((line) => line.trim()).filter(Boolean);
        if (!blockLines.length) continue;
        if (blockLines.some((line) => /^#{1,6}\s/.test(line))) continue;
        if (blockLines.every((line) => /^<[^>]+>$/.test(line))) continue;
        if (blockLines.every((line) => /^(!\[|\[!\[)/.test(line))) continue;

        const text = cleanInline(blockLines.join(' '));
        if (text.length >= 60) return text;
    }

    return '';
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
 * Headings inside fenced code blocks are ignored. Boilerplate sections that
 * duplicate the site UI (build, install, license and similar) are removed.
 *
 * @param {string} markdown README contents
 * @returns {{intro: string, sections: Array<{title: string, markdown: string}>, images: Array<string>, videos: Array<string>}}
 *     parsed README data
 */
export function parseReadme(markdown) {
    const lines = String(markdown ?? '').replace(/\r\n?/g, '\n').split('\n');
    const firstSection = lines.findIndex((line) => /^##\s+/.test(line));
    const intro = extractIntro(firstSection === -1 ? lines : lines.slice(0, firstSection));

    const sections = [];
    let current = null;
    let fenced = false;

    for (const line of lines) {
        const trimmed = line.trim();

        if (trimmed.startsWith('```')) {
            fenced = !fenced;
            if (current) current.lines.push(line);
            continue;
        }

        if (!fenced) {
            const heading = /^(#{2,6})\s+(.*)$/.exec(trimmed);
            if (heading && heading[1].length === 2) {
                current = { title: heading[2].trim(), lines: [] };
                sections.push(current);
                continue;
            }
        }

        if (current) current.lines.push(line);
    }

    return {
        intro,
        sections: sections
            .map((section) => ({
                title: section.title,
                markdown: section.lines.join('\n').trim()
            }))
            .filter((section) => section.markdown && !SKIP_SECTIONS.has(normalizeTitle(section.title))),
        images: extractImages(markdown),
        videos: extractVideos(markdown)
    };
}
