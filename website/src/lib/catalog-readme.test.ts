import { existsSync, readFileSync } from 'node:fs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { CatalogItem } from './catalog-shared';
import { readmeIntro } from './plugin-text';

vi.mock('node:fs', () => ({
    existsSync: vi.fn(),
    readFileSync: vi.fn()
}));

function project(id: string): CatalogItem {
    return {
        id,
        plugin: { id, name: id, tagline: 'Not README content' },
        latest: null,
        releases: [],
        jar: null,
        downloads: 0,
        totalDownloads: 0
    };
}

describe('catalog README compatibility', () => {
    beforeEach(() => {
        vi.resetModules();
        vi.clearAllMocks();
    });

    it('enriches an older index only from detail README introductions without changing existing text', async () => {
        const legacy = project('legacy');
        const compact = project('compact');
        compact.plugin.readmeIntro = 'Current compact README.';
        const empty = project('empty');
        empty.plugin.readmeIntro = '';
        const missing = project('missing');
        const detail = project('legacy');
        detail.plugin.info = { intro: 'Авторское вступление.\n\nOriginal README.' };

        vi.mocked(existsSync).mockImplementation((path) => {
            const name = String(path);
            return name.endsWith('catalog-index.json') || name.endsWith('legacy.json');
        });
        vi.mocked(readFileSync).mockImplementation((path) => {
            if (String(path).endsWith('catalog-index.json')) {
                return JSON.stringify({ items: [legacy, compact, empty, missing] });
            }
            if (String(path).endsWith('legacy.json')) return JSON.stringify(detail);
            throw new Error(`Unexpected detail read: ${String(path)}`);
        });

        const { getAllProjects } = await import('./catalog');
        const snapshot = getAllProjects();

        expect(snapshot.items.map(readmeIntro)).toEqual([
            detail.plugin.info.intro, 'Current compact README.', '', ''
        ]);
        expect(snapshot.items[0].plugin.readmeIntro).toBe(detail.plugin.info.intro);
        expect(legacy.plugin.readmeIntro).toBeUndefined();
        expect(vi.mocked(readFileSync).mock.calls.filter(([path]) => !String(path).endsWith('catalog-index.json')))
            .toHaveLength(1);
        expect(getAllProjects()).toBe(snapshot);
    });

    it.each([true, false, undefined])('preserves stale=%s and the authored README path from the index', async (stale) => {
        const item = project('plugin');
        item.plugin.readmeIntro = '';
        item.plugin.readmePath = 'docs/README.author.md';
        item.plugin.metadata = { dependencies: { 'project-zomboid': '<42.30' }, license: 'Custom author license' };
        vi.mocked(existsSync).mockReturnValue(true);
        vi.mocked(readFileSync).mockReturnValue(JSON.stringify({ stale, items: [item] }));

        const { getAllProjects, getSnapshot } = await import('./catalog');
        const all = getAllProjects();
        expect(all.stale).toBe(stale);
        expect(getSnapshot().stale).toBe(stale);
        expect(all.items[0].plugin.readmePath).toBe('docs/README.author.md');
        expect(all.items[0].plugin.metadata).toEqual(item.plugin.metadata);
        expect(all.items[0].plugin.repo).toBeUndefined();
    });
});
