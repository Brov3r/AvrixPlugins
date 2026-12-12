import { describe, expect, it } from 'vitest';

import { esc } from './html';
import { isGalleryOnlyReadmeSection, renderMarkdown } from './markdown';

// Minimal author fragments keep these tests independent of generated catalog data.
const CHATX_HEADER = [
    '<div align="center">',
    '    <h1>ChatX</h1>',
    '</div>',
    '',
    '<p align="center">',
    '    <img alt="Java Version" src="https://img.shields.io/badge/Java-25-orange">',
    '    <img alt="Environment" src="https://img.shields.io/badge/Environment-client-green">',
    '</p>'
].join('\n');
const CHATX_DEMO = [
    '<p align="center">',
    '    <img src="./assets/demo-interface.png" alt="ChatX chat window with tabs, settings panel and message composer" width="760">',
    '</p>',
    '',
    '<p align="center">',
    '    <img src="./assets/demo-history.png" alt="ChatX message history across different chat channels" width="520">',
    '</p>'
].join('\n');
const CHATX_GALLERY = {
    source: 'avrix-client/chatx',
    readmePath: 'avrix-client/chatx/README.md',
    images: ['avrix-client/chatx/assets/demo-interface.png', 'avrix-client/chatx/assets/demo-history.png']
};
const RICHMESSAGES_GALLERY = {
    source: 'avrix-server/richmessages',
    readmePath: 'avrix-server/richmessages/README.md',
    images: ['avrix-server/richmessages/assets/demo.png']
};

function resolver(readmePath: string): (url: string) => string {
    const base = new URL(readmePath, 'https://github.com/Brov3r/AvrixPlugins/blob/HEAD/');
    return (url) => new URL(url, base).href;
}

describe('Author README blocks', () => {
    it('rebuilds a ChatX centered title and author badges from their original URLs and labels', () => {
        const html = renderMarkdown(CHATX_HEADER, { readme: true });

        expect(html).toContain('<h3>ChatX</h3>');
        expect(html.match(/<img /g)).toHaveLength(2);
        expect(html).toContain('src="https://img.shields.io/badge/Java-25-orange" alt="Java Version"');
        expect(html).toContain('src="https://img.shields.io/badge/Environment-client-green" alt="Environment"');
        expect(html).toContain('loading="lazy"');
        expect(html).not.toContain('<h1>');
        expect(html).not.toContain('&lt;div');
        expect(html).not.toContain('&lt;img');
    });

    it('preserves the API Discord badge link and its complete original query string', () => {
        const src = 'https://img.shields.io/discord/1248698287997976656?logo=discord&logoColor=%23ffffff&label=Discord&color=%235865F2';
        const source = `<p align="center"><a href="https://discord.gg/PdYtyJMTZN"><img alt="Discord" src="${src}"></a></p>`;
        const html = renderMarkdown(source, { readme: true });

        expect(html).toContain('<a href="https://discord.gg/PdYtyJMTZN" target="_blank" rel="noopener noreferrer"><img ');
        expect(html).toContain(`src="${esc(src)}" alt="Discord"></a>`);
    });

    it('keeps author text following a centered preamble', () => {
        const source = '<div align="center">\n    <h1>Avrix Example</h1>\n</div>\n\n'
            + 'Use it as a starting point for new plugins, not as production code. The example is never published as a plugin.';
        const html = renderMarkdown(source, { readme: true });

        expect(html).toContain('<h3>Avrix Example</h3>');
        expect(html).toContain('Use it as a starting point for new plugins, not as production code.');
        expect(html).toContain('The example is never published as a plugin.');
    });

    it('does not enable README HTML interpretation for release notes', () => {
        const html = renderMarkdown(CHATX_HEADER);

        expect(html).toContain('&lt;div align=&quot;center&quot;&gt;');
        expect(html).toContain('&lt;h1&gt;ChatX&lt;/h1&gt;');
        expect(html).not.toContain('<img');
        expect(html).not.toContain('<h3>');
        expect(renderMarkdown('Place `avrix-api-<version>.jar` into `plugins/`.'))
            .toContain('<code>avrix-api-&lt;version&gt;.jar</code>');
    });
});

describe('README code preservation', () => {
    it('preserves RichMessages placeholders and a fenced YAML message example', () => {
        const features = '- Placeholders: `<PLAYER>`.\n- Attacker and victim variants: `<ATTACKER_ROLE>`.';
        const yaml = [
            'join:',
            '  overrides:',
            '    - players: ["Brov3r", "76561198000000000"]',
            '      messages:',
            '        - text: "A legend returns: <COLOR:#FFAA00><PLAYER></COLOR>!"'
        ].join('\n');
        const html = renderMarkdown(`${features}\n\n\`\`\`yaml\n${yaml}\n\`\`\``, { readme: true });

        expect(html).toContain('<code>&lt;PLAYER&gt;</code>');
        expect(html).toContain('<code>&lt;ATTACKER_ROLE&gt;</code>');
        expect(html).toContain(`<pre><code>${esc(yaml)}</code></pre>`);
    });

    it('preserves API installation placeholders and the launch code block', () => {
        const source = 'Download `Avrix-API-<version>.jar`.\n\n```bash\njava -jar ./Avrix-Loader-<version>.jar\n```';
        const html = renderMarkdown(source, { readme: true });

        expect(html).toContain('<code>Avrix-API-&lt;version&gt;.jar</code>');
        expect(html).toContain('<pre><code>java -jar ./Avrix-Loader-&lt;version&gt;.jar</code></pre>');
    });

    it.each(['```', '````', '~~~'])('never interprets centered HTML within a %s fence', (fence) => {
        const html = renderMarkdown(`${fence}html\n${CHATX_HEADER}\n${fence}`, { readme: true });

        expect(html).toBe(`<pre><code>${esc(CHATX_HEADER)}</code></pre>`);
    });

    it('does not close a long fence at a shorter example fence', () => {
        const content = '```\n<div align="center"><h1>Example</h1></div>\n<PLAYER>';

        expect(renderMarkdown(`\`\`\`\`markdown\n${content}\n\`\`\`\``, { readme: true }))
            .toBe(`<pre><code>${esc(content)}</code></pre>`);
    });

    it('keeps inline tag examples escaped even inside a centered block', () => {
        const image = '<img src="https://img.shields.io/badge/example-blue" alt="Example">';
        const html = renderMarkdown(`<p align="center">\`${image}\`</p>\n\n\`<PLAYER>\` and \`<version>\`.`, { readme: true });

        expect(html).toContain(`<code>${esc(image)}</code>`);
        expect(html).toContain('<code>&lt;PLAYER&gt;</code> and <code>&lt;version&gt;</code>');
        expect(html).not.toContain('<img');
    });
});

describe('Gallery-only section filtering', () => {
    it('filters by image content rather than arbitrary or misleading section headings', () => {
        const sections = [
            { title: 'Как это выглядит', markdown: CHATX_DEMO },
            { title: 'Demo', markdown: 'Author explanation that must remain.\n\n' + CHATX_DEMO }
        ];
        const visible = sections.filter((section) => !isGalleryOnlyReadmeSection(section.markdown, CHATX_GALLERY));

        expect(visible).toEqual([sections[1]]);
        expect(sections[0].title).toBe('Как это выглядит');
    });

    it('recognizes the RichMessages Markdown image as a gallery duplicate', () => {
        expect(isGalleryOnlyReadmeSection('![RichMessages demo](assets/demo.png)', RICHMESSAGES_GALLERY)).toBe(true);
    });

    it.each([
        '<p align="center">\n    <img src=" ./assets/./demo%20one.png " alt="Author description" width="760">\n</p>',
        '![Author description](<./assets/demo one.png>)',
        '![Author description](./assets/demo%20one.png "Original title")',
        '![Author description](./assets/demo\\ one.png)'
    ])('normalizes image paths and spaces relative to the module: %s', (markdown) => {
        expect(isGalleryOnlyReadmeSection(markdown, {
            source: 'module',
            images: ['module/assets/demo one.png']
        })).toBe(true);
    });

    it('uses the actual README directory instead of the module directory', () => {
        const markdown = '![Author description](../assets/./demo%20one.png)';

        expect(isGalleryOnlyReadmeSection(markdown, {
            source: 'module',
            readmePath: 'module/docs/Original.md',
            images: ['module/assets/demo one.png']
        })).toBe(true);
        expect(isGalleryOnlyReadmeSection(markdown, {
            source: 'module',
            readmePath: 'module/docs/Original.md',
            images: ['assets/demo one.png']
        })).toBe(false);
    });

    it('matches an absolute image only when that same normalized URL is already in the gallery', () => {
        const markdown = '![Author image](https://media.example/assets/demo%20one.png)';

        expect(isGalleryOnlyReadmeSection(markdown, {
            images: ['https://MEDIA.example/assets/./demo one.png']
        })).toBe(true);
        expect(isGalleryOnlyReadmeSection(markdown, {
            images: ['https://elsewhere.example/assets/demo%20one.png']
        })).toBe(false);
    });

    it('keeps unique images and does not hide a section when its gallery is absent or incomplete', () => {
        expect(isGalleryOnlyReadmeSection(CHATX_DEMO, { ...CHATX_GALLERY, images: [] })).toBe(false);
        expect(isGalleryOnlyReadmeSection(CHATX_DEMO, {
            ...CHATX_GALLERY, images: CHATX_GALLERY.images.slice(0, 1)
        })).toBe(false);
        expect(isGalleryOnlyReadmeSection('![Unique](assets/not-in-gallery.png)', CHATX_GALLERY)).toBe(false);
        const html = renderMarkdown(CHATX_DEMO, { readme: true, resolveLink: resolver(CHATX_GALLERY.readmePath) });
        expect(html).toContain('ChatX chat window with tabs, settings panel and message composer');
        expect(html).toContain('ChatX message history across different chat channels');
        expect(html).toContain('href="https://github.com/Brov3r/AvrixPlugins/blob/HEAD/avrix-client/chatx/assets/demo-history.png"');
    });

    it('keeps unique Markdown media and separate author captions usable in mixed sections', () => {
        const markdown = '![Unique author image](assets/unique.png)\n\nAuthor caption in its own paragraph.';

        expect(isGalleryOnlyReadmeSection(markdown, RICHMESSAGES_GALLERY)).toBe(false);
        const html = renderMarkdown(markdown, { readme: true, resolveLink: resolver(RICHMESSAGES_GALLERY.readmePath) });
        expect(html).toContain('href="https://github.com/Brov3r/AvrixPlugins/blob/HEAD/avrix-server/richmessages/assets/unique.png"');
        expect(html).toContain('>Unique author image</a>');
        expect(html).toContain('<p>Author caption in its own paragraph.</p>');
    });

    it.each([
        'Author caption.\n\n![Duplicate](assets/demo.png)',
        '![Duplicate](assets/demo.png)\n\nAuthor caption.',
        '<p>Author caption.</p>\n\n![Duplicate](assets/demo.png)',
        '[Image source](assets/demo.png)\n\n![Duplicate](assets/demo.png)',
        '[![Duplicate](assets/demo.png)](https://author.example/guide)',
        '<a href="https://author.example/guide"><img src="assets/demo.png" alt="Duplicate"></a>',
        '<video src="assets/demo.webm"></video>\n\n![Duplicate](assets/demo.png)',
        '[Video](assets/demo.webm)\n\n![Duplicate](assets/demo.png)',
        '![Unique](assets/unique.png)\n\n![Duplicate](assets/demo.png)',
        '## Contents\n\n- [Guide](#guide)\n\n![Duplicate](assets/demo.png)',
        '`![Duplicate](assets/demo.png)`',
        '```markdown\n![Duplicate](assets/demo.png)\n```',
        '~~~markdown\n![Duplicate](assets/demo.png)\n~~~',
        '    ![Duplicate](assets/demo.png)',
        '![Duplicate](assets/demo.png)\n\n    ![Example](assets/demo.png)',
        '<p align="center"><img src="assets/demo.png" alt="Duplicate"></p>\n\n    ![Example](assets/demo.png)',
        '![Duplicate](../../outside.png)',
        '![Duplicate](https://elsewhere.example/assets/demo.png)'
    ])('keeps mixed, unique or code-only content intact: %s', (markdown) => {
        expect(isGalleryOnlyReadmeSection(markdown, {
            source: 'module', images: ['module/assets/demo.png']
        })).toBe(false);
    });
});

describe('README HTML safety', () => {
    it('rebuilds images and links without source event handlers, styles or additional attributes', () => {
        const source = '<p align="center"><a href="https://github.com/Author" onclick="alert(1)" style="display:none">'
            + '<img alt="Author &quot;badge&quot;" src="https://img.shields.io/badge/Author-blue" '
            + 'onerror="alert(1)" style="width:999px" srcset="https://evil.example/track 2x"></a></p>';
        const html = renderMarkdown(source, { readme: true });

        expect(html).toContain('href="https://github.com/Author"');
        expect(html).toContain('src="https://img.shields.io/badge/Author-blue" alt="Author &quot;badge&quot;"');
        expect(html).not.toMatch(/\s(?:onclick|onerror|style|srcset)=/);
        expect(html).not.toContain('evil.example');
    });

    it.each([
        'http://img.shields.io/badge/example-blue',
        'https://img.shields.io.evil.example/badge/example-blue',
        'https://img.shields.io@evil.example/badge/example-blue',
        'https://img.shields.io:444/badge/example-blue',
        '//img.shields.io/badge/example-blue',
        'javascript:alert(1)',
        'java&#x73;cript:alert(1)',
        'data:image/svg+xml,evil',
        'https://img.shields.io&#10;/badge/example-blue'
    ])('never embeds an unapproved image source: %s', (src) => {
        const html = renderMarkdown(`<p align="center"><img src="${src}" alt="Untrusted"></p>`, { readme: true });

        expect(html).not.toContain('<img');
        expect(html).not.toMatch(/href="(?:javascript:|data:|\/\/)/i);
    });

    it('independently rejects an unsafe URL returned by a link resolver', () => {
        const html = renderMarkdown('<p align="center"><img src="./demo.png" alt="Demo"></p>', {
            readme: true,
            resolveLink: () => 'javascript:alert(1)'
        });

        expect(html).toContain('&lt;img');
        expect(html).not.toContain('<a ');
    });

    it('escapes a badge link with an encoded unsafe protocol', () => {
        const source = '<p align="center"><a href="java&#115;cript:alert(1)">'
            + '<img src="https://img.shields.io/badge/example-blue" alt="Example"></a></p>';
        const html = renderMarkdown(source, { readme: true });

        expect(html).toContain('&lt;a href=');
        expect(html).not.toContain('<a ');
        expect(html).not.toContain('<img');
    });

    it.each([
        '<script>alert(1)</script>',
        '<iframe src="https://evil.example"></iframe>',
        '<svg onload="alert(1)"></svg>',
        '<h1 onclick="alert(1)">Example</h1>',
        '<PLAYER> and <version>',
        '<img src="https://img.shields.io/badge/example-blue" src="https://evil.example">',
        '<img src=https://img.shields.io/badge/example-blue onerror=alert(1)>'
    ])('keeps unknown or ambiguous HTML escaped: %s', (content) => {
        const html = renderMarkdown(`<div align="center">${content}</div>`, { readme: true });

        expect(html).toContain('&lt;');
        expect(html).not.toMatch(/<(?:script|iframe|svg|img|h1|PLAYER|version)\b/i);
    });
});
