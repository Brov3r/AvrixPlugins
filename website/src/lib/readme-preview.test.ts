import { describe, expect, it } from 'vitest';

import { pluginSearchText, renderPluginCard } from './card-render';
import type { CatalogItem } from './catalog-shared';
import { esc } from './html';
import { readmeIntro, readmePreview } from './plugin-text';

function project(intro?: string): CatalogItem {
    return {
        id: 'preview-example',
        plugin: {
            id: 'preview-example',
            name: 'Preview example',
            info: intro === undefined ? undefined : { intro },
            metadata: { description: 'Metadata must not become the README preview' }
        },
        latest: null,
        releases: [],
        jar: null,
        downloads: 0,
        totalDownloads: 0
    };
}

describe('readmePreview', () => {
    it('shows the original multilingual introduction with link labels and without emphasis markers', () => {
        const intro = '**ChatX** — плагин для [Avrix](https://github.com/Brov3r/Avrix).\n'
            + 'Supports *chat*, __commands__, _themes_ and ~~legacy~~ modes. 作者的介绍。';
        const item = project(intro);

        expect(readmePreview(item)).toBe(
            'ChatX — плагин для Avrix. Supports chat, commands, themes and legacy modes. 作者的介绍。'
        );
        expect(readmeIntro(item)).toBe(intro);
    });

    it('shows the actual RichMessages README introduction as plain author-provided text', () => {
        const intro = '**RichMessages** is a server-side [Avrix](https://github.com/Brov3r/Avrix) plugin for Project Zomboid dedicated\n'
            + 'servers that replaces the default chat messages with configurable, colored templates.';
        const item = project(intro);

        expect(readmePreview(item)).toBe(
            'RichMessages is a server-side Avrix plugin for Project Zomboid dedicated '
            + 'servers that replaces the default chat messages with configurable, colored templates.'
        );
        expect(readmeIntro(item)).toBe(intro);
    });

    it('removes paired HTML formatting from similar introductions while retaining text and break separators', () => {
        const intro = '<b>RichMessages</b> is a <strong>server-side</strong> '
            + '<a href="https://github.com/Brov3r/Avrix">Avrix</a><br>'
            + 'plugin for <em>Project Zomboid</em> dedicated <i>servers</i>.<BR/>'
            + '<span title="plain > styled">Supports <span>colored</span> templates</span><br />'
            + 'and <code>send(<PLAYER>)</code>.';
        const item = project(intro);

        expect(readmePreview(item)).toBe(
            'RichMessages is a server-side Avrix plugin for Project Zomboid dedicated servers. '
            + 'Supports colored templates and send(<PLAYER>).'
        );
        expect(readmeIntro(item)).toBe(intro);
    });

    it('preserves unknown angle-bracket examples, unmatched tags and all HTML-looking inline code', () => {
        const intro = 'Use <command>, <PLAYER>, <...> and `<b>literal</b><br><span>code</span>`. '
            + 'Escaped \\<b>tags\\</b> and \\<br> stay literal. '
            + '<B>Formatted</b> text, but <strong>an unmatched example.';

        expect(readmePreview(project(intro))).toBe(
            'Use <command>, <PLAYER>, <...> and <b>literal</b><br><span>code</span>. '
            + 'Escaped <b>tags</b> and <br> stay literal. '
            + 'Formatted text, but <strong>an unmatched example.'
        );
    });

    it('keeps literal Markdown, backslashes, spacing and angle brackets inside code spans', () => {
        const item = project('Use `List<Plugin>` and `` `**raw**` C:\\plugins  <...> ``.');

        expect(readmePreview(item)).toBe('Use List<Plugin> and `**raw**` C:\\plugins  <...>.');
    });

    it('joins soft line breaks for phrase searches without changing the author language', () => {
        const item = project('Первая **часть\r\nпредложения** и\nпродолжение.');

        expect(readmePreview(item)).toBe('Первая часть предложения и продолжение.');
        expect(pluginSearchText(item, (key) => key)).toContain('часть предложения и продолжение');
    });

    it('removes nested emphasis without changing its text', () => {
        expect(readmePreview(project('***Nested*** and **bold with *emphasis***.')))
            .toBe('Nested and bold with emphasis.');
    });

    it('preserves escaped formatting, identifiers, arithmetic and unpaired markers', () => {
        const item = project('\\*literal\\* \\`ticks\\` file_name and foo__bar__baz; 2 * 3 * 4; **unfinished');

        expect(readmePreview(item)).toBe('*literal* `ticks` file_name and foo__bar__baz; 2 * 3 * 4; **unfinished');
    });

    it('keeps link labels when destinations include parentheses or optional titles', () => {
        const item = project('[API](https://example.test/docs(v2) "Documentation") and '
            + '[**Avrix**](https://example.test). See <https://example.test/docs>.');

        expect(readmePreview(item)).toBe('API and Avrix. See https://example.test/docs.');
    });

    it('does not invent a preview from metadata and respects an explicitly empty README', () => {
        const item = project();
        expect(readmePreview(item)).toBe('');
        item.plugin.readmeIntro = '**Compact** README.';
        expect(readmePreview(item)).toBe('Compact README.');
        item.plugin.info = { intro: '' };
        expect(readmePreview(item)).toBe('');
    });

    it('refreshes a cached preview when the original introduction changes', () => {
        const item = project('**First** introduction.');
        expect(readmePreview(item)).toBe('First introduction.');
        item.plugin.info!.intro = '*Second* introduction.';
        expect(readmePreview(item)).toBe('Second introduction.');
    });

    it('preserves literal angle-bracket examples and renders them as escaped card text', () => {
        const intro = '**Preview** uses <command> and `<script>alert("x")</script>` with [Avrix](https://example.test).';
        const item = project(intro);
        const preview = 'Preview uses <command> and <script>alert("x")</script> with Avrix.';
        const html = renderPluginCard(item, 'en', 0, (key) => key);

        expect(readmePreview(item)).toBe(preview);
        expect(html).toContain(`<p class="card__tagline text-sm leading-relaxed text-muted">${esc(preview)}</p>`);
        expect(html).not.toContain('<script>');
        expect(html).toContain(`data-readme-intro="${esc(intro)}"`);
        const search = pluginSearchText(item, (key) => key);
        expect(search).toContain('preview uses <command>');
        expect(search).not.toContain('**');
        expect(search).not.toContain('https://example.test');
        expect(search).not.toContain('metadata must not');
    });
});
