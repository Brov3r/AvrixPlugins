import { describe, expect, it } from 'vitest';

import { pluginSearchText, renderPluginCard } from './card-render';
import type { CatalogItem } from './catalog-shared';
import { createTranslator } from './i18n';

const t = createTranslator('en');

const iconOf = (html: string): string => {
    const match = html.match(/<span\s+class="card__icon[^>]*>([\s\S]*?)<\/span>/);

    return match ? match[1].trim() : '';
};

const item: CatalogItem = {
    id: 'chatx',
    plugin: {
        id: 'chatx',
        name: 'ChatX',
        side: 'client',
        glyph: 'C',
        color: '#ff0000',
        tagline: 'Custom chat window',
        categories: ['chat', 'ui'],
        repo: { owner: 'Brov3r', name: 'AvrixPlugins' },
        metadata: {
            authors: ['Brov3r'],
            license: 'MIT',
            dependencies: {
                'avrix-loader': '>=2.6.0',
                'project-zomboid': '>=42.22'
            }
        }
    },
    releases: [
        {
            tag: 'chatx/v1.0.0',
            name: 'ChatX v1.0.0',
            body: '',
            publishedAt: '2026-12-08T00:00:00Z',
            prerelease: false,
            htmlUrl: 'https://github.com/Brov3r/AvrixPlugins/releases/tag/chatx%2Fv1.0.0',
            assets: []
        }
    ],
    latest: {
        tag: 'chatx/v1.0.0',
        name: 'ChatX v1.0.0',
        body: '',
        publishedAt: '2026-12-08T00:00:00Z',
        prerelease: false,
        htmlUrl: 'https://github.com/Brov3r/AvrixPlugins/releases/tag/chatx%2Fv1.0.0',
        assets: []
    },
    jar: {
        name: 'chatx-1.0.0.jar',
        size: 100,
        downloads: 10,
        url: 'https://example.com/chatx-1.0.0.jar',
        sha256: 'a'.repeat(64)
    },
    downloads: 10,
    totalDownloads: 10
};

describe('renderPluginCard', () => {
    it('renders card markup with links, metadata and categories', () => {
        const html = renderPluginCard(item, 'en', 0, t);

        expect(html).toContain('data-card');
        expect(html).toContain('ChatX');
        expect(html).toContain('href="https://example.com/chatx-1.0.0.jar"');
        expect(html).toContain('/plugins/chatx/');
        expect(html).toContain('Brov3r/AvrixPlugins');
        expect(html).toContain('Chat');
        expect(html).toContain('MIT');
        expect(html).toContain('data-relative-date="2026-12-08T00:00:00Z"');
        expect(html).not.toContain('ago');
    });

    it('omits freshness badges from static markup', () => {
        const html = renderPluginCard(item, 'en', 0, t, { freshness: false });

        expect(html).not.toContain('badge-new');
        expect(html).not.toContain('badge-updated');
    });

    it('builds a search corpus with names, authors and categories', () => {
        const text = pluginSearchText(item, t);

        expect(text).toContain('chatx');
        expect(text).toContain('brov3r');
        expect(text).toContain('chat');
    });

    it('renders only an image with a hidden fallback glyph when the icon is a valid URL', () => {
        const withIcon: CatalogItem = {
            ...item,
            plugin: { ...item.plugin, glyph: '<', icon: 'https://example.com/icon.png' }
        };
        const icon = iconOf(renderPluginCard(withIcon, 'en', 0, t));

        expect(icon).toMatch(/^<img[^>]*>$/);
        expect(icon).toContain('src="https://example.com/icon.png"');
        expect(icon).toContain('data-glyph="&lt;"');
    });

    it('renders only the uppercase glyph when the icon URL is absent or invalid', () => {
        const withoutGlyph: CatalogItem = {
            ...item,
            plugin: { ...item.plugin, name: 'zeta', glyph: '' }
        };
        const invalidIcon: CatalogItem = {
            ...item,
            plugin: { ...item.plugin, glyph: '<', icon: 'javascript:alert(1)' }
        };

        expect(iconOf(renderPluginCard(withoutGlyph, 'en', 0, t))).toBe('Z');
        expect(iconOf(renderPluginCard(invalidIcon, 'en', 0, t))).toBe('&lt;');
        expect(iconOf(renderPluginCard(item, 'en', 0, t))).toBe('C');
    });
});
