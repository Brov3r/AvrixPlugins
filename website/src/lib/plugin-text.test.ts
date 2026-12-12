import { describe, expect, it } from 'vitest';

import { DEFAULT_REPO, type CatalogItem, type Repository } from './catalog-shared';
import { isCatalogPlugin, isOfficialPlugin, readmeIntro } from './plugin-text';

function project(): CatalogItem {
    return {
        id: 'chatx',
        plugin: {
            id: 'chatx',
            name: 'ChatX',
            tagline: 'Not the README tagline',
            description: 'Not the README description',
            metadata: { description: 'Not the README metadata' }
        },
        latest: null,
        releases: [],
        jar: null,
        downloads: 0,
        totalDownloads: 0
    };
}

describe('readmeIntro', () => {
    it('preserves the full README introduction exactly instead of translating a known project', () => {
        const item = project();
        const intro = '  Author’s **original** README.\n\n作者的介绍 — без перевода.\n';
        item.plugin.info = { intro };
        item.plugin.readmeIntro = 'An older compact introduction';

        expect(readmeIntro(item)).toBe(intro);
    });

    it('reads the author-provided compact introduction when full README info is absent', () => {
        const item = project();
        item.plugin.readmeIntro = 'Original compact README introduction.';

        expect(readmeIntro(item)).toBe(item.plugin.readmeIntro);
    });

    it('returns no invented summary when the README introduction is unavailable', () => {
        expect(readmeIntro(project())).toBe('');
    });

    it('preserves an explicitly empty full introduction instead of reviving stale compact text', () => {
        const item = project();
        item.plugin.info = { intro: '' };
        item.plugin.readmeIntro = 'Stale introduction';

        expect(readmeIntro(item)).toBe('');
    });
});

describe('plugin publisher classification', () => {
    it('recognizes the explicitly declared official repository case-insensitively', () => {
        const item = project();
        item.plugin.repo = { owner: 'brov3r', name: 'AVRIXPLUGINS' };

        expect(isOfficialPlugin(item)).toBe(true);
    });

    it.each([
        undefined,
        null,
        {},
        { owner: 'Brov3r' },
        { owner: null, name: 'AvrixPlugins' },
        { owner: 42, name: 'AvrixPlugins' },
        { owner: 'Brov3r', name: ['AvrixPlugins'] },
        { owner: '', name: 'AvrixPlugins' },
        { owner: 'Brov3r', name: '' },
        { owner: 'Brov3r ', name: 'AvrixPlugins' },
        { owner: 'Other', name: 'AvrixPlugins' }
    ])('does not infer an official publisher or hide a template for repo %j', (repo) => {
        const item = project();
        item.id = 'avrix-example';
        item.plugin.repo = repo as Repository | null | undefined;

        expect(isOfficialPlugin(item)).toBe(false);
        expect(isCatalogPlugin(item)).toBe(true);
    });

    it('excludes only the official development template from the public catalog', () => {
        const item = project();
        item.plugin.repo = DEFAULT_REPO;

        expect(isCatalogPlugin(item)).toBe(true);
        item.id = 'avrix-example';
        expect(isCatalogPlugin(item)).toBe(false);
    });
});
