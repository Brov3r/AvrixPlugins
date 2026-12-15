import { describe, expect, it } from 'vitest';

import { renderMarkdown } from './markdown';

describe('Markdown lists', () => {
    it('keeps one ordered list across blank lines instead of restarting numbering', () => {
        expect(renderMarkdown('1. Install the loader.\n\n2. Copy plugins.\n\n3. Launch the game.'))
            .toBe('<ol><li>Install the loader.</li><li>Copy plugins.</li><li>Launch the game.</li></ol>');
    });

    it('preserves a non-default starting number and lets repeated markers count normally', () => {
        expect(renderMarkdown('3. Third step\n1. Fourth step'))
            .toBe('<ol start="3"><li>Third step</li><li>Fourth step</li></ol>');
    });

    it('keeps indented and lazy continuation lines inside their list item', () => {
        expect(renderMarkdown('1. Install\n   the **loader**.\nContinue this item.\n2. Launch'))
            .toBe('<ol><li>Install the <strong>loader</strong>. Continue this item.</li><li>Launch</li></ol>');
    });

    it('honors Markdown hard breaks inside list items, including CRLF input', () => {
        expect(renderMarkdown('- First line  \r\n  Second line\\\r\n  Third line\r\n- Next item'))
            .toBe('<ul><li>First line<br>Second line<br>Third line</li><li>Next item</li></ul>');
    });

    it('keeps nested lists within the parent item and resumes the parent numbering', () => {
        expect(renderMarkdown('1. Install\n   - Client\n   - Server\n2. Launch'))
            .toBe('<ol><li>Install<ul><li>Client</li><li>Server</li></ul></li><li>Launch</li></ol>');
    });

    it('ends a list before a separate paragraph or a different list type', () => {
        expect(renderMarkdown('1. Ordered\n\nA separate paragraph.\n\n- Unordered'))
            .toBe('<ol><li>Ordered</li></ol>\n<p>A separate paragraph.</p>\n<ul><li>Unordered</li></ul>');
        expect(renderMarkdown('1. Ordered\n- Unordered'))
            .toBe('<ol><li>Ordered</li></ol>\n<ul><li>Unordered</li></ul>');
    });

    it('preserves a blank line within an indented list-item continuation', () => {
        expect(renderMarkdown('- First paragraph\n\n  Second paragraph\n- Next'))
            .toBe('<ul><li>First paragraph<br><br>Second paragraph</li><li>Next</li></ul>');
    });

    it('escapes remote markup inside continued list items', () => {
        expect(renderMarkdown('1. <script>alert(1)</script>\n   <img src=x onerror=alert(1)>'))
            .toBe('<ol><li>&lt;script&gt;alert(1)&lt;/script&gt; &lt;img src=x onerror=alert(1)&gt;</li></ol>');
    });
});

describe('Markdown blocks', () => {
    it('does not join lists across a heading or fenced code block', () => {
        expect(renderMarkdown('1. First\n\n## Heading\n\n```\n2. Code\n```\n\n1. New list'))
            .toBe('<ol><li>First</li></ol>\n<h4>Heading</h4>\n<pre><code>2. Code</code></pre>\n<ol><li>New list</li></ol>');
    });

    it('preserves explicit paragraph breaks without making every soft wrap a hard break', () => {
        expect(renderMarkdown('Soft\nwrap  \nhard break'))
            .toBe('<p>Soft wrap<br> hard break</p>');
    });
});

describe('Markdown alerts', () => {
    it('renders the README warning alert with a single body paragraph', () => {
        const html = renderMarkdown(
            '> [!WARNING]\n> False positives are possible, and Protegon cannot guarantee 100% protection.',
            { readme: true }
        );

        expect(html).toMatch(
            /^<div class="markdown-alert markdown-alert--warning"><p class="markdown-alert-title" lang="en">[\s\S]*?Warning<\/p><p>False positives are possible, and Protegon cannot guarantee 100% protection\.<\/p><\/div>$/
        );
        expect(html).not.toContain('[!WARNING]');
        expect(html).not.toContain('<blockquote');
    });

    it.each([
        ['NOTE', 'note', 'Note'],
        ['TIP', 'tip', 'Tip'],
        ['IMPORTANT', 'important', 'Important'],
        ['CAUTION', 'caution', 'Caution'],
    ])('renders %s alerts with their own variant in default release mode', (marker, variant, title) => {
        const html = renderMarkdown(`> [!${marker}]\n> Alert body.`);

        expect(html).toMatch(
            new RegExp(
                `^<div class="markdown-alert markdown-alert--${variant}"><p class="markdown-alert-title" lang="en">[\\s\\S]*?${title}</p><p>Alert body\\.</p></div>$`
            )
        );
        expect(html).not.toContain(`[!${marker}]`);
        expect(html).not.toContain('<blockquote');
    });

    it('handles CRLF quoted paragraphs, inline formatting, relative links and single HTML escaping', () => {
        const source = [
            '> [!NOTE]',
            '> First **bold** line',
            '>',
            '> Second [link](docs/guide.md) <tag>',
            'Outside paragraph.',
        ].join('\r\n');

        const html = renderMarkdown(source, {
            resolveLink: (url) => `https://example.com/${url}`,
        });

        expect(html).toMatch(
            /^<div class="markdown-alert markdown-alert--note"><p class="markdown-alert-title" lang="en">[\s\S]*?<\/p><p>First <strong>bold<\/strong> line<\/p>\s*<p>Second <a href="https:\/\/example\.com\/docs\/guide\.md" target="_blank" rel="noopener noreferrer">link<\/a> &lt;tag&gt;<\/p><\/div>\s*<p>Outside paragraph\.<\/p>$/
        );
        expect(html).toContain('&lt;tag&gt;');
        expect(html).not.toContain('&amp;lt;');
        expect(html).not.toContain('[!NOTE]');
        expect(html).not.toContain('<blockquote');
    });

    it.each([
        ['an ordinary quote', '> Just a quote', '<blockquote>Just a quote</blockquote>'],
        ['an unknown marker', '> [!UNKNOWN]\n> Body text', '<blockquote>[!UNKNOWN]</blockquote>'],
        ['a marker in the middle of a quote', '> Intro text\n> [!WARNING]\n> Body text', '<blockquote>[!WARNING]</blockquote>'],
        ['a lone marker', '> [!TIP]', '<blockquote>[!TIP]</blockquote>'],
        ['a nested quote', '> > [!CAUTION]\n> > Body text', '<blockquote>&gt; [!CAUTION]</blockquote>'],
        ['a marker with trailing text', '> [!IMPORTANT] trailing text\n> Body text', '<blockquote>[!IMPORTANT] trailing text</blockquote>'],
        ['a quoted marker inside a list item', '- Item\n  > [!NOTE]\n  > Text', '<blockquote>[!NOTE]</blockquote>'],
        ['a code-indented marker inside a quote', '>     [!WARNING]\n>     code example', '[!WARNING]'],
        ['a fenced code example', '```\n> [!NOTE]\n> Body text\n```', '<pre><code>&gt; [!NOTE]\n&gt; Body text</code></pre>'],
    ])('keeps %s literal instead of rendering an alert', (_label, source, preserved) => {
        const html = renderMarkdown(source);

        expect(html).toContain(preserved);
        expect(html).not.toContain('markdown-alert');
    });
});

describe('Markdown tables', () => {
    it('keeps escaped pipes inside inline code without dropping later cells', () => {
        const source = [
            '| Command | Description | Alias | Permission |',
            '| --- | --- | --- | --- |',
            '| `/backup [status\\|list]` | Shows backup status or lists backups | `/backup` | `backup.use` |',
        ].join('\n');

        expect(renderMarkdown(source)).toBe(
            '<div class="table-wrap"><table><thead><tr>'
            + '<th>Command</th><th>Description</th><th>Alias</th><th>Permission</th>'
            + '</tr></thead><tbody><tr>'
            + '<td><code>/backup [status|list]</code></td><td>Shows backup status or lists backups</td>'
            + '<td><code>/backup</code></td><td><code>backup.use</code></td>'
            + '</tr></tbody></table></div>'
        );
    });

    it('renders escaped pipes in headers and plain text cells as literal characters', () => {
        const source = [
            '| Name \\| Alias | Value |',
            '| --- | --- |',
            '| status \\| list | ready |',
        ].join('\n');

        expect(renderMarkdown(source)).toBe(
            '<div class="table-wrap"><table><thead><tr><th>Name | Alias</th><th>Value</th></tr></thead>'
            + '<tbody><tr><td>status | list</td><td>ready</td></tr></tbody></table></div>'
        );
    });

    it('keeps a trailing escaped pipe without a closing delimiter inside the cell', () => {
        const source = [
            '| Command |',
            '| --- |',
            '| status\\|',
        ].join('\n');

        expect(renderMarkdown(source)).toBe(
            '<div class="table-wrap"><table><thead><tr><th>Command</th></tr></thead>'
            + '<tbody><tr><td>status|</td></tr></tbody></table></div>'
        );
    });

    it('treats a pipe after even backslashes as a delimiter and after odd backslashes as text', () => {
        const source = [
            '| Left | Right |',
            '| --- | --- |',
            '| a \\\\| |',
            '| a \\\\\\| b | c |',
        ].join('\n');

        expect(renderMarkdown(source)).toBe(
            '<div class="table-wrap"><table><thead><tr><th>Left</th><th>Right</th></tr></thead><tbody>'
            + '<tr><td>a \\\\</td><td></td></tr>'
            + '<tr><td>a \\\\| b</td><td>c</td></tr>'
            + '</tbody></table></div>'
        );
    });
});
