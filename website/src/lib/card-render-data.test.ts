import { describe, expect, it } from 'vitest';

import { pluginSearchText, renderPluginCard } from './card-render';
import type { CatalogItem, Release, Repository } from './catalog-shared';
import { createTranslator } from './i18n';

const t = createTranslator('en');
const release: Release = {
    tag: 'example/v1.0.0',
    name: 'Example v1.0.0',
    body: '',
    publishedAt: '2026-01-01T00:00:00Z',
    prerelease: false,
    htmlUrl: 'https://example.com/releases/v1.0.0',
    assets: []
};

function createItem(): CatalogItem {
    return {
        id: 'example',
        plugin: {
            id: 'example',
            name: 'Example',
            repo: { owner: 'plugin-author', name: 'example' },
            metadata: {
                dependencies: {
                    'project-zomboid': '>=42.22',
                    'avrix-loader': '>=2.6.0'
                }
            }
        },
        releases: [release],
        latest: release,
        jar: null,
        downloads: 0,
        totalDownloads: 0
    };
}

describe('plugin card data integrity', () => {
    it.each([
        { label: 'missing repository', repo: undefined },
        { label: 'explicitly absent repository', repo: null },
        { label: 'empty repository object', repo: {} },
        { label: 'missing repository name', repo: { owner: 'pretend-owner' } },
        { label: 'empty repository owner', repo: { owner: '', name: 'pretend-repo' } }
    ])('omits source claims, links and search entries for $label', ({ repo }) => {
        const item = createItem();
        item.plugin.repo = repo as Repository | null | undefined;

        const html = renderPluginCard(item, 'en', 0, t);
        const search = pluginSearchText(item, t);

        expect(html).not.toContain('card__source');
        expect(html).not.toContain('href="https://github.com/');
        expect(html).not.toContain('badge-official');
        expect(search).not.toMatch(/undefined|pretend-owner|pretend-repo|brov3r\/avrixplugins/);
        expect(search).toContain('example');
    });

    it('distinguishes a published release without a JAR from an unreleased plugin', () => {
        const html = renderPluginCard(createItem(), 'en', 0, t);

        expect(html).toContain('data-released="true"');
        expect(html).toContain('aria-disabled="true"');
        expect(html).toContain(t('detail.noJar'));
        expect(html).not.toContain(t('catalog.noRelease'));
        expect(html).not.toContain('data-download-id=');
    });

    it('shows unknown compatibility without claiming support for any version', () => {
        const item = createItem();
        item.plugin.metadata = { dependencies: {} };

        const html = renderPluginCard(item, 'en', 0, t);

        expect(html).toContain('<span>PZ</span></dt><dd>—</dd>');
        expect(html).toContain('<span>Avrix Loader</span></dt><dd>—</dd>');
        expect(html).not.toContain(t('catalog.anyVersion'));
    });

    it('reserves the any-version label for an explicitly declared wildcard', () => {
        const item = createItem();
        item.plugin.metadata = { dependencies: { 'project-zomboid': '*' } };

        const html = renderPluginCard(item, 'en', 0, t);

        expect(html).toContain(`<span>PZ</span></dt><dd>${t('catalog.anyVersion')}</dd>`);
        expect(html).toContain('<span>Avrix Loader</span></dt><dd>—</dd>');
    });
});
