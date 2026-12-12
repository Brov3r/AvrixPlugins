import { describe, expect, it } from 'vitest';

import type { CatalogItem } from './catalog-shared';
import { collectInstallationJars, installationTree } from './install-examples';

function releasedItem(id: string, name: string | null, dependencies: Record<string, string> = {}): CatalogItem {
    return {
        id,
        plugin: { id, name: id, metadata: { dependencies } },
        jar: name ? { name, size: 1, downloads: 0, url: `https://example.com/${name}` } : null,
        latest: {
            tag: `${id}/v1.0.0`,
            name: id,
            body: '',
            publishedAt: '2026-12-01T00:00:00Z',
            prerelease: false,
            htmlUrl: 'https://example.com/release',
            assets: []
        },
        releases: [],
        downloads: 0,
        totalDownloads: 0
    };
}

describe('installation examples', () => {
    it('combines multiple plugins using actual asset names and deduplicates their shared dependency', () => {
        const api = releasedItem('api', 'Actual-API-1.0.jar');
        const first = releasedItem('first', 'Custom-First.jar', { api: '*' });
        const second = releasedItem('second', 'Second.jar', { api: '*' });

        expect(collectInstallationJars([first, second], [first, second, api])).toEqual({
            files: ['Actual-API-1.0.jar', 'Custom-First.jar', 'Second.jar'],
            missing: []
        });
    });

    it('keeps unresolved requirements separate from the displayed JAR filenames', () => {
        const plugin = releasedItem('plugin', 'Plugin.jar', { unavailable: '*' });
        const unavailable = releasedItem('unavailable', null);

        expect(collectInstallationJars([plugin], [plugin, unavailable])).toEqual({
            files: ['Plugin.jar'],
            missing: ['unavailable']
        });
    });

    it('renders the final branch and keeps an empty plugins folder without placeholder JARs', () => {
        expect(installationTree('Client', 'Loader.jar', ['API.jar', 'Plugin.jar'], 'Game.exe')).toBe(
            'Client/\n├── Loader.jar\n├── plugins/\n│   ├── API.jar\n│   └── Plugin.jar\n└── Game.exe'
        );
        expect(installationTree('Server', 'Loader.jar', [], 'start-server.bat')).toBe(
            'Server/\n├── Loader.jar\n├── plugins/\n└── start-server.bat'
        );
    });
});
