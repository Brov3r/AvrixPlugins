/**
 * Stops deployment when generated catalog indexes or plugin details disagree.
 */

import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

import { verifyCatalogFiles } from './lib/snapshot.js';

const websiteDir = resolve(dirname(fileURLToPath(import.meta.url)), '..');
try {
    await verifyCatalogFiles({
        indexPath: join(websiteDir, 'data', 'catalog-index.json'),
        publicIndexPath: join(websiteDir, 'public', 'data', 'catalog-index.json'),
        pluginsDir: join(websiteDir, 'data', 'plugins')
    });
    console.log('Catalog indexes and plugin details are consistent.');
} catch (error) {
    console.error(error.message);
    process.exitCode = 1;
}
