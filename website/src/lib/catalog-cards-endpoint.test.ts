import type { APIContext } from 'astro';
import { describe, expect, it, vi } from 'vitest';

import { GET, prerender } from '../pages/data/catalog-cards.json';
import { getSnapshot } from './catalog';
import type { CatalogItem } from './catalog-shared';

vi.mock('./catalog', () => ({ getSnapshot: vi.fn() }));

describe('static catalog cards endpoint', () => {
    it('returns only locale-independent compact items from the public snapshot', async () => {
        const item: CatalogItem = {
            id: 'public-plugin',
            plugin: {
                id: 'public-plugin',
                name: 'Author plugin name',
                info: { intro: 'Author README introduction', sections: [{ title: 'Notes', markdown: 'Private detail' }] }
            },
            releases: [],
            latest: null,
            jar: null,
            downloads: 0,
            totalDownloads: 0
        };
        vi.mocked(getSnapshot).mockReturnValue({
            repo: { owner: 'Brov3r', name: 'AvrixPlugins' },
            sources: ['Not part of card data'],
            stats: { plugins: 1, releases: 0, downloads: 0 },
            generatedAt: '2026-12-10T12:00:00Z',
            items: [item]
        });

        const response = await GET({} as APIContext);
        const payload = await response.json();

        expect(prerender).toBe(true);
        expect(response.status).toBe(200);
        expect(response.headers.get('Content-Type')).toBe('application/json; charset=utf-8');
        expect(Object.keys(payload)).toEqual(['items']);
        expect(payload.items).toHaveLength(1);
        expect(payload.items[0]).toMatchObject({
            id: 'public-plugin',
            plugin: { name: 'Author plugin name', readmeIntro: 'Author README introduction' },
            releaseCount: 0,
            releases: [],
            latest: null,
            jar: null
        });
        expect(payload.items[0].plugin).not.toHaveProperty('info');
        expect(item.plugin.info?.sections).toHaveLength(1);
        expect(JSON.stringify(payload)).not.toContain('Private detail');
    });
});
