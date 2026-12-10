import type { APIRoute } from 'astro';

import { getSnapshot, pluginRoute } from '../lib/catalog';
import { escapeXml } from '../lib/html';
import { LOCALES, localePath } from '../lib/i18n';

/**
 * Generates the sitemap from the catalog snapshot at build time.
 */
export const GET: APIRoute = ({ site, url }) => {
    const origin = site ?? new URL(url.origin);
    const snapshot = getSnapshot();
    const today = new Date().toISOString().slice(0, 10);
    const generated = snapshot.generatedAt?.slice(0, 10) ?? today;
    const entries: Array<{ loc: string; lastmod: string; priority: string }> = [];

    for (const lang of LOCALES) {
        entries.push({ loc: new URL(localePath(lang, ''), origin).href, lastmod: generated, priority: '1.0' });
        entries.push({ loc: new URL(localePath(lang, 'install/'), origin).href, lastmod: generated, priority: '0.8' });
        entries.push({ loc: new URL(localePath(lang, 'developers/'), origin).href, lastmod: generated, priority: '0.8' });
        entries.push({ loc: new URL(localePath(lang, 'faq/'), origin).href, lastmod: generated, priority: '0.8' });

        for (const item of snapshot.items) {
            entries.push({
                loc: new URL(localePath(lang, pluginRoute(item)), origin).href,
                lastmod: item.latest?.publishedAt?.slice(0, 10) ?? generated,
                priority: '0.7'
            });
        }
    }

    const body = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">',
        ...entries.map((entry) => (
            `  <url><loc>${escapeXml(entry.loc)}</loc><lastmod>${entry.lastmod}</lastmod><priority>${entry.priority}</priority></url>`
        )),
        '</urlset>',
        ''
    ].join('\n');

    return new Response(body, {
        headers: { 'Content-Type': 'application/xml; charset=utf-8' }
    });
};
